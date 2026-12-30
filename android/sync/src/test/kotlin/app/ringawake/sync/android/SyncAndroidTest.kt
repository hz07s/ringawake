package app.ringawake.sync.android

import android.app.Application
import android.app.KeyguardManager
import android.app.job.JobScheduler
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.ringawake.sync.Signature
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

@RunWith(AndroidJUnit4::class)
class SyncAndroidTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val jobs get() = app.getSystemService(JobScheduler::class.java).allPendingJobs.map { it.id }

    @Test fun `one job of each kind, and none without an account`() {
        repeat(2) {
            SyncJob.everyFewHours(app)
            SyncJob.whenPossible(app)
        }
        assertEquals(2, jobs.size)
        SyncJob.cancel(app)
        assertEquals(0, jobs.size)
    }

    @Test fun `without a screen lock there is no key and nobody approves`() = runBlocking {
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(false)
        val approver = KeystoreApprover(app)
        assertNull(approver.publicKey())
        assertEquals(Signature.NoLock, approver.sign(ByteArray(1), "x"))
    }
}
