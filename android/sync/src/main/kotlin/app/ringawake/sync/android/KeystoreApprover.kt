package app.ringawake.sync.android

import android.annotation.TargetApi
import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.UserNotAuthenticatedException
import android.util.Base64
import app.ringawake.sync.Approver
import app.ringawake.sync.KeyUnavailable
import app.ringawake.sync.Signature
import java.security.GeneralSecurityException
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.ProviderException
import java.security.spec.ECGenParameterSpec
import kotlin.coroutines.resume
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * The key never leaves the phone, and the system only lets it sign after the fingerprint or the PIN (S3). The app has to be on
 * screen: whoever is holding the phone is the one who approves.
 */
internal class KeystoreApprover(private val context: Context) : Approver {
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val store by lazy { KeyStore.getInstance(ANDROID).apply { load(null) } }

    override suspend fun publicKey(): String? = withContext(Dispatchers.IO) {
        if (!keyguard.isDeviceSecure) return@withContext null
        val key = store.getCertificate(ALIAS)?.publicKey ?: run {
            // Without a certificate there may be no key, or a system that fails at this moment. Asking for the key tells one from the other.
            try {
                if (key() != null) throw KeyUnavailable()
            } catch (error: Exception) {
                if (failed(error) != Signature.KeyLost) throw KeyUnavailable()
            }
            make()
        }
        Base64.encodeToString(key.encoded, Base64.NO_WRAP)
    }

    private fun key() = store.getKey(ALIAS, null)

    private fun make() = try {
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .setUserAuthenticationRequired(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) spec.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL)
        // Before, a key of a single use only takes fingerprints: for the PIN it has to last some seconds.
        else @Suppress("DEPRECATION") spec.setUserAuthenticationValidityDurationSeconds(OLD_VALID_SECONDS)
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, ANDROID).run {
            initialize(spec.build())
            generateKeyPair().public
        }
    } catch (_: GeneralSecurityException) {
        throw KeyUnavailable()
    } catch (_: ProviderException) {
        throw KeyUnavailable()
    }

    override suspend fun sign(message: ByteArray, why: String): Signature {
        if (!keyguard.isDeviceSecure) return Signature.NoLock
        return try {
            val signed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) signNow(message, why) else signOld(message, why)
            if (signed is Signature.Done) failures = 0
            signed
        } catch (_: UserNotAuthenticatedException) {
            Signature.Cancelled
        } catch (error: GeneralSecurityException) {
            failed(error)
        } catch (error: ProviderException) {
            failed(error)
        }
    }

    /** In a row. */
    private var failures = 0

    /**
     * Only a key that the system closed for ever is erased: the next one does not work until 24 hours later. One that keeps failing is
     * too, because otherwise nobody could approve anything here again.
     */
    private fun failed(error: Exception): Signature {
        val closed = generateSequence<Throwable>(error) { it.cause }.take(5).any { it is KeyPermanentlyInvalidatedException }
        if (!closed && ++failures < MOST_FAILURES) return Signature.Unavailable
        failures = 0
        forget()
        return Signature.KeyLost
    }

    private fun signer(): java.security.Signature? {
        val key = key() as? PrivateKey ?: return null
        return java.security.Signature.getInstance("SHA256withECDSA").apply { initSign(key) }
    }

    @TargetApi(Build.VERSION_CODES.R)
    private suspend fun signNow(message: ByteArray, why: String): Signature = withContext(Dispatchers.Main) {
        val signer = signer() ?: return@withContext Signature.KeyLost
        val opened = suspendCancellableCoroutine<java.security.Signature?> { waiting ->
            val stop = CancellationSignal()
            waiting.invokeOnCancellation { stop.cancel() }
            val prompt = BiometricPrompt.Builder(context).setTitle(why).setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL).build()
            prompt.authenticate(BiometricPrompt.CryptoObject(signer), stop, context.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = answer(result.cryptoObject?.signature)

                // Also when the person says no. One wrong finger is not an error: the system asks again.
                override fun onAuthenticationError(code: Int, text: CharSequence?) = answer(null)

                private fun answer(signature: java.security.Signature?) {
                    if (waiting.isActive) waiting.resume(signature)
                }
            })
        } ?: return@withContext Signature.Cancelled
        Signature.Done(opened.run { update(message); sign() })
    }

    private suspend fun signOld(message: ByteArray, why: String): Signature {
        if (!ConfirmActivity.ask(context, why)) return Signature.Cancelled
        return withContext(Dispatchers.IO) { signer()?.run { update(message); Signature.Done(sign()) } ?: Signature.KeyLost }
    }

    override fun forget() {
        try {
            store.deleteEntry(ALIAS)
        } catch (_: GeneralSecurityException) {
            // Then the next one will replace it.
        }
    }

    private companion object {
        const val ANDROID = "AndroidKeyStore"
        const val ALIAS = "approval"
        const val OLD_VALID_SECONDS = 20
        const val MOST_FAILURES = 4
    }
}

/** Android 9 and 10: the screen of the system for the fingerprint or the PIN only answers to an activity. */
class ConfirmActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        @Suppress("DEPRECATION")
        val ask = getSystemService(KeyguardManager::class.java).createConfirmDeviceCredentialIntent(intent.getStringExtra(WHY), null)
        if (ask == null) finish() else @Suppress("DEPRECATION") startActivityForResult(ask, 1)
    }

    @Deprecated("The only way without a library")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        waiting?.complete(resultCode == RESULT_OK)
        finish()
    }

    override fun onDestroy() {
        // Closed without an answer.
        if (isFinishing) waiting?.complete(false)
        super.onDestroy()
    }

    internal companion object {
        private const val WHY = "why"
        @Volatile private var waiting: CompletableDeferred<Boolean>? = null

        suspend fun ask(context: Context, why: String): Boolean {
            waiting?.complete(false)
            val answer = CompletableDeferred<Boolean>().also { waiting = it }
            context.startActivity(Intent(context, ConfirmActivity::class.java).putExtra(WHY, why).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return answer.await()
        }
    }
}
