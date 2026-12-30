package app.ringawake.ring

import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Looper
import android.os.Vibrator
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.ringawake.core.Alarm
import app.ringawake.core.Kind
import app.ringawake.core.Mode
import app.ringawake.core.OwnAlarm
import app.ringawake.core.Permission
import app.ringawake.core.Style
import app.ringawake.core.Wake
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.ShadowPowerManager
import org.robolectric.shadows.util.DataSource

/** What the independent review found. */
@RunWith(AndroidJUnit4::class)
class ReviewTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val ring = RingController.of(app)
    private val vibrates get() = shadowOf(app.getSystemService(Vibrator::class.java)).isVibrating

    @Before fun allow() {
        if (android.os.Build.VERSION.SDK_INT >= 31) ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    @After fun forget() {
        // The controller lives as long as the process: each test starts with another one.
        RingController::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
    }

    private fun main() = shadowOf(Looper.getMainLooper()).idle()

    /** The disk is busy until it is released. */
    private inner class Busy {
        private val here = CountDownLatch(1)
        private val go = CountDownLatch(1)
        init { ring.post { here.countDown(); go.await(10, TimeUnit.SECONDS) } }
        fun reached() = assertTrue(here.await(10, TimeUnit.SECONDS))
        fun release() = go.countDown()
    }

    @Test fun `once turned off nothing brings the sound back while it is being saved`() {
        ring.put(Alarm("a", ring.state.now(), kind = Kind.NOW))
        val service = Robolectric.buildService(RingService::class.java).create().startCommand(0, 1)
        main()
        assertTrue(vibrates)

        val first = Busy()
        // It was already waiting its turn when «Apagar» was pressed.
        ring.heard("x")
        val second = Busy()
        ring.stop()
        assertFalse(vibrates)
        first.release()
        second.reached()
        main()
        assertEquals(Mode.RINGING, ring.scene.value.mode)
        assertFalse(vibrates)

        second.release()
        Busy().run { reached(); release() }
        main()
        assertEquals(Mode.WAITING, ring.scene.value.mode)
        assertFalse(vibrates)
        service.destroy()
    }

    @Test fun `if something else goes on, its sound comes back after turning off`() {
        ring.put(Alarm("a", ring.state.now(), kind = Kind.NOW))
        val service = Robolectric.buildService(RingService::class.java).create().startCommand(0, 1)
        main()
        // Nothing of theirs is ringing.
        ring.muteUntilTomorrow("nobody")
        assertFalse(vibrates)
        Busy().run { reached(); release() }
        main()
        assertTrue(vibrates)
        service.destroy()
    }

    /** «The phone may sleep before the requested service is launched» (AlarmManager): the broadcast has already ended by then. */
    @Test fun `the phone does not fall asleep between the alarm and the service`() {
        ring.put(Alarm("a", ring.state.now(), kind = Kind.NOW))
        assertTrue(ShadowPowerManager.getLatestWakeLock()?.isHeld == true)
    }

    /** With the phone in use there is only a notice: opening the app wherever it was hid it, and nothing to turn it off was left. */
    @Test fun `pressing the notice that rings opens the screen that turns it off`() {
        ring.put(Alarm("a", ring.state.now(), kind = Kind.NOW))
        val opened = ring.notices.ringing(ring.scene.value).contentIntent
        assertEquals(RingActivity::class.java.name, opened?.let { shadowOf(it).savedIntent.component?.className })
    }

    // --- Second round -------------------------------------------------------------------------------------

    private val audio get() = app.getSystemService(AudioManager::class.java)
    private fun passes(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)
    private fun work() { Busy().run { reached(); release() }; main() }

    /** A round that lasts: here the clock of the wall does not move with the one of the main thread. */
    private fun ringingWith(tone: String?): org.robolectric.android.controller.ServiceController<RingService> {
        ring.put(Alarm("a", ring.state.now(), kind = Kind.NOW, style = Style(tone = tone, rampMs = 0)))
        return Robolectric.buildService(RingService::class.java).create().startCommand(0, 1)
    }

    private fun ofPhone(source: DataSource) = listOf("slow", "good", "gone").any { source == DataSource.toDataSource(app, Uri.parse("content://phone/$it")) }

    /** What each player was given, and in which thread. The one of the phone takes as long as [slow] says. */
    private fun players(slow: () -> Unit): MutableList<Pair<String, Boolean>> {
        val given = Collections.synchronizedList(mutableListOf<Pair<String, Boolean>>())
        ShadowMediaPlayer.setMediaInfoProvider { source ->
            val chosen = ofPhone(source)
            given += (if (chosen) "phone" else "ours") to (Looper.myLooper() == Looper.getMainLooper())
            if (chosen) slow()
            ShadowMediaPlayer.MediaInfo(60_000, 0)
        }
        return given
    }

    @Test fun `a tone that takes long does not stop the alarm, and the usual one takes its place`() {
        val free = CountDownLatch(1)
        val given = players { free.await(3, TimeUnit.SECONDS) }
        val service = ringingWith("content://phone/slow")
        main()
        Thread.sleep(200)
        passes(3_000)
        free.countDown()
        assertEquals(listOf("phone" to false, "ours" to true), given.distinct())
        service.destroy()
    }

    @Test fun `a tone of the phone that is there is the one that sounds`() {
        val given = players { }
        val service = ringingWith("content://phone/good")
        Thread.sleep(300)
        passes(3_000)
        assertEquals(listOf("phone" to false), given.distinct())
        service.destroy()
    }

    @Test fun `in a call it vibrates with its screen, and it does not sound until two minutes later`() {
        val given = players { }
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        val service = ringingWith(null)
        passes(1_000)
        assertEquals(Mode.HELD, ring.scene.value.mode)
        assertTrue(vibrates)
        assertEquals(emptyList<Any>(), given.toList())
        val notice = shadowOf(app.getSystemService(NotificationManager::class.java)).getNotification(Notices.RINGING)
        assertTrue(notice.fullScreenIntent != null)
        assertTrue(notice.actions.any { it.title == "Apagar" })

        // The call ends: at once.
        audio.mode = AudioManager.MODE_NORMAL
        passes(1_000)
        work()
        assertEquals(Mode.RINGING, ring.scene.value.mode)
        passes(1_000)
        assertEquals(1, given.size)
        service.destroy()
    }

    @Test fun `one tap turns off what only vibrates`() {
        audio.mode = AudioManager.MODE_IN_CALL
        val service = ringingWith(null)
        passes(1_000)
        ring.stop()
        assertFalse(vibrates)
        work()
        assertEquals(Mode.WAITING, ring.scene.value.mode)
        service.destroy()
    }

    @Test fun `without permission for exact alarms they stay set, as well as the system allows, and it is said`() {
        if (android.os.Build.VERSION.SDK_INT < 31) return
        val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))
        val notices = shadowOf(app.getSystemService(NotificationManager::class.java))
        ring.put(Alarm("a", ring.state.now() + 3_600_000))
        assertTrue(alarms.scheduledAlarms.any { it.alarmClockInfo != null })
        assertEquals(null, notices.getNotification(Notices.INEXACT))

        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        ring.tick(Wake.KEEPER)
        assertEquals(1, alarms.scheduledAlarms.size)
        assertTrue(alarms.scheduledAlarms.none { it.alarmClockInfo != null })
        assertEquals(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, shadowOf(notices.getNotification(Notices.INEXACT).contentIntent).savedIntent.action)

        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        ring.tick(Wake.APP)
        assertTrue(alarms.scheduledAlarms.single().alarmClockInfo != null)
        assertEquals(null, notices.getNotification(Notices.INEXACT))
    }

    @Test fun `a tone that can no longer be read is told before it is needed`() {
        ring.save(OwnAlarm("own", "07:00", style = Style(tone = "content://phone/gone")))
        ShadowMediaPlayer.setMediaInfoProvider { source -> if (ofPhone(source)) throw java.io.IOException("gone") else ShadowMediaPlayer.MediaInfo(60_000, 0) }
        assertEquals(Health.WARNING, Diagnosis.run(app).single { it.name == "Tono" }.health)
        ring.save(OwnAlarm("own", "07:00"))
        assertTrue(Diagnosis.run(app).none { it.name == "Tono" })
    }

    @Test fun `what was turned off with the disk full is remembered in a file that was already there`() {
        val file = java.io.File(app.createDeviceProtectedStorageContext().filesDir, "aside")
        val aside = FileAside(file)
        assertEquals("", aside.read())
        val reserved = file.length()
        aside.write("a@1\nb@2")
        assertEquals("a@1\nb@2", FileAside(file).read())
        assertEquals(reserved, file.length())
        aside.write("")
        assertEquals("", FileAside(file).read())
        // Too much: the last ones, whole.
        aside.write((1..1_000).joinToString("\n") { "alarm-$it@17986" })
        assertEquals(reserved, file.length())
        assertTrue(aside.read().endsWith("alarm-1000@17986") && aside.read().startsWith("alarm-"))
    }

    class Host : Application(), RingHost {
        override fun callerName(sender: String?) = "Ana"
        override fun about(alarmId: String) = "secreto"
        override fun openApp(): PendingIntent = PendingIntent.getActivity(this, 0, Intent(), PendingIntent.FLAG_IMMUTABLE)
    }

    @Config(application = Host::class)
    @Test fun `the notification of the locked phone says who it is and not what they wrote`() {
        ring.allow("ana", Permission(startMin = 0, endMin = 24 * 60))
        ring.put(Alarm("a", ring.state.now(), kind = Kind.NOW, sender = "ana"))
        val service = Robolectric.buildService(RingService::class.java).create().startCommand(0, 1)
        main()
        val notice = shadowOf(app.getSystemService(NotificationManager::class.java)).getNotification(Notices.RINGING)
        assertEquals("Alarma de Ana", notice.extras.getString(android.app.Notification.EXTRA_TITLE))
        assertFalse("secreto" in notice.extras.toString())
        service.destroy()
    }
}
