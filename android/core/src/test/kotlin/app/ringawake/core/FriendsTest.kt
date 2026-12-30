package app.ringawake.core

import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the server brings: permissions, the whole state, alarms that repeat and the clock. */
class FriendsTest {
    private val phone = Phone()
    private val engine get() = phone.engine
    private val seven = at("2026-12-30T07:00")
    private val ana = mapOf("ana" to Permission())

    private fun alarm(id: String = "a", at: Long = seven, rev: Int = 1, seq: Long = 1) = Alarm(id, at, rev, sender = "ana", reported = true, seq = seq)
    private fun now(id: String = "n", seq: Long = 1) = alarm(id, phone.now(), seq = seq).copy(kind = Kind.NOW, expiresAt = phone.now() + 10 * MINUTE)
    private fun daily(id: String = "d", days: Set<Int> = setOf(1, 2, 3, 4, 5, 6, 7), until: Long = seven + 30 * DAY, skip: String? = null) =
        alarm(id).copy(expiresAt = seven + 10 * MINUTE, local = "2026-12-30T07:00", accepted = true, repeat = Repeat(days, "2026-12-30", until, skip))
    private fun state(seq: Long, vararg alarms: Alarm, permissions: Map<String, Permission> = ana, paused: Long = 0) =
        RemoteState(seq, phone.now(), permissions, paused, alarms.map { RemoteAlarm(RemoteAlarm.Action.RING, it) })

    // --- In doubt (D60) -------------------------------------------------------------------------------

    @Test fun `without permission here it is in doubt, and nothing is saved nor told`() {
        assertEquals(PutResult.DOUBTFUL, engine.put(now(), Wake.MESSAGE, sure = false))
        assertEquals(emptyList<Row>(), engine.rows())
        assertEquals(emptyList<Event>(), engine.events())
        assertEquals(Mode.IDLE, phone.scene.mode)
        engine.apply(state(2, now()))
        assertEquals(Mode.RINGING, phone.scene.mode)
    }

    @Test fun `with permission here nothing has to be asked`() {
        engine.apply(state(1))
        assertEquals(PutResult.STORED, engine.put(now(seq = 9), Wake.MESSAGE, sure = false))
        assertEquals(Mode.RINGING, phone.scene.mode)
    }

    @Test fun `what expired is refused without asking`() {
        val old = now()
        phone.jump(11 * MINUTE)
        assertEquals(PutResult.EXPIRED, engine.put(old, Wake.MESSAGE, sure = false))
        assertEquals(listOf("refused"), phone.states("n"))
    }

    @Test fun `the version that was here stays while the new one is in doubt`() {
        engine.apply(state(1, alarm()))
        engine.apply(state(2, alarm(), permissions = mapOf("ana" to Permission(startMin = 6 * 60, endMin = 8 * 60))))
        assertEquals(PutResult.DOUBTFUL, engine.put(alarm(at = seven + 3 * HOUR, rev = 2, seq = 3), Wake.MESSAGE, sure = false))
        assertEquals(seven, phone.next)
    }

    // --- Less permission, without a network ---------------------------------------------------------------

    @Test fun `cutting down the schedule rules at once, discards what no longer fits and is told`() {
        engine.apply(state(1, alarm(), alarm("late", at = seven + 3 * HOUR), alarm("yes", at = seven + 3 * HOUR).copy(accepted = true), daily()))
        engine.limit("ana", Limits(ask = false, wakeNow = false, startMin = 6 * 60, endMin = 8 * 60))
        assertEquals(Phase.PENDING, phone.row("a").phase)
        assertEquals(Outcome.CANCELLED, phone.row("late").outcome)
        assertEquals(Phase.PENDING, phone.row("yes").phase)
        assertEquals(Phase.PENDING, phone.row("d").phase)
        // What the server also does by itself is not told one by one.
        assertEquals(listOf("stored"), phone.states("late"))
        assertEquals(Order(Order.Type.LIMIT, "ana", seq = engine.orders().single().seq, limits = Limits(false, false, 360, 480)), engine.orders().single())
        assertEquals(PutResult.REFUSED, engine.put(now(), Wake.MESSAGE))
        // An old copy of the server does not undo it.
        engine.apply(state(2, alarm()))
        assertEquals(480, engine.permissions()["ana"]!!.endMin)
    }

