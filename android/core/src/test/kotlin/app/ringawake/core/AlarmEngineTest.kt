package app.ringawake.core

import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlarmEngineTest {
    private val phone = Phone()
    private val engine get() = phone.engine
    private val seven = at("2026-12-30T07:00")

    // Of oneself, set from the web: the server is told, and no permission is needed.
    private fun scheduled(id: String = "a", at: Long = seven, rev: Int = 1) = Alarm(id, at, rev, reported = true)
    private fun now(id: String = "n", rev: Int = 1) = Alarm(id, phone.now(), rev, Kind.NOW, reported = true)
    private fun allow(vararg senders: String) = senders.forEach { engine.allow(it, Permission()) }

    // --- Saving and programming ----------------------------------------------------------------------

    @Test fun `it is confirmed as stored only once the system accepted it`() {
        phone.allowed = false
        assertEquals(PutResult.NOT_SCHEDULED, engine.put(scheduled()))
        assertEquals(emptyList<String>(), phone.states("a"))
        phone.allowed = true
        engine.tick(Wake.CLOCK)
        assertEquals(listOf("stored"), phone.states("a"))
        assertEquals(listOf(seven), phone.slots)
    }

    @Test fun `the chain reaches the last one of many`() {
        val many = List(100) { scheduled("m$it", at("2026-12-29T23:30") + it * 20 * MINUTE).copy(insistence = Insistence(1, 10 * SECOND, checks = 0)) }
        many.forEach { engine.put(it) }
        assertEquals(AlarmEngine.SLOTS, phone.slots.size)
        phone.pass(3 * DAY)
        assertEquals(100, Reliability.of(engine.rows()).onTime)
    }

    @Test fun `losing one alarm of the system does not break the chain`() {
        engine.put(scheduled("a", seven))
        engine.put(scheduled("b", seven + 10 * MINUTE))
        phone.slots = phone.slots.drop(1)
        phone.until(seven + 10 * MINUTE)
        assertEquals(10 * MINUTE, Reliability.delayOf(phone.row("a")))
        assertEquals(0L, Reliability.delayOf(phone.row("b")))
    }

    // --- Repeated, old, expired -------------------------------------------------------------------------

    @Test fun `the same message twice rings once`() {
        val message = now()
        assertEquals(PutResult.STORED, engine.put(message, Wake.MESSAGE))
        phone.pass(SECOND)
        engine.stop()
        engine.awake()
        assertEquals(PutResult.DUPLICATE, engine.put(message, Wake.MESSAGE))
        phone.pass(HOUR)
        assertEquals(listOf(Mode.RINGING, Mode.WAITING, Mode.IDLE), phone.modes())
    }

    @Test fun `a repeated message does not start again what is ringing`() {
        val message = now()
        engine.put(message)
        phone.pass(90 * SECOND)
        engine.put(message)
        phone.pass(40 * SECOND)
        assertEquals(Mode.PAUSED, phone.scene.mode)
    }

    @Test fun `a now that arrives after 10 minutes does not ring`() {
        val message = now()
        phone.jump(11 * MINUTE)
        assertEquals(PutResult.EXPIRED, engine.put(message, Wake.MESSAGE))
        assertEquals(emptyList<Mode>(), phone.modes())
        assertEquals(listOf("refused"), phone.states("n"))
        assertEquals(Reason.EXPIRED, phone.missed.single().trace.reason)
    }

    @Test fun `an old version does not undo a new one`() {
        engine.put(scheduled(at = seven + HOUR, rev = 2))
        assertEquals(PutResult.DUPLICATE, engine.put(scheduled(rev = 1)))
        phone.until(seven + 30 * MINUTE)
        assertEquals(emptyList<Mode>(), phone.modes())
        phone.until(seven + HOUR)
        assertEquals(Mode.RINGING, phone.scene.mode)
    }

    @Test fun `a creation that arrives after its cancellation does not ring`() {
        engine.cancel("a", 2)
        assertEquals(PutResult.DUPLICATE, engine.put(scheduled(rev = 1)))
        phone.until(seven + HOUR)
        assertEquals(emptyList<Mode>(), phone.modes())
    }

    @Test fun `cancelling and moving also work while it rings`() {
        engine.put(now("x"))
        engine.put(now("y"))
        engine.cancel("x", 2)
        assertEquals(listOf("y"), phone.scene.rows.map { it.alarm.id })
        engine.put(scheduled("y", seven, rev = 2))
        assertEquals(Mode.IDLE, phone.scene.mode)
        phone.until(seven)
        assertEquals(Mode.RINGING, phone.scene.mode)
    }

    @Test fun `an old cancellation does not touch a newer version`() {
        engine.put(scheduled(rev = 3))
        engine.cancel("a", 2)
        phone.until(seven)
        assertEquals(Mode.RINGING, phone.scene.mode)
    }

    // --- Rounds ------------------------------------------------------------------------------------------

    @Test fun `three rounds of two minutes with one of pause, and silence after eight`() {
        engine.put(scheduled())
        phone.until(seven + HOUR)
        assertEquals(
            listOf(0L to Mode.RINGING, 2L to Mode.PAUSED, 3L to Mode.RINGING, 5L to Mode.PAUSED, 6L to Mode.RINGING, 8L to Mode.IDLE),
            phone.scenes.map { (it.first - seven) / MINUTE to it.second },
        )
        assertEquals(listOf("stored", "ringing", "round_ended", "ringing", "round_ended", "ringing", "no_answer"), phone.states("a"))
        assertEquals(Outcome.NO_ANSWER, phone.row("a").outcome)
    }

    @Test fun `the volume button silences only that round`() {
        engine.put(scheduled())
        phone.until(seven + 30 * SECOND)
        engine.silenceRound()
        assertEquals(Mode.PAUSED, phone.scene.mode)
        phone.pass(MINUTE)
        assertEquals(Mode.RINGING, phone.scene.mode)
        phone.pass(3 * MINUTE)
        engine.silenceRound()
        assertEquals(Mode.WAITING, phone.scene.mode)
    }

    @Test fun `turning it off in the pause also stops the next round`() {
        engine.put(scheduled().copy(insistence = Insistence(checks = 0)))
        phone.until(seven + 150 * SECOND)
        engine.stop()
        phone.pass(HOUR)
        assertEquals(Outcome.STOPPED, phone.row("a").outcome)
        assertEquals(1, phone.states("a").count { it == "ringing" })
    }

    // --- Second check --------------------------------------------------------------------------------------

    @Test fun `turning it off is not being awake, it asks and rings again, twice at most`() {
        engine.put(scheduled())
        phone.until(seven)
        engine.stop()
        assertEquals("stopped", phone.states("a").last())
        phone.pass(5 * MINUTE)
        assertEquals(Mode.CHECKING, phone.scene.mode)
        phone.pass(59 * SECOND)
        assertEquals(Mode.CHECKING, phone.scene.mode)
        phone.pass(SECOND)
        assertEquals(Mode.RINGING, phone.scene.mode)
        engine.stop()
        phone.pass(6 * MINUTE)
        assertEquals(Mode.RINGING, phone.scene.mode)
        engine.stop()
        assertEquals(Mode.IDLE, phone.scene.mode)
        phone.pass(HOUR)
        assertEquals(Mode.IDLE, phone.scene.mode)
        assertEquals(Outcome.STOPPED, phone.row("a").outcome)
    }

    @Test fun `answering that one is awake ends everything, at any moment`() {
        for ((id, wait) in listOf("ringing" to 0L, "waiting" to MINUTE, "checking" to 5 * MINUTE + SECOND)) {
            engine.put(now(id))
            phone.pass(SECOND)
            if (wait > 0) { engine.stop(); phone.pass(wait) }
            engine.awake()
            assertEquals(Mode.IDLE, phone.scene.mode)
            assertEquals("awake", phone.states(id).last())
            phone.pass(HOUR)
            assertEquals(Mode.IDLE, phone.scene.mode)
        }
    }

    // --- Several at once --------------------------------------------------------------------------------------

    @Test fun `two at the same time are turned off together`() {
        engine.put(scheduled("a"))
        engine.put(scheduled("b"))
        phone.until(seven)
        assertEquals(2, phone.scene.rows.size)
        engine.stop()
        assertEquals(listOf(Phase.WAITING, Phase.WAITING), engine.rows().map { it.phase })
    }

    @Test fun `a new one rings even if another waits for its check`() {
        engine.put(scheduled("a"))
        engine.put(scheduled("b", seven + 3 * MINUTE))
        phone.until(seven)
        engine.stop()
        phone.until(seven + 3 * MINUTE)
        assertEquals(listOf("b"), phone.scene.rows.map { it.alarm.id })
        engine.awake()
        phone.pass(HOUR)
        assertEquals(Mode.IDLE, phone.scene.mode)
    }

    // --- Never a silent failure --------------------------------------------------------------------------------

    @Test fun `it is never said that it rings if nothing was heard`() {
        phone.obstacle = Reason.TOTAL_SILENCE
        engine.put(scheduled())
        phone.until(seven + HOUR)
        assertEquals(listOf("stored", "not_rung"), phone.states("a"))
        assertEquals(Reason.TOTAL_SILENCE, phone.row("a").trace.reason)
    }

    @Test fun `if the obstacle goes away halfway, it counts from then`() {
        phone.obstacle = Reason.TOTAL_SILENCE
        engine.put(scheduled())
        phone.until(seven + MINUTE)
        phone.obstacle = null
        phone.pass(30 * SECOND)
        assertEquals(MINUTE, Reliability.delayOf(phone.row("a")))
        assertNull(phone.row("a").trace.reason)
    }

    @Test fun `a service that never tells anything is a failure with its reason`() {
        engine.put(scheduled())
        while (phone.now() < seven + HOUR) { phone.jump(MINUTE); engine.tick(Wake.ALARM) }
        assertEquals(Outcome.NOT_RUNG, phone.row("a").outcome)
        assertEquals(Reason.SERVICE_BLOCKED, phone.row("a").trace.reason)
    }

    @Test fun `late but within half an hour it rings, later it is reported`() {
        engine.put(scheduled("a"))
        phone.jump(seven + 20 * MINUTE - phone.now())
        engine.tick(Wake.KEEPER)
        assertEquals(Mode.RINGING, phone.scene.mode)
        assertEquals(Wake.KEEPER, phone.row("a").trace.firedBy)
        engine.awake()
        engine.put(scheduled("b", seven + HOUR))
        phone.jump(2 * HOUR)
        engine.tick(Wake.APP)
        assertEquals(Reason.NOT_DELIVERED, phone.missed.single().trace.reason)
    }

    // --- Reboot and dead process ----------------------------------------------------------------------------------

    @Test fun `after a reboot everything is programmed again`() {
        engine.put(scheduled())
        phone.reboot(MINUTE)
        assertEquals(listOf(seven), phone.slots)
        phone.until(seven)
        assertEquals(Mode.RINGING, phone.scene.mode)
        assertEquals(1, phone.states("a").count { it == "stored" })
    }

    @Test fun `each kind of loss has its own reason`() {
        engine.put(scheduled("off"))
        phone.until(seven - MINUTE)
        phone.reboot(HOUR)
        assertEquals(Reason.DEVICE_OFF, phone.row("off").trace.reason)

        engine.put(scheduled("untold", seven + 3 * HOUR))
        phone.reboot(MINUTE, told = false)
        phone.jump(4 * HOUR)
        phone.restart(Wake.APP)
        assertEquals(Reason.REBOOT_UNTOLD, phone.row("untold").trace.reason)

        engine.put(scheduled("clock", phone.now() + HOUR))
        phone.setClock(phone.now() + 5 * HOUR)
        assertEquals(Reason.CLOCK_CHANGED, phone.row("clock").trace.reason)

        phone.allowed = false
        engine.put(scheduled("refused", phone.now() + HOUR))
        phone.jump(2 * HOUR)
        engine.tick(Wake.APP)
        assertEquals(Reason.NOT_SCHEDULED, phone.row("refused").trace.reason)
        assertEquals(4, phone.missed.size)
    }

    @Test fun `off at its time, even if the first news after turning it on is the clock`() {
        engine.put(scheduled("off"))
        phone.until(seven - MINUTE)
        phone.reboot(HOUR, told = false)
        phone.restart(Wake.CLOCK)
        assertEquals(Reason.DEVICE_OFF, phone.row("off").trace.reason)

        // And with the phone on, moving the clock is not having been off, whoever notices it.
        phone.engine.put(scheduled("clock", phone.now() + HOUR))
        phone.setClock(phone.now() + 5 * HOUR)
        assertEquals(Reason.CLOCK_CHANGED, phone.row("clock").trace.reason)
    }

    @Test fun `a process killed while it rings goes on with the same round`() {
        engine.put(scheduled())
        phone.until(seven + 30 * SECOND)
        phone.jump(20 * SECOND)
        phone.restart(Wake.WATCHDOG)
        assertEquals(Mode.RINGING, phone.scene.mode)
        assertEquals(1, phone.scene.rows.single().round)
        phone.until(seven + 2 * MINUTE)
        assertEquals(Mode.PAUSED, phone.scene.mode)
    }

    @Test fun `a round is not lost by being dead when it should have started`() {
        engine.put(scheduled())
        phone.until(seven + 30 * SECOND)
        phone.jump(6 * MINUTE)
        phone.restart(Wake.WATCHDOG)
        assertEquals(Mode.RINGING, phone.scene.mode)
        assertEquals(2, phone.scene.rows.single().round)
    }

    @Test fun `what was half done yesterday does not ring today`() {
        engine.put(scheduled("a"))
        phone.until(seven)
        engine.stop()
        phone.jump(3 * HOUR)
        phone.restart(Wake.APP)
        assertEquals(Mode.IDLE, phone.scene.mode)
        assertEquals(Outcome.STOPPED, phone.row("a").outcome)
        assertEquals(1, phone.states("a").count { it == "stopped" })
    }

    // --- Clock and zone ----------------------------------------------------------------------------------------------

    @Test fun `seven in the morning is still seven after a trip, and a fixed instant does not move`() {
        engine.put(scheduled("local").copy(local = "2026-12-30T07:00"))
        engine.put(scheduled("fixed"))
        val madrid = ZoneId.of("Europe/Madrid")
        phone.travel(madrid)
        // It is already 05:00 of the 30th there.
        assertEquals(at("2026-12-30T07:00", madrid), phone.row("local").alarm.at)
        assertEquals(seven, phone.row("fixed").alarm.at)
    }

    @Test fun `if that time already passed in the new zone it is told`() {
        engine.put(scheduled(at = at("2026-12-30T03:00")).copy(local = "2026-12-30T03:00"))
        phone.travel(ZoneId.of("Europe/Madrid"))
        assertEquals(Reason.ZONE_CHANGED, phone.missed.single().trace.reason)
        assertEquals(Mode.IDLE, phone.scene.mode)
    }

    @Test fun `with the clock moved back a round does not last hours`() {
        engine.put(scheduled())
        phone.until(seven + MINUTE)
        phone.setClock(seven - 3 * HOUR)
        phone.pass(2 * MINUTE)
        assertEquals(Mode.PAUSED, phone.scene.mode)
    }

    @Test fun `a time that the clock change skips or repeats`() {
        val madrid = ZoneId.of("Europe/Madrid")
        assertEquals(at("2027-03-28T03:00", madrid), LocalTimes.instant("2027-03-28T02:30", madrid))
        assertEquals(java.time.Instant.parse("2027-10-31T00:30:00Z").toEpochMilli(), LocalTimes.instant("2027-10-31T02:30", madrid))
    }

    // --- Paused and revoked -------------------------------------------------------------------------------------------

    @Test fun `pausing somebody stops everything of theirs, also the check, and nothing of the others`() {
        allow("ana", "luis", "eva")
        engine.put(now("ana").copy(sender = "ana"))
        engine.put(now("luis").copy(sender = "luis"))
        engine.put(scheduled("later", phone.now() + 3 * HOUR).copy(sender = "ana"))
        engine.put(scheduled("other day", phone.now() + 20 * HOUR).copy(sender = "ana"))
        phone.pass(SECOND)
        engine.pause("ana", phone.now() + 6 * HOUR)
        assertEquals(listOf("luis"), phone.scene.rows.map { it.alarm.id })
        // The same as turning it off, which is what whoever created it sees.
        assertEquals("stopped", phone.states("ana").last())
        engine.awake()
        assertEquals(PutResult.REFUSED, engine.put(now("again").copy(sender = "ana"), Wake.MESSAGE))
        assertEquals(Reason.MUTED, phone.row("again").trace.reason)
        assertEquals(PutResult.STORED, engine.put(now("friend").copy(sender = "eva"), Wake.MESSAGE))
        engine.awake()
        phone.pass(10 * HOUR)
        assertEquals(Mode.IDLE, phone.scene.mode)
        // The server does the same when it gets the order: there is nothing to tell one by one.
        assertEquals(listOf("stored"), phone.states("later"))
        assertEquals(Phase.CLOSED, phone.row("later").phase)
        assertEquals(0, phone.missed.size)
        phone.pass(10 * HOUR)
        assertEquals(Mode.RINGING, phone.scene.mode)
    }

    @Test fun `pausing while it waits or asks does not repeat that it was turned off`() {
        for (wait in listOf(MINUTE, 5 * MINUTE + SECOND)) {
            allow("s$wait")
            engine.put(now("m$wait").copy(sender = "s$wait"))
            phone.pass(SECOND)
            engine.stop()
            phone.pass(wait)
            engine.pause("s$wait", phone.now() + DAY)
            phone.pass(HOUR)
            assertEquals(listOf("stored", "ringing", "stopped"), phone.states("m$wait"))
        }
    }

    @Test fun `the pause only reaches what is set for before its end`() {
        val end = seven + HOUR
        allow("ana")
        engine.put(scheduled("before", end - 1).copy(sender = "ana"))
        engine.put(scheduled("at the end", end).copy(sender = "ana", insistence = Insistence(checks = 0)))
        engine.pause("ana", end)
        assertEquals(PutResult.REFUSED, engine.put(scheduled("new before", end - MINUTE).copy(sender = "ana")))
        assertEquals(PutResult.STORED, engine.put(scheduled("new after", end + HOUR).copy(sender = "ana")))
        phone.until(end - 1)
        assertEquals(Mode.IDLE, phone.scene.mode)
        phone.until(end)
        assertEquals(listOf("at the end"), phone.scene.rows.map { it.alarm.id })
        phone.until(end + HOUR)
        assertEquals(listOf("new after"), phone.scene.rows.map { it.alarm.id })
    }

    @Test fun `a revocation while it rings, waits or asks ends everything of theirs and nothing of the others`() {
        for (wait in listOf(0L, MINUTE, 5 * MINUTE + SECOND)) {
            allow("ana", "luis")
            engine.put(now("r$wait").copy(sender = "ana"))
            engine.put(scheduled("saved$wait", phone.now() + 10 * HOUR).copy(sender = "ana"))
            phone.pass(SECOND)
            if (wait > 0) { engine.stop(); phone.pass(wait) }
            engine.put(now("other$wait").copy(sender = "luis", insistence = Insistence(rounds = 1, checks = 0)))
            engine.revoke("ana")
            assertEquals(listOf("other$wait"), phone.scene.rows.map { it.alarm.id })
            phone.pass(12 * HOUR)
            // The same as turning it off, once.
            assertEquals(listOf("stored", "ringing", "stopped"), phone.states("r$wait"))
            assertEquals(Outcome.CANCELLED, phone.row("saved$wait").outcome)
            assertEquals(PutResult.REFUSED, engine.put(now("tardy$wait").copy(sender = "ana"), Wake.MESSAGE))
        }
        assertEquals(List(3) { Order.Type.REVOKE }, engine.orders().map { it.type })
    }

    @Test fun `cutting everything off leaves only the alarms of one's own`() {
        allow("ana", "luis")
        engine.put(now("ana").copy(sender = "ana"))
        engine.put(now("luis").copy(sender = "luis"))
        engine.put(scheduled("saved").copy(sender = "luis"))
        engine.put(now("mine"))
        phone.pass(SECOND)
        engine.cutAll()
        assertEquals(listOf("mine"), phone.scene.rows.map { it.alarm.id })
        assertEquals("stopped", phone.states("ana").last())
        assertEquals(Phase.CLOSED, phone.row("saved").phase)
        assertEquals(PutResult.REFUSED, engine.put(now("again").copy(sender = "ana"), Wake.MESSAGE))
        assertEquals(PutResult.STORED, engine.put(scheduled("mine too")))
        assertEquals(listOf(Order.Type.CUT_ALL), engine.orders().map { it.type })
    }

    @Test fun `the general pause keeps what is set for after it, and whoever was paused on their own`() {
        allow("ana", "luis")
        engine.pause("ana", seven + DAY)
        engine.put(scheduled("inside").copy(sender = "luis"))
        engine.put(scheduled("after", seven + 2 * HOUR).copy(sender = "luis", insistence = Insistence(checks = 0)))
        engine.put(scheduled("mine", seven).copy(insistence = Insistence(rounds = 1, checks = 0)))
        engine.pauseAll(seven + HOUR)
        phone.until(seven)
        assertEquals(listOf("mine"), phone.scene.rows.map { it.alarm.id })
        assertEquals(Phase.CLOSED, phone.row("inside").phase)
        phone.until(seven + 2 * HOUR)
        assertEquals(listOf("after"), phone.scene.rows.map { it.alarm.id })
        assertEquals(PutResult.REFUSED, engine.put(scheduled("ana", phone.now() + HOUR).copy(sender = "ana")))
    }

    @Test fun `expiring only limits the first start`() {
        val message = now()
        phone.jump(9 * MINUTE)
        engine.put(message, Wake.MESSAGE)
        phone.pass(SECOND)
        phone.pass(7 * MINUTE)
        assertEquals(3, phone.states("n").count { it == "ringing" })
        engine.stop()
        phone.pass(6 * MINUTE)
        // Long after `expiresAt`, and it still insists because nobody answered.
        assertEquals(Mode.RINGING, phone.scene.mode)
    }

    @Test fun `off at its time is not the same as arriving expired`() {
        engine.put(scheduled("saved"))
        phone.until(seven - MINUTE)
        phone.reboot(HOUR)
        val message = Alarm("late", phone.now() - 11 * MINUTE, kind = Kind.NOW, reported = true)
        engine.put(message, Wake.MESSAGE)
        assertEquals(listOf("stored", "not_rung"), phone.states("saved"))
        assertEquals(listOf("refused"), phone.states("late"))
        assertEquals(listOf(Reason.DEVICE_OFF, Reason.EXPIRED), phone.store.events().mapNotNull { it.reason })
    }

    @Test fun `a pause is never shortened by mistake, and it can be removed`() {
        allow("ana")
        engine.pause("ana", phone.now() + 10 * HOUR)
        engine.pause("ana", phone.now() + HOUR)
        assertEquals(PutResult.REFUSED, engine.put(scheduled("b", phone.now() + 5 * HOUR).copy(sender = "ana")))
        allow("ana")
        assertEquals(PutResult.STORED, engine.put(scheduled("c", phone.now() + 5 * HOUR).copy(sender = "ana")))
    }

    @Test fun `until tomorrow is always some hours of peace`() {
        fun until(local: String) = LocalTimes.untilTomorrow(at(local), LIMA)
        assertEquals(at("2026-12-31T05:00"), until("2026-12-30T06:40"))
        assertEquals(at("2026-12-31T05:00"), until("2026-12-30T23:30"))
        assertEquals(at("2026-12-30T05:00"), until("2026-12-30T00:30"))
        assertEquals(at("2026-12-31T05:00"), until("2026-12-30T04:50"))
    }

    // --- Calls ---------------------------------------------------------------------------------------------------------

    @Test fun `in a call it is shown from the beginning and it rings as soon as the call ends`() {
        phone.call = true
        engine.put(scheduled())
        phone.until(seven + MINUTE)
        assertEquals(Mode.HELD, phone.scene.mode)
        assertEquals(seven + AlarmEngine.HOLD, phone.scene.until)
        assertFalse("ringing" in phone.states("a"))
        phone.call = false
        assertEquals(Mode.RINGING, phone.scene.mode)
        assertEquals("ringing", phone.states("a").last())
    }

    @Test fun `after two minutes it rings although the call goes on, and nothing is lost`() {
        phone.call = true
        engine.put(scheduled())
        phone.until(seven + AlarmEngine.HOLD - SECOND)
        assertEquals(Mode.HELD, phone.scene.mode)
        phone.pass(2 * SECOND)
        assertEquals(Mode.RINGING, phone.scene.mode)
        assertTrue(phone.missed.isEmpty())
    }

    @Test fun `waiting for the call does not take it out of its schedule nor of its ten minutes`() {
        phone.call = true
        engine.allow("ana", Permission(startMin = 0, endMin = 7 * 60 + 1))
        engine.put(scheduled("last").copy(sender = "ana"))
        engine.put(scheduled("late").copy(expiresAt = seven + MINUTE))
        phone.until(seven + 3 * MINUTE)
        assertEquals(setOf("last", "late"), phone.scene.rows.mapTo(HashSet()) { it.alarm.id })
        assertEquals(Mode.RINGING, phone.scene.mode)
    }

    @Test fun `turned off while it only vibrates, that is what is told, and never that it rang`() {
        phone.call = true
        engine.put(scheduled())
        phone.until(seven + MINUTE)
        engine.stop()
        assertEquals(Mode.WAITING, phone.scene.mode)
        assertEquals(listOf("stored", "stopped"), phone.states("a"))
    }

    @Test fun `with the clock moved back in a call it does not wait for hours`() {
        phone.call = true
        engine.put(scheduled())
        phone.until(seven + MINUTE)
        phone.setClock(seven - HOUR)
        phone.pass(AlarmEngine.HOLD + SECOND)
        assertEquals(Mode.RINGING, phone.scene.mode)
    }

    @Test fun `revoking what waits for a call to end is not told as turned off, because it never sounded`() {
        phone.call = true
        allow("ana")
        engine.put(scheduled("held").copy(sender = "ana"))
        phone.until(seven + MINUTE)
        assertEquals(Mode.HELD, phone.scene.mode)
        engine.revoke("ana")
        phone.call = false
        phone.pass(HOUR)
        assertEquals(Mode.IDLE, phone.scene.mode)
        assertEquals(listOf("stored"), phone.states("held"))
        assertEquals(Outcome.CANCELLED, phone.row("held").outcome)
    }

    // --- Any order -------------------------------------------------------------------------------------------------------

    @Test fun `whatever happens, each alarm ends and nothing is said that was not heard`() {
        repeat(300) { seed ->
            val random = kotlin.random.Random(seed)
            val phone = Phone()
            repeat(4) { phone.engine.put(Alarm("r$it", phone.now() + random.nextLong(20 * MINUTE), kind = if (random.nextBoolean()) Kind.NOW else Kind.SCHEDULED, reported = true)) }
            repeat(40) {
                when (random.nextInt(10)) {
                    0 -> phone.engine.stop()
                    1 -> if (random.nextInt(4) == 0) phone.engine.awake()
                    2 -> phone.engine.silenceRound()
                    3 -> phone.jump(random.nextLong(5 * MINUTE))
                    4 -> phone.restart(Wake.WATCHDOG)
                    5 -> phone.reboot(random.nextLong(3 * MINUTE), told = random.nextBoolean())
                    6 -> phone.call = random.nextBoolean()
                    7 -> phone.obstacle = Reason.entries.random(random).takeIf { random.nextBoolean() }
                    else -> phone.pass(random.nextLong(3 * MINUTE))
                }
                // Something is always programmed while there is something to do.
                phone.engine.tick(Wake.KEEPER)
                assertEquals("seed $seed", phone.store.open().isNotEmpty(), phone.slots.isNotEmpty())
            }
            phone.call = false
            phone.pass(2 * HOUR)
            for (row in phone.engine.rows()) {
                assertEquals("seed $seed", Phase.CLOSED, row.phase)
                val states = phone.states(row.alarm.id)
                if (row.trace.soundedAt == null) assertTrue("seed $seed $states", "ringing" !in states && "no_answer" !in states && "round_ended" !in states)
                if (row.outcome == Outcome.NOT_RUNG) assertTrue("seed $seed", row.trace.reason != null)
            }
        }
    }
}
