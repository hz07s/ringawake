package app.ringawake

import android.app.AlarmManager
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.os.Looper
import androidx.activity.viewModels
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.ringawake.core.Alarm
import app.ringawake.core.Outcome
import app.ringawake.core.OwnAlarm
import app.ringawake.core.Phase
import app.ringawake.core.Row
import app.ringawake.logic.World
import app.ringawake.logic.past
import app.ringawake.ring.RingController
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import org.xmlpull.v1.XmlPullParser

/** What the independent review found, with the real disk and without a server. */
@RunWith(AndroidJUnit4::class)
@Config(application = App::class)
class ReviewTest {
    private val app: App = ApplicationProvider.getApplicationContext()
    private val ring = RingController.of(app)
    private val model by lazy { Model(app, SavedStateHandle()).also { settle() } }
    private val world: World get() = model.world.value

    /** Waits for the disk and for what it leaves in the main thread. */
    private fun settle() = repeat(3) {
        val done = CountDownLatch(1)
        ring.post { done.countDown() }
        assertTrue(done.await(10, TimeUnit.SECONDS))
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** As when there is no space left: what is read is still there, what is written fails. */
    private fun breakDisk() {
        val path = app.createDeviceProtectedStorageContext().getDatabasePath("ring.db").path
        SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE).use {
            for (table in listOf("own", "alarm")) it.execSQL("CREATE TRIGGER full_$table BEFORE INSERT ON $table BEGIN SELECT RAISE(ABORT, 'full'); END")
        }
    }

    @Before fun allow() = ShadowAlarmManager.setCanScheduleExactAlarms(true)

    @After fun forget() {
        // The controller lives as long as the process: each test starts with another one.
        RingController::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
    }

    @Test fun `an alarm that could not be saved is not taken as saved`() {
        model.act(Do.NewAlarm())
        breakDisk()
        model.act(Do.SaveForm)
        settle()
        assertEquals(emptyList<Any>(), ring.owns())
        assertEquals(Route.Alarm, model.stack.value.last())
        assertTrue(world.problem.orEmpty(), "No se pudo guardar" in world.problem.orEmpty())
    }

    @Test fun `a nap is only promised once it is saved`() {
        model.act(Do.Go(Route.Nap))
        breakDisk()
        model.act(Do.Nap(20))
        settle()
        assertTrue(world.said?.text.orEmpty(), "No se pudo guardar" in world.said?.text.orEmpty())
    }

    @Test fun `two quick presses on save make one alarm`() {
        model.act(Do.Go(Route.Settings))
        model.act(Do.NewAlarm())
        model.act(Do.SaveForm)
        model.act(Do.SaveForm)
        settle()
        assertEquals(1, ring.owns().size)
        assertEquals(listOf(Route.Settings), model.stack.value)
        assertTrue("Sonará" in world.said!!.text)
    }

    @Test fun `without permission for exact alarms it does not promise the hour`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        model.act(Do.NewAlarm())
        model.act(Do.SaveForm)
        settle()
        assertTrue(world.said?.text.orEmpty(), "puede sonar tarde" in world.said?.text.orEmpty())
    }

    @Test fun `asking for the phone of a friend always ends`() {
        // There is no account, so there is no answer.
        model.act(Do.LookAt(listOf("ana")))
        val end = System.currentTimeMillis() + 10_000
        while ("ana" !in world.cards && System.currentTimeMillis() < end) { Thread.sleep(20); settle() }
        assertTrue("ana" in world.cards)
        assertEquals(null, world.cards["ana"])
    }

    @Test fun `opening the app sets again the alarms that the system lost, and remembers the reboot`() {
        val alarms = app.getSystemService(AlarmManager::class.java)
        ring.save(OwnAlarm("own", "07:00"))
        // As some brands do when they close the app.
        while (shadowOf(alarms).peekNextScheduledAlarm() != null) shadowOf(alarms).getNextScheduledAlarm()
        assertEquals(null, alarms.nextAlarmClock)
        model.resumed(false)
        settle()
        assertTrue(alarms.nextAlarmClock != null)
        // Without the first one, a brand that does not tell of the reboots is never found out.
        assertTrue(app.createDeviceProtectedStorageContext().getSharedPreferences("boots", 0).contains("first"))
    }

    @Test fun `another app can only open the places of the notifications`() {
        fun open(to: Route): Route {
            val intent = Intent(app, MainActivity::class.java).putExtra(MainActivity.TO, encode(to))
            return Robolectric.buildActivity(MainActivity::class.java, intent).create().get().viewModels<Model>().value.stack.value.last()
        }
        assertEquals(Route.Track("a"), open(Route.Track("a")))
        // It makes an invitation as soon as it is opened.
        assertEquals(Route.Welcome, open(Route.Invite))
        assertEquals(Route.Welcome, open(Route.Alarm))
    }

    @Test fun `nothing goes to another phone, not even with the copier of its brand`() {
        val rules = app.resources.getXml(R.xml.nothing_leaves)
        val out = mutableMapOf<String, MutableSet<String>>()
        var section = ""
        while (rules.next() != XmlPullParser.END_DOCUMENT) if (rules.eventType == XmlPullParser.START_TAG) when (rules.name) {
            "cloud-backup", "device-transfer" -> section = rules.name
            "exclude" -> if (rules.getAttributeValue(null, "path") == ".") out.getOrPut(section) { mutableSetOf() } += rules.getAttributeValue(null, "domain")
        }
        val all = setOf("root", "file", "database", "sharedpref", "external", "device_root", "device_file", "device_database", "device_sharedpref")
        assertEquals(mapOf("cloud-backup" to all, "device-transfer" to all), out)
    }

    @Test fun `what was cancelled without ever having been here is not in the log`() {
        val marks = listOf(Row(Alarm("x", Samples.NOW, reported = true), Phase.CLOSED, null, outcome = Outcome.CANCELLED), Row(Alarm("y", Samples.NOW), Phase.CLOSED, null, outcome = Outcome.CANCELLED))
        assertEquals(emptyList<Any>(), Samples.ALONE.copy(rows = marks).past())
    }
}