    @Test fun `asking for each one leaves only what was accepted`() {
        engine.apply(state(1, alarm(), alarm("yes").copy(accepted = true)))
        engine.limit("ana", Limits(ask = true, wakeNow = true, startMin = 0, endMin = 24 * 60))
        assertEquals(Outcome.CANCELLED, phone.row("a").outcome)
        assertEquals(Phase.PENDING, phone.row("yes").phase)
    }

    @Test fun `cutting down never allows more`() {
        val day = Limits(ask = false, wakeNow = false, startMin = 300, endMin = 1320)
        engine.apply(state(1, permissions = mapOf("ana" to Permission().with(day))))
        engine.limit("ana", Limits(ask = false, wakeNow = true, startMin = 0, endMin = 1440))
        assertEquals(day, engine.permissions()["ana"]!!.limits)
        assertEquals(0, engine.orders().size)
        engine.limit("nobody", day)
        assertEquals(setOf("ana"), engine.permissions().keys)
    }

    @Test fun `what two schedules have in common`() {
        fun both(a: Pair<Int, Int>, b: Pair<Int, Int>) = Permissions.narrow(Limits(false, true, a.first, a.second), Limits(false, true, b.first, b.second))
        assertEquals(Limits(false, true, 400, 600), both(300 to 600, 400 to 900))
        assertEquals(Limits(false, true, 1380, 300), both(1320 to 360, 1380 to 300))
        assertEquals(Limits(false, true, 1320, 1440), both(1320 to 360, 600 to 1440))
        assertEquals(Limits(false, true, 0, 1440), both(0 to 1440, 0 to 1440))
        // Two stretches are left, and only one fits.
        assertEquals(Limits(false, true, 1200, 1440), both(1200 to 100, 60 to 1440))
        assertEquals(Limits(true, false, 300, 400), both(300 to 400, 500 to 600))
        for (a in 0 until 1440 step 97) for (b in 1..1440 step 89) for (c in 0 until 1440 step 211) for (d in 1..1440 step 173) if (a != b && c != d) {
            val got = both(a to b, c to d)
            assertTrue(got.startMin != got.endMin)
            if (!got.ask) for (minute in 0 until 1440 step 7) if (Permissions.inSchedule(minute, got.startMin, got.endMin)) {
                assertTrue(Permissions.inSchedule(minute, a, b) && Permissions.inSchedule(minute, c, d))
            }
        }
    }

    // --- Just before ringing -----------------------------------------------------------------------------

    @Test fun `the permission is checked again at its time, with what is here`() {
        engine.apply(state(1, alarm()))
        engine.allow("ana", Permission(startMin = 8 * 60, endMin = 9 * 60))
        phone.until(seven)
        assertEquals(Mode.IDLE, phone.scene.mode)
        assertEquals(listOf("stored", "refused"), phone.states("a"))
        // Outside the hours it would have to be accepted, and nobody did.
        assertEquals(Reason.NO_PERMISSION, phone.row("a").trace.reason)
        assertEquals(0, phone.missed.size)
    }

    @Test fun `an idle permission is renewed when it is used, but not after its end`() {
        val end = phone.now() + DAY
        engine.apply(state(1, permissions = mapOf("ana" to Permission(expiresAt = end, idle = true))))
        engine.put(now(), Wake.MESSAGE, serverTime = phone.now())
        assertEquals(phone.now() + Permission.IDLE_LASTS, engine.permissions()["ana"]!!.expiresAt)
        engine.apply(state(2, permissions = mapOf("ana" to Permission(expiresAt = phone.now() - 1, idle = true))))
        assertEquals(PutResult.REFUSED, engine.put(now("late"), Wake.MESSAGE, serverTime = phone.now()))
        assertEquals(Reason.PERMISSION_ENDED, phone.row("late").trace.reason)
    }

