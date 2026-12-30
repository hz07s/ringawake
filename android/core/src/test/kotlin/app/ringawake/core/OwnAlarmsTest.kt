package app.ringawake.core

import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** D38: a normal alarm clock, without an account and without a network. It starts on Tuesday 29 at 23:00. */
class OwnAlarmsTest {
    private val phone = Phone()
    private val engine get() = phone.engine
    private val workdays = setOf(1, 2, 3, 4, 5)
    private fun own(time: String = "07:00", days: Set<Int> = emptySet(), id: String = "own") = OwnAlarm(id, time, days)
    private fun rang() = phone.scenes.filter { it.second == Mode.RINGING }.map { it.first }

    @Test fun `once, and then it turns itself off`() {
        engine.save(own())
        phone.until("2026-12-30T07:00")
        assertEquals(Mode.RINGING, phone.scene.mode)
        engine.stop()
        assertEquals(Mode.IDLE, phone.scene.mode)
        assertFalse(engine.owns().single().enabled)
        phone.pass(3 * DAY)
        assertEquals(1, rang().size)
        // It stays in the history, and it can be turned on again.
        assertEquals(listOf(Outcome.STOPPED), phone.days("own"))
        engine.save(engine.owns().single().copy(enabled = true))
        assertEquals(at("2027-01-03T07:00"), phone.next)
    }

    @Test fun `nothing about it is ever told`() {
        engine.save(own(days = workdays))
        engine.nap("nap", 20 * MINUTE)
        phone.pass(10 * DAY)
        engine.skipNext("own")
        engine.delete("own")
        assertEquals(emptyList<Event>(), engine.events())
        assertEquals(emptyList<Order>(), engine.orders())
    }

    @Test fun `it repeats on its days`() {
        engine.save(own(days = workdays))
        phone.until("2027-01-05T06:00")
        assertEquals(listOf("2026-12-30T07:00", "2026-12-31T07:00", "2027-01-01T07:00", "2027-01-04T07:00").map(::at), rang().filterIndexed { i, _ -> i % 3 == 0 })
        assertEquals(List(4) { Outcome.NO_ANSWER }, phone.days("own"))
        assertEquals(at("2027-01-05T07:00"), phone.next)
    }

    @Test fun `only the next one is skipped, and it can be undone`() {
        engine.save(own(days = workdays))
        engine.skipNext("own")
        assertEquals("2026-12-30", engine.owns().single().skip)
        assertEquals(at("2026-12-31T07:00"), phone.next)
        engine.unskip("own")
        assertEquals(at("2026-12-30T07:00"), phone.next)
        engine.skipNext("own")
        phone.until("2026-12-31T07:00")
        assertEquals(listOf(at("2026-12-31T07:00")), rang())
    }

    @Test fun `ten more minutes, as many times as one wants`() {
        engine.save(own())
        phone.until("2026-12-30T07:00")
        repeat(3) {
            assertTrue(phone.scene.canSnooze)
            engine.snooze()
            assertEquals(Mode.SNOOZED, phone.scene.mode)
            phone.pass(10 * MINUTE)
            assertEquals(Mode.RINGING, phone.scene.mode)
        }
        engine.snooze()
        engine.stop()
        phone.pass(HOUR)
        assertEquals(Mode.IDLE, phone.scene.mode)
        assertEquals(4, rang().size)
    }

    @Test fun `the alarms of others cannot be snoozed, not even when they ring together with one's own`() {
        engine.allow("ana", Permission())
        engine.save(own())
        engine.put(Alarm("theirs", at("2026-12-30T07:00"), sender = "ana", reported = true, insistence = Insistence(snoozeMs = MINUTE)))
        phone.until("2026-12-30T07:00")
        assertFalse(phone.scene.canSnooze)
        engine.snooze()
        assertEquals(listOf("theirs"), phone.scene.rows.map { it.alarm.id })
    }

    @Test fun `a snooze survives a reboot`() {
        engine.save(own())
        phone.until("2026-12-30T07:00")
        engine.snooze()
        phone.reboot(2 * MINUTE)
        assertEquals(Mode.SNOOZED, phone.scene.mode)
        phone.pass(8 * MINUTE)
        assertEquals(Mode.RINGING, phone.scene.mode)
    }

