package app.ringawake.sync.android

import android.app.Application
import android.app.KeyguardManager
import android.os.Looper
import android.security.keystore.KeyPermanentlyInvalidatedException
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.ringawake.sync.KeyUnavailable
import app.ringawake.sync.Signature
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.Key
import java.security.KeyStoreSpi
import java.security.PrivateKey
import java.security.Provider
import java.security.ProviderException
import java.security.Security
import java.security.UnrecoverableKeyException
import java.security.cert.Certificate
import java.util.Collections
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What the independent review found. */
@RunWith(AndroidJUnit4::class)
class ReviewTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    /** As when Google does not answer the first time. */
    private class Deaf : PushReceiver {
        @Volatile var asked = 0
        override fun start(sync: Sync) { asked++ }
        override fun stop() = Unit
    }

    @Test fun `without an address it is asked for again on opening the app`() {
        File(app.noBackupFilesDir, "account").writeText("""{"session":{"token":"t","person":"p","device":"d"}}""")
        val push = Deaf()
        val sync = Sync.start(app, SyncConfig("http://127.0.0.1:9", push)) {}
        fun waitFor(times: Int): Boolean {
            repeat(100) { if (push.asked >= times) return true else Thread.sleep(50) }
            return false
        }
        assertTrue(waitFor(1))
        sync.opened()
        assertTrue(waitFor(2))
    }

    // --- Second round -------------------------------------------------------------------------------------

    /** The store of keys of the phone. [failure]: what it does when somebody asks for the key. */
    class FakeStore : KeyStoreSpi() {
        override fun engineGetKey(alias: String, password: CharArray?): Key? {
            failure?.let { throw it }
            return if (there) object : PrivateKey {
                override fun getAlgorithm() = "EC"
                override fun getFormat() = null
                override fun getEncoded() = null
            } else null
        }
        // As the real one: with a failure it also says that there is none.
        override fun engineGetCertificate(alias: String): Certificate? = null
        override fun engineDeleteEntry(alias: String) { there = false }
        override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit
        override fun engineGetCertificateChain(alias: String) = null
        override fun engineGetCreationDate(alias: String) = null
        override fun engineSetKeyEntry(alias: String, key: Key, password: CharArray?, chain: Array<out Certificate>?) = Unit
        override fun engineSetKeyEntry(alias: String, key: ByteArray, chain: Array<out Certificate>?) = Unit
        override fun engineSetCertificateEntry(alias: String, cert: Certificate) = Unit
        override fun engineAliases() = Collections.emptyEnumeration<String>()
        override fun engineContainsAlias(alias: String) = there
        override fun engineSize() = 1
        override fun engineIsKeyEntry(alias: String) = there
        override fun engineIsCertificateEntry(alias: String) = false
        override fun engineGetCertificateAlias(cert: Certificate) = null
        override fun engineStore(stream: OutputStream?, password: CharArray?) = Unit

        companion object {
            var there = true
            var failure: Exception? = null
        }
    }

    @Suppress("DEPRECATION")
    private class Fake : Provider("AndroidKeyStore", 1.0, "") {
        init { put("KeyStore.AndroidKeyStore", FakeStore::class.java.name) }
    }

    private fun withKey(test: suspend (KeystoreApprover) -> Unit) {
        FakeStore.there = true
        FakeStore.failure = null
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true)
        Security.insertProviderAt(Fake(), 1)
        // The prompt goes in the main thread, so the test has to leave it free.
        var failed: Throwable? = null
        val other = thread { failed = runCatching { runBlocking { test(KeystoreApprover(app)) } }.exceptionOrNull() }
        try {
            repeat(400) { if (other.isAlive) { shadowOf(Looper.getMainLooper()).idle(); other.join(50) } }
            assertFalse(other.isAlive)
            failed?.let { throw it }
        } finally {
            Security.removeProvider("AndroidKeyStore")
        }
    }

    private suspend fun KeystoreApprover.trySign() = withTimeoutOrNull(2_000) { sign(ByteArray(1), "x") }

    @Test @Config(sdk = [35]) fun `a failure that passes does not erase the key`() = withKey { approver ->
        for (failure in listOf(UnrecoverableKeyException(), ProviderException())) {
            FakeStore.failure = failure
            assertEquals(Signature.Unavailable, approver.trySign())
            assertTrue(FakeStore.there)
        }
        FakeStore.failure = UnrecoverableKeyException()
        assertThrows(KeyUnavailable::class.java) { runBlocking { approver.publicKey() } }
        assertTrue(FakeStore.there)
    }

    @Test @Config(sdk = [35]) fun `one that the system closed for ever is replaced`() = withKey { approver ->
        FakeStore.failure = KeyPermanentlyInvalidatedException()
        assertEquals(Signature.KeyLost, approver.trySign())
        assertFalse(FakeStore.there)
    }

    @Test @Config(sdk = [35]) fun `one that never works again does not leave the person without approving`() = withKey { approver ->
        FakeStore.failure = ProviderException()
        val answers = List(4) { approver.trySign() }
        assertEquals(List(3) { Signature.Unavailable } + Signature.KeyLost, answers)
        assertFalse(FakeStore.there)
    }
}