    // --- The whole state ------------------------------------------------------------------------------------

    @Test fun `what is no longer there is deleted and confirmed, except what is newer or has started`() {
        engine.apply(state(5, alarm("gone"), alarm("rings", phone.now())))
        engine.put(alarm("newer", seq = 9))
        engine.apply(state(6))
        assertEquals(listOf("stored", "cancelled"), phone.states("gone"))
        assertEquals(listOf("stored"), phone.states("newer"))
        assertEquals(Mode.RINGING, phone.scene.mode)
        assertEquals(6, engine.seq())
    }

    @Test fun `an older answer changes nothing`() {
        engine.apply(state(5, alarm()))
        assertFalse(engine.apply(state(4, permissions = emptyMap())))
        assertEquals(seven, phone.next)
        assertEquals(setOf("ana"), engine.permissions().keys)
    }

    @Test fun `something proposed does not ring until it is accepted`() {
        val proposal = alarm()
        engine.apply(state(1).copy(alarms = listOf(RemoteAlarm(RemoteAlarm.Action.ASK, proposal))))
        assertEquals(Phase.PROPOSED, phone.row("a").phase)
        assertNull(phone.next)
        assertEquals(emptyList<String>(), phone.states("a"))
        // Accepted, without a new version.
        engine.apply(state(2, proposal.copy(accepted = true)))
        assertEquals(seven, phone.next)
        assertEquals(listOf("stored"), phone.states("a"))
    }

    @Test fun `a removal makes it quiet and is confirmed with its version, also if it was over or never here`() {
        engine.apply(state(1, alarm("rings", phone.now()), alarm("over", phone.now())))
        engine.awake()
        engine.put(alarm("rings", phone.now(), rev = 2))
        for (id in listOf("rings", "over", "never")) engine.cancel(id, 3)
        assertEquals(Mode.IDLE, phone.scene.mode)
        for (id in listOf("rings", "over", "never")) {
            val last = engine.events().last { it.alarmId == id }
            assertEquals(EventType.CANCELLED to 3, last.type to last.rev)
        }
        val told = engine.events().size
        engine.cancel("over", 3)
        assertEquals(told, engine.events().size)
    }

    @Test fun `paused or revoked from another place makes quiet what rings, waits or asks (D44)`() {
        val ways = listOf(emptyMap(), mapOf("ana" to Permission(pausedUntil = FOREVER)))
        for ((i, permissions) in ways.withIndex()) for (wait in listOf(0L, MINUTE, 5 * MINUTE + SECOND)) {
            val id = "$i-$wait"
            val seq = engine.seq()
            engine.apply(state(seq + 1, now(id)))
            phone.pass(SECOND)
            if (wait > 0) { engine.stop(); phone.pass(wait) }
            engine.apply(state(seq + 2, permissions = permissions))
            assertEquals(Mode.IDLE, phone.scene.mode)
            phone.pass(HOUR)
            assertEquals(listOf("stored", "ringing", "stopped"), phone.states(id))
        }
    }

    @Test fun `a narrower schedule, the end or a suspension do not make it quiet`() {
        engine.apply(state(1, now()))
        engine.apply(state(2, permissions = mapOf("ana" to Permission(startMin = 0, endMin = 1, expiresAt = 1, suspended = true))))
        assertEquals(Mode.RINGING, phone.scene.mode)
    }

    @Test fun `while a restriction waits to be sent the permissions of the server do not enter`() {
        engine.apply(state(1, alarm()))
        engine.revoke("ana")
        engine.apply(state(2, alarm(rev = 2)))
        assertEquals(emptyMap<String, Permission>(), engine.permissions())
        assertNull(phone.next)
        engine.orders().forEach { engine.removeOrder(it.seq) }
        engine.apply(state(3))
        assertEquals(setOf("ana"), engine.permissions().keys)
    }