    @Test fun `a reboot, a trip and a wrong clock`() {
        engine.save(own(days = workdays))
        phone.reboot(MINUTE)
        assertEquals(at("2026-12-30T07:00"), phone.next)
        val madrid = ZoneId.of("Europe/Madrid")
        phone.travel(madrid)
        assertEquals(at("2026-12-30T07:00", madrid), phone.next)
        // Its clock is the one that is seen, even if the server says otherwise.
        engine.serverTime(phone.now() + 3 * HOUR)
        engine.tick(Wake.APP)
        assertEquals(at("2026-12-30T07:00", madrid), phone.next)
    }

    @Test fun `each day that the phone was off is in the history, and the next one rings`() {
        engine.save(own(days = setOf(1, 2, 3, 4, 5, 6, 7)))
        phone.reboot(3 * DAY)
        assertEquals(List(3) { Outcome.NOT_RUNG }, phone.days("own"))
        assertEquals(List(3) { Reason.DEVICE_OFF }, phone.missed.map { it.trace.reason })
        assertEquals(at("2027-01-02T07:00"), phone.next)
        // After months, only the last days.
        phone.reboot(90 * DAY)
        assertTrue(phone.missed.size in 8..12)
        assertEquals(1, phone.slots.size)
    }

    @Test fun `changing it while it rings makes it quiet`() {
        engine.save(own())
        phone.until("2026-12-30T07:00")
        engine.save(own("08:00"))
        assertEquals(Mode.IDLE, phone.scene.mode)
        assertEquals(at("2026-12-30T08:00"), phone.next)
        engine.save(own("08:00").copy(enabled = false))
        assertNull(phone.next)
        engine.delete("own")
        assertEquals(emptyList<OwnAlarm>(), engine.owns())
    }

    @Test fun `a pause of everybody does not touch it`() {
        engine.save(own(days = workdays))
        engine.cutAll()
        phone.until("2026-12-30T07:00")
        assertEquals(Mode.RINGING, phone.scene.mode)
        engine.signedOut()
        assertEquals(Mode.RINGING, phone.scene.mode)
        assertEquals(1, engine.owns().size)
    }

    @Test fun `a nap rings once and leaves nothing`() {
        engine.nap("nap", 20 * MINUTE)
        phone.travel(ZoneId.of("Europe/Madrid"))
        phone.pass(20 * MINUTE)
        assertEquals(Mode.RINGING, phone.scene.mode)
        engine.awake()
        assertEquals(emptyList<OwnAlarm>(), engine.owns())
        assertNull(phone.next)
    }

    @Test fun `what is saved as text comes back the same`() {
        val style = Style(false, 35, 9_000, false, true, "content://media/x|y")
        assertEquals(style, Style.decode(style.encode()))
        assertEquals(Style(), Style.decode(Style().encode()))
        assertEquals(Insistence.OWN, Insistence.decode(Insistence.OWN.encode()))
    }

    @Test fun `for one day, and it stays off afterwards with its date`() {
        assertTrue(engine.save(OwnAlarm("exam", "07:00", date = "2027-01-04")))
        assertEquals(at("2027-01-04T07:00"), phone.next)
        phone.until("2027-01-04T06:59")
        assertEquals(Mode.IDLE, phone.scene.mode)
        phone.until("2027-01-04T07:00")
        assertEquals(Mode.RINGING, phone.scene.mode)
        engine.awake()
        assertEquals("2027-01-04" to false, engine.owns().single().run { date to enabled })
        // That day passed: it cannot be turned on again without another one.
        assertFalse(engine.save(engine.owns().single().copy(enabled = true)))
        assertFalse(engine.owns().single().enabled)
        assertNull(phone.next)
    }

    @Test fun `with days, the date is the first one that counts`() {
        engine.save(OwnAlarm("class", "07:00", setOf(1), date = "2027-01-10"))
        assertEquals(at("2027-01-11T07:00"), phone.next)
        engine.save(OwnAlarm("class", "07:00", setOf(1), date = "2020-01-01"))
        assertEquals(at("2027-01-04T07:00"), phone.next)
    }
}
