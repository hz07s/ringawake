package app.ringawake.ring

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.ringawake.core.Alarm
import app.ringawake.core.Event
import app.ringawake.core.EventType
import app.ringawake.core.FOREVER
import app.ringawake.core.Insistence
import app.ringawake.core.Kind
import app.ringawake.core.Limits
import app.ringawake.core.Order
import app.ringawake.core.Outcome
import app.ringawake.core.OwnAlarm
import app.ringawake.core.Permission
import app.ringawake.core.Phase
import app.ringawake.core.Reason
import app.ringawake.core.Repeat
import app.ringawake.core.Row
import app.ringawake.core.Style
import app.ringawake.core.Trace
import app.ringawake.core.Wake
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SqliteStoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val full = Row(
        Alarm(
            "a", 1_000, 3, Kind.NOW, 2_000, "2026-12-30T07:00", "ana", "group", Insistence(1, 2, 3, 4, 5, 6, 7), Style(false, 9, 10, false, false, "bells"),
            Repeat(setOf(1, 7), "2026-12-29", 9_000, "2026-12-31"), reported = true, accepted = true, seq = 12,
        ),
        Phase.PAUSED, 1_500, 2, true, 1, Outcome.STOPPED, Trace(1, 2, Wake.KEEPER, 3, "altavoz", 4, Reason.IN_CALL, "bloqueado", 5), n = 8, told = 1_000,
    )

    /** On Android 9 it does not close by itself. */
    private fun disk(block: (SqliteStore) -> Unit) = SqliteStore(context).let { try { block(it) } finally { it.close() } }

    @Test fun `everything comes back the same`() {
        disk { store ->
            val plain = Row(Alarm("b", 5_000))
            store.put(full)
            store.put(plain)
            assertEquals(full, store.row("a"))
            assertEquals(plain, store.row("b"))
            store.put(full.copy(alarm = full.alarm.copy(id = "closed"), phase = Phase.CLOSED, nextAt = null))
            assertEquals(setOf("a", "b"), store.open().map { it.alarm.id }.toSet())

            val own = OwnAlarm("own", "07:00", setOf(1, 5), false, Style(tone = "content://x|y"), Insistence.OWN, "2026-12-30", "2027-01-04")
            store.putOwn(own)
            store.putOwn(own.copy(id = "once", weekdays = emptySet(), skip = null))
            assertEquals(listOf(own, own.copy(id = "once", weekdays = emptySet(), skip = null)), store.owns().sortedByDescending { it.id })

            val permission = Permission(true, false, 1, 2, 3, FOREVER, true, true)
            store.setPermission("ana", permission)
            assertEquals(mapOf("ana" to permission), store.permissions())
            store.setPermission("ana", null)
            assertEquals(emptyMap<String, Permission>(), store.permissions())

            store.addEvent(Event("a", 3, 8, EventType.NOT_RUNG, 7, Reason.DEVICE_OFF, 9))
            store.addEvent(Event("a", 3, 9, EventType.AWAKE, 7))
            val (first, second) = store.events()
            assertEquals(Event("a", 3, 8, EventType.NOT_RUNG, 7, Reason.DEVICE_OFF, 9, first.seq), first)
            store.removeEvents(listOf(second.seq))
            store.addEvent(Event("a", 3, 10, EventType.AWAKE, 7))
            // A number is never used twice: with it the server tells the events apart.
            assertTrue(store.events().last().seq > second.seq)

            store.addOrder(Order(Order.Type.SKIP, "a", 5, "2026-12-30"))
            assertEquals(Order(Order.Type.SKIP, "a", 5, "2026-12-30", store.orders().single().seq), store.orders().single())
            store.removeOrder(store.orders().single().seq)
            assertEquals(0, store.orders().size)

            store.addOrder(Order(Order.Type.LIMIT, "ana", limits = Limits(true, false, 300, 420)))
            assertEquals(Limits(true, false, 300, 420), store.orders().single().limits)

            store.setValue("clock", "1")
            store.setValue("clock", "2")
            assertEquals("2", store.value("clock"))
            store.setValue("clock", null)
            assertNull(store.value("clock"))
        }
    }

    @Test fun `a change that fails halfway leaves nothing`() {
        disk { store ->
            assertThrows(IllegalStateException::class.java) { store.transaction { store.put(full); store.addOrder(Order(Order.Type.CUT_ALL)); error("halfway") } }
            assertEquals(0, store.rows().size + store.orders().size)
        }
    }

    /** The first version is on real phones, with alarms inside. */
    @Test fun `updating from the first version keeps the alarms, their state and who was silenced`() {
        SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath("ring.db").apply { parentFile!!.mkdirs() }, null).use { old ->
            RingSchema.steps(0, 1).forEach(old::execSQL)
            fun alarm(id: String, sender: String?, phase: String, next: Long?) = old.execSQL(
                """INSERT INTO alarm (id, rev, at, kind, expires_at, local, sender, grp, rounds, round_ms, pause_ms, max_checks, check_after_ms, check_wait_ms,
                    sound, volume, ramp_ms, vibrate, screen, phase, next_at, round, heard, checks, outcome, scheduled_at, scheduled_boot, sounded_at, route)
                    VALUES (?, 2, 1000, 'SCHEDULED', 2000, NULL, ?, 'night:1', 3, 120000, 60000, 2, 300000, 60000, 1, 80, 8000, 1, 1, ?, ?, 0, 0, 0, NULL, 500, 7, NULL, NULL)""",
                arrayOf<Any?>(id, sender, phase, next),
            )
            alarm("saved", "ana", "PENDING", 1_000)
            alarm("mine", null, "PENDING", 1_000)
            alarm("over", "luis", "CLOSED", null)
            old.execSQL("INSERT INTO event (alarm_id, rev, type, at) VALUES ('saved', 2, 'STORED', 500)")
            old.execSQL("INSERT INTO mute VALUES ('ana', 5000)")
            old.version = 1
        }
        disk { store ->
            assertEquals(setOf("saved", "mine", "over"), store.rows().map { it.alarm.id }.toSet())
            assertEquals(Row(Alarm("saved", 1_000, 2, expiresAt = 2_000, sender = "ana", group = "night:1"), trace = Trace(500, scheduledBoot = 7)), store.row("saved"))
            assertEquals(setOf("saved", "mine"), store.open().map { it.alarm.id }.toSet())
            // Without this, an alarm that was already accepted would stop ringing after the update.
            assertEquals(mapOf("ana" to Permission(pausedUntil = 5_000)), store.permissions())
            assertEquals(0, store.events().size)
            assertEquals(RingSchema.VERSION, store.readableDatabase.version)
        }
    }
}