    @Test fun `declining also works on what was accepted`() {
        engine.apply(state(1, alarm(), daily()))
        engine.decline("a")
        engine.decline("d")
        assertNull(phone.next)
        assertEquals(listOf("a", "d"), engine.orders().filter { it.type == Order.Type.DECLINE }.map { it.target })
    }

    @Test fun `with the session closed only one's own alarms stay`() {
        engine.save(OwnAlarm("own", "09:00"))
        engine.apply(state(1, now(), alarm(), Alarm("web", seven, reported = true, seq = 1)))
        engine.pause("ana")
        engine.signedOut()
        assertEquals(Mode.IDLE, phone.scene.mode)
        assertEquals(setOf("own", "web"), engine.rows().map { it.alarm.id }.toSet())
        assertEquals(0, engine.events().size + engine.orders().size + engine.permissions().size + engine.seq().toInt())
        phone.until(seven)
        assertEquals(Mode.RINGING, phone.scene.mode)
        assertEquals(emptyList<Event>(), engine.events())
    }

    // --- One that repeats (D50) -------------------------------------------------------------------------------

    @Test fun `it rings each day, tells only that it is saved, and ends by itself`() {
        engine.apply(state(1, daily(until = seven + 3 * DAY)))
        phone.until(seven)
        assertEquals(Mode.RINGING, phone.scene.mode)
        engine.awake()
        phone.pass(10 * DAY)
        assertEquals(listOf(Outcome.AWAKE, Outcome.NO_ANSWER, Outcome.NO_ANSWER), phone.days("d"))
        assertEquals(listOf("stored"), phone.states("d"))
        assertNull(phone.next)
        assertEquals(Phase.CLOSED, phone.row("d").phase)
    }

    @Test fun `each day has its own ten minutes to start`() {
        engine.apply(state(1, daily()))
        phone.until(seven - MINUTE)
        phone.reboot(12 * MINUTE)
        assertEquals(Mode.IDLE, phone.scene.mode)
        assertEquals(listOf(Outcome.NOT_RUNG), phone.days("d"))
        phone.until(seven + DAY - MINUTE)
        phone.reboot(6 * MINUTE)
        assertEquals(Mode.RINGING, phone.scene.mode)
        assertEquals(listOf("stored"), phone.states("d"))
    }

    @Test fun `a pause only loses its days, and revoking deletes it`() {
        engine.apply(state(1, daily()))
        engine.pause("ana", seven + DAY + HOUR)
        phone.until(seven + 2 * DAY)
        assertEquals(Mode.RINGING, phone.scene.mode)
        assertEquals(listOf(Outcome.REFUSED, Outcome.REFUSED), phone.days("d"))
        engine.revoke("ana")
        assertEquals(Mode.IDLE, phone.scene.mode)
        assertNull(phone.next)
        assertEquals(listOf("stored"), phone.states("d"))
    }

    @Test fun `silencing today keeps tomorrow`() {
        engine.apply(state(1, daily()))
        phone.until(seven)
        engine.pause("ana", seven + 5 * HOUR)
        assertEquals(Mode.IDLE, phone.scene.mode)
        assertEquals(seven + DAY, phone.next)
    }

    @Test fun `a skipped day here or on the web`() {
        engine.apply(state(1, daily()))
        engine.skipNext("d")
        assertEquals(seven + DAY, phone.next)
        assertEquals(Order(Order.Type.SKIP, "d", date = "2026-12-30", seq = engine.orders().single().seq), engine.orders().single())
        // While it waits to be sent, the one of the server does not enter.
        engine.apply(state(2, daily()))
        assertEquals(seven + DAY, phone.next)
        engine.removeOrder(engine.orders().single().seq)
        engine.apply(state(3, daily()))
        assertEquals(seven, phone.next)
        engine.apply(state(4, daily(skip = "2026-12-30")))
        assertEquals(seven + DAY, phone.next)
        assertEquals(listOf("stored"), phone.states("d"))
    }

