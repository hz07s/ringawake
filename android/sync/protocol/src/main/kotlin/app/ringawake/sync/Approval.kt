package app.ringawake.sync

import java.security.MessageDigest
import java.util.Base64

/**
 * The key that only signs with the fingerprint or the PIN of whoever is holding the phone (S3). On Android it lives in Keystore.
 */
interface Approver {
    /** X.509 in base64. It creates the key if there is none. Null: without a screen lock there can be no key. [KeyUnavailable]: not now. */
    suspend fun publicKey(): String?

    /** Asks for the fingerprint or the PIN. `why` is shown to the person. */
    suspend fun sign(message: ByteArray, why: String): Signature

    /** The account is gone: the key too. */
    fun forget()
}

sealed interface Signature {
    class Done(val der: ByteArray) : Signature

    /** The person said no. */
    data object Cancelled : Signature

    /** There is no screen lock, so nobody can approve anything on this phone. */
    data object NoLock : Signature

    /** The system erased the key, for example when the screen lock was removed. A new one has to be made. */
    data object KeyLost : Signature

    /** The system failed. The key may still be good: nothing is erased, and it can be tried again. */
    data object Unavailable : Signature
}

/** The system failed and does not say whether there is a key. */
class KeyUnavailable : Exception()

internal object Approval {
    fun message(method: String, path: String, person: String, device: String, nonce: String, body: ByteArray): String =
        listOf("wake/approval/1", method, path, person, device, nonce, hex(MessageDigest.getInstance("SHA-256").digest(body))).joinToString("\n")

    fun header(nonce: String, der: ByteArray) = "$nonce.${Base64.getUrlEncoder().withoutPadding().encodeToString(der)}"

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
}
