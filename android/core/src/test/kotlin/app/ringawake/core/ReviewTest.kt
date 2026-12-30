package app.ringawake.core

import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

/** What the independent review found. It starts on Tuesday 29 at 23:00. */
class ReviewTest {
    private val phone = Phone()
    private val engine get() = phone.engine
    private val workdays = setOf(1, 2, 3, 4, 5)
    private val madrid = ZoneId.of("Europe/Madrid")
    private fun rang() = phone.scenes.filter { it.second == Mode.RINGING }.map { it.first }
    private fun daily(id: String) = Alarm(id, at("2026-12-30T07:00"), sender = "ana", reported = true, local = "2026-12-30T07:00", repeat = Repeat(workdays, "2026-12-29"))

    @Test fun `skipping twice does not bring back the first day`() {
        engine.allow("ana", Permission())
        engine.save(OwnAlarm("own", "07:00", workdays))
        engine.put(daily("theirs"))
        for (id in listOf("own", "theirs")) {
            engine.skipNext(id)
            engine.skipNext(id)
        }
        // Any look at the time does it: opening the app, a message, the keeper.
        engine.tick(Wake.APP)
        phone.until("2026-12-30T12:00")
        assertEquals(emptyList<Long>(), rang())
        assertEquals(1, engine.orders().size)
        phone.until("2026-12-31T07:00")
        assertEquals(listOf(at("2026-12-31T07:00")), rang())
        engine.awake()
        // That day is behind: another one can be skipped.
        engine.skipNext("own")
        assertEquals("2027-01-01", engine.owns().single().skip)
    }

    @Test fun `a trip that puts it a few minutes ago makes it ring, not lose it`() {
        engine.allow("ana", Permission())
        // 23:00 in Lima is 05:00 in Madrid.
        engine.save(OwnAlarm("own", "04:55"))
        engine.put(Alarm("theirs", at("2026-12-30T04:55"), sender = "ana", reported = true, local = "2026-12-30T04:55"))
        phone.travel(madrid)
        assertEquals(setOf("own", "theirs"), phone.scene.rows.map { it.alarm.id }.toSet())
        assertEquals(Mode.RINGING, phone.scene.mode)
        assertEquals(0, phone.missed.size)
    }

    @Test fun `a shorter pause does not cut a longer one`() {
        engine.allow("ana", Permission())
        engine.pauseAll()
        engine.pauseAll(phone.now() + HOUR)
        phone.pass(2 * HOUR)
        engine.put(Alarm("now", phone.now(), kind = Kind.NOW, sender = "ana", reported = true), Wake.MESSAGE)
        assertEquals(Mode.IDLE, phone.scene.mode)
    }

    @Test fun `without space on the disk it rings anyway, and turning it off works`() {
        engine.save(OwnAlarm("own", "07:00"))
        engine.save(OwnAlarm("later", "09:00"))
        phone.until("2026-12-30T06:59")
        phone.store.full = true
        fun step(to: String, does: () -> Unit = { engine.tick(Wake.ALARM) }) {
            phone.jump(at(to) - phone.now())
            try { does() } catch (_: IllegalStateException) { }
        }
        step("2026-12-30T07:00")
        assertEquals(Mode.RINGING, phone.scene.mode)
        step("2026-12-30T07:02")
        assertEquals(Mode.PAUSED, phone.scene.mode)
        step("2026-12-30T07:03")
        assertEquals(Mode.RINGING to 2, phone.scene.mode to phone.scene.rows.single().round)
        step("2026-12-30T07:03:10") { engine.stop() }
        assertEquals(Mode.IDLE, phone.scene.mode)
        step("2026-12-30T07:03:20")
        assertEquals(Mode.IDLE, phone.scene.mode)
        // With space again, what was turned off stays off and the next one rings as always.
        phone.store.full = false
        engine.tick(Wake.WATCHDOG)
        assertEquals(Mode.IDLE, phone.scene.mode)
        assertEquals(listOf(Outcome.STOPPED), phone.days("own"))
        phone.until("2026-12-30T09:00")
        assertEquals(listOf("later"), phone.scene.rows.map { it.alarm.id })
    }

    @Test fun `turned off without space, it stays off although the process dies`() {
        engine.save(OwnAlarm("own", "07:00", workdays))
        phone.until("2026-12-30T06:59")
        phone.store.full = true
        fun quietly(does: () -> Unit) = try { does() } catch (_: IllegalStateException) { }
        phone.jump(2 * MINUTE)
        quietly { engine.tick(Wake.ALARM) }
        assertEquals(Mode.RINGING, phone.scene.mode)
        quietly { engine.stop() }
        quietly { phone.restart(Wake.WATCHDOG) }
        assertEquals(Mode.IDLE, phone.scene.mode)
        phone.store.full = false
        phone.restart(Wake.APP)
        assertEquals(Mode.IDLE, phone.scene.mode)
        assertEquals(listOf(Outcome.STOPPED), phone.days("own"))
        assertEquals("", phone.aside.text)
    }

    @Test fun `moving the clock back after it rang does not make it ring again`() {
        engine.save(OwnAlarm("own", "07:00", workdays))
        phone.until("2026-12-30T07:00")
        engine.awake()
        phone.setClock(at("2026-12-30T06:59:40"))
        phone.until("2026-12-30T12:00")
        assertEquals(1, rang().size)
        phone.until("2026-12-31T07:00")
        assertEquals(2, rang().size)
    }

    @Test fun `flying west after it rang does not make it ring again that day`() {
        engine.save(OwnAlarm("own", "07:00", workdays))
        phone.until("2026-12-30T07:00")
        engine.awake()
        // There it is 04:00.
        phone.travel(ZoneId.of("America/Tijuana"))
        phone.pass(5 * HOUR)
        assertEquals(1, rang().size)
        phone.pass(22 * HOUR)
        assertEquals(2, rang().size)
    }

    @Test fun `a clock that jumped to the future and came back loses no day`() {
        engine.save(OwnAlarm("own", "07:00", workdays))
        phone.setClock(at("2027-03-01T10:00"))
        phone.setClock(at("2026-12-30T06:00"))
        phone.until("2026-12-30T07:00")
        assertEquals(Mode.RINGING, phone.scene.mode)
    }
}