    @Test fun `after a trip it is still at seven, without telling again`() {
        val madrid = ZoneId.of("Europe/Madrid")
        engine.apply(state(1, daily(), alarm("once").copy(local = "2026-12-30T08:00", at = seven + HOUR)))
        phone.travel(madrid)
        assertEquals(at("2026-12-30T07:00", madrid), phone.next)
        assertEquals(listOf("stored"), phone.states("d"))
        assertEquals(listOf("stored", "stored"), phone.states("once"))
        assertEquals(at("2026-12-30T08:00", madrid), engine.events().last { it.alarmId == "once" }.until)
    }

    // --- The clock ---------------------------------------------------------------------------------------------

    @Test fun `with the clock of the phone wrong it rings at the true time`() {
        // Ten minutes slow.
        engine.apply(state(1, alarm()).copy(serverTime = phone.now() + 10 * MINUTE))
        assertEquals(seven - 10 * MINUTE, phone.next)
        phone.until(seven - 10 * MINUTE)
        assertEquals(Mode.RINGING, phone.scene.mode)
        // What is told is the true time, and what is shown is that of the phone.
        assertEquals(seven, engine.events().last().at)
        assertEquals(phone.now(), engine.rows().single().trace.soundedAt)
    }

    @Test fun `changing the clock does not move the alarms of others`() {
        engine.apply(state(1, alarm()))
        phone.setClock(phone.now() + 5 * HOUR)
        assertEquals(seven + 5 * HOUR, phone.next)
        assertEquals(Mode.IDLE, phone.scene.mode)
        assertEquals(0, phone.missed.size)
        phone.until(seven + 5 * HOUR)
        assertEquals(Mode.RINGING, phone.scene.mode)
        // And after a reboot, what is left is how wrong it was.
        engine.put(alarm("b", seven + 6 * HOUR))
        phone.reboot(MINUTE)
        assertTrue(seven + 11 * HOUR in phone.slots)
    }

    // --- Settings and numbers -------------------------------------------------------------------------------------

    @Test fun `friends ring the way that whoever sleeps chose`() {
        engine.setFriendRings(Style(sound = false), Insistence(rounds = 1, checks = 0, snoozeMs = MINUTE))
        engine.apply(state(1, alarm()))
        phone.until(seven)
        assertFalse(phone.scene.style.sound)
        assertFalse(phone.scene.canSnooze)
        phone.pass(HOUR)
        assertEquals(1, phone.states("a").count { it == "ringing" })
    }

    @Test fun `events are numbered in order for each alarm, also after a reboot and a new version`() {
        engine.apply(state(1, alarm(), now()))
        phone.pass(SECOND)
        engine.stop()
        phone.reboot(MINUTE)
        engine.put(alarm(rev = 2, seq = 2))
        phone.pass(DAY)
        for (id in listOf("a", "n")) {
            val numbers = engine.events().filter { it.alarmId == id }.map { it.n }
            assertEquals((1..numbers.size).toList(), numbers)
        }
    }

    @Test fun `what is told is understood by the server as what happened`() {
        engine.apply(state(1, now()))
        fun seen() = SeenState.of(
            SeenState.Facts(true, "active", 1, at("2026-12-29T23:00"), at("2026-12-29T23:10")),
            engine.events().map { SeenState.Said("${it.seq}", it.rev, it.n, it.type.wire, it.until) }.shuffled(), phone.now(),
        )
        phone.pass(SECOND)
        assertEquals("ringing", seen())
        phone.pass(2 * MINUTE)
        assertEquals("paused_between_rounds", seen())
        phone.pass(MINUTE)
        assertEquals("ringing", seen())
        engine.stop()
        assertEquals("stopped", seen())
        phone.pass(6 * MINUTE)
        assertEquals("ringing", seen())
        engine.awake()
        assertEquals("awake", seen())
    }
}
