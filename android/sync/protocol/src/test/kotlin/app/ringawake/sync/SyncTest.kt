package app.ringawake.sync

import app.ringawake.core.DAY
import app.ringawake.core.EventType
import app.ringawake.core.HOUR
import app.ringawake.core.Limits
import app.ringawake.core.MINUTE
import app.ringawake.core.Mode as Playing
import app.ringawake.core.Outcome
import app.ringawake.core.OwnAlarm
import app.ringawake.core.Phase
import app.ringawake.core.SECOND
import app.ringawake.core.at
import java.time.ZoneId
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Against the real server. Ana wakes Beto up. It starts on Tuesday 29 at 18:00. */
class SyncTest {
    private val world = World()
    private val ana = world.person("Ana")
    private val beto = world.person("Beto")

    @After fun close() = world.close()

    private fun wake(text: String? = null) = runBlocking { ana.account.send(Draft.now(listOf(beto.person), text)).done().single().alarm!!.alarm }
    private fun at(date: String, time: String, text: String? = null, days: Set<Int>? = null) =
        runBlocking { ana.account.send(Draft.at(listOf(beto.person), date, time, text, days)).done().single().alarm!!.alarm }

    /** What Ana sees now, asking. */
    private fun seen(id: String): AlarmState? = runBlocking { ana.account.synchronize(); ana.outgoing(id)?.state }

    // --- Link and wake up --------------------------------------------------------------------------------

    @Test fun `linked with the number, Ana wakes Beto up and sees it`() {
        world.link(ana, beto)
        assertNotNull(ana.friend(beto).theyAllow)
        assertNull(ana.friend(beto).iAllow)
        assertNull(beto.friend(ana).theyAllow)
        assertTrue(beto.state.ringsHere)

        val id = wake("The exam is today")
        world.settle()
        assertEquals(Playing.RINGING, beto.phone.scene.mode)
        assertEquals(AlarmState.RINGING, seen(id))
        assertEquals("The exam is today", beto.account.textOf(id))
        assertEquals("Ana", beto.account.nameOf(ana.person))
        beto.engine.stop()
        world.settle()
        assertEquals(AlarmState.STOPPED, seen(id))
        world.pass(MINUTE)
        beto.engine.awake()
        world.settle()
        assertEquals(AlarmState.AWAKE, seen(id))
        assertEquals(AlarmState.AWAKE, ana.news.filterIsInstance<News.Status>().last().state)
        assertEquals("Beto", ana.news.filterIsInstance<News.Status>().last().name)
        assertEquals(0, beto.engine.events().size)
    }

    @Test fun `half linked nothing is allowed, and a wrong number cancels it`() = runBlocking {
        val invite = ana.account.invite().done()
        val seen = beto.account.openInvite(Links.read(Links.invitation("https://x", invite.qr.secret))!!.secret).done()
        assertEquals("Ana", seen.name)
        val match = beto.account.acceptInvite(invite.code.secret, World.ALWAYS).done().match!!
        world.settle()
        // The server does not tell a closed app about it: it is found out when asking.
        ana.account.synchronize()
        val waiting = ana.state.linking.single()
        assertEquals(LinkState.CONFIRM_HERE, waiting.state)
        assertTrue(match in waiting.matchOptions!!)
        assertEquals("Beto", (ana.news.single() as News.Confirm).name)
        assertEquals(0, ana.state.friends.size + beto.engine.permissions().size)
        val wrong = ana.account.confirm(beto.person, waiting.matchOptions.first { it != match }, null)
        assertEquals("wrong_match", (wrong as Answer.Refused).code)
        ana.account.synchronize()
        assertEquals(0, ana.state.linking.size)
    }

    // --- In doubt (D60) ---------------------------------------------------------------------------------------

    @Test fun `the alarm arrives before the permission, and asking once is enough`() {
        world.link(ana, beto, World.ALWAYS.copy(startMin = 0, endMin = 60))
        beto.asleep = true
        runBlocking { beto.account.allow(ana.person, World.ALWAYS).done() }
        // As if this phone had not learned of it: its copy still refuses.
        beto.engine.allow(ana.person, app.ringawake.core.Permission(startMin = 0, endMin = 60))
        val id = wake()
        beto.asleep = false
        world.settle()
        assertEquals(Playing.RINGING, beto.phone.scene.mode)
        assertEquals(AlarmState.RINGING, seen(id))
        assertTrue(beto.phone.store.events().none { it.type == EventType.REFUSED })
    }

    @Test fun `without a network it does not ring, and it is told when it comes back`() {
        world.link(ana, beto)
        beto.engine.allow(ana.person, null)
        val id = wake()
        beto.asleep = true
        world.settle()
        val message = beto.messages().single { it["type"] == "alarm" }
        beto.net = World.Net.OFF
        runBlocking { beto.account.receive(message) }
        beto.phone.pass(0)
        assertEquals(Playing.IDLE, beto.phone.scene.mode)
        assertEquals(Outcome.REFUSED, beto.phone.row(id).outcome)
        beto.net = World.Net.ON
        runBlocking { beto.account.synchronize() }
        assertEquals(AlarmState.UNAVAILABLE, seen(id))
    }

    @Test fun `if the answer takes too long it does not ring either`() {
        world.link(ana, beto)
        beto.engine.allow(ana.person, null)
        val id = wake()
        beto.asleep = true
        world.settle()
        val message = beto.messages().single { it["type"] == "alarm" }
        // Every answer gets lost: it is not known, so no.
        beto.net = World.Net.LOSES_ANSWERS
        runBlocking { beto.account.receive(message) }
        assertEquals(Outcome.REFUSED, beto.phone.row(id).outcome)
    }

    // --- Texts --------------------------------------------------------------------------------------------------

    @Test fun `the text is given once, and it is kept when only the time changes (D56)`() {
        world.link(ana, beto)
        val id = at("2026-12-30", "07:00", "Bring the slides")
        world.settle()
        assertEquals("Bring the slides", beto.state.incoming.single().text)
        runBlocking { ana.account.edit(ana.outgoing(id)!!, "2026-12-30", "07:30").done() }
        world.settle()
        assertEquals(at("2026-12-30T07:30"), beto.phone.next)
        assertEquals("Bring the slides", beto.account.textOf(id))
        runBlocking { ana.account.edit(ana.outgoing(id)!!, "2026-12-30", "07:30", text = "").done() }
        world.settle()
        assertNull(beto.account.textOf(id))
    }

    @Test fun `it is read aloud only if it was allowed for that person (D10)`() {
        world.link(ana, beto)
        val id = at("2026-12-30", "07:00", "Bring the slides")
        world.settle()
        assertNull(beto.account.aloud(id))
        runBlocking { beto.account.allow(ana.person, World.ALWAYS.copy(speakText = true)).done() }
        world.settle()
        assertEquals("Ana" to "Bring the slides", beto.account.aloud(id))
    }

    @Test fun `what one wrote stays on this phone while the alarm is on the list`() {
        world.link(ana, beto)
        val id = at("2026-12-30", "07:00", "Bring the slides")
        world.settle()
        ana.account.refresh()
        assertEquals("Bring the slides", ana.outgoing(id)!!.text)
        runBlocking { ana.account.edit(ana.outgoing(id)!!, "2026-12-30", "07:30").done() }
        assertEquals("Bring the slides", ana.outgoing(id)!!.text)
        runBlocking { ana.account.edit(ana.outgoing(id)!!, "2026-12-30", "07:30", text = "").done() }
        assertNull(ana.outgoing(id)!!.text)
    }

    // --- Less, without a network ----------------------------------------------------------------------------------

    @Test fun `cutting down without a network rules here, and the server gets it later without undoing what changed there`() {
        world.link(ana, beto)
        val all = beto.friend(ana).iAllow!!
        val less = all.copy(startMin = 360, endMin = 480, wakeNow = false)
        assertNull(all.limitsFrom(less))
        assertNull(all.copy(nowPerDay = 1).limitsFrom(all))
        beto.net = World.Net.OFF
        beto.engine.limit(ana.person, less.limitsFrom(all)!!)
        beto.account.refresh()
        assertEquals(less, beto.friend(ana).iAllow)
        assertTrue(beto.state.restrictionsWaiting)
        beto.net = World.Net.ON
        world.settle()
        runBlocking { beto.account.synchronize().done() }
        assertFalse(beto.state.restrictionsWaiting)
        assertEquals(less, beto.friend(ana).iAllow)
        runBlocking { ana.account.synchronize().done() }
        assertEquals(listOf(360, 480, false), ana.friend(beto).theyAllow!!.run { listOf(startMin, endMin, wakeNow) })
    }

    @Test fun `allowing again sends first the restriction that was waiting`() {
        world.link(ana, beto)
        beto.net = World.Net.OFF
        beto.engine.pause(ana.person)
        beto.engine.limit(ana.person, Limits(ask = true, wakeNow = false, startMin = 0, endMin = 1440))
        assertTrue(runBlocking { beto.account.resume(ana.person) } is Answer.Offline)
        assertEquals(Connection.OFFLINE, beto.account.connection.value)
        beto.net = World.Net.ON
        runBlocking {
            beto.account.resume(ana.person).done()
            beto.account.allow(ana.person, World.ALWAYS).done()
        }
        world.settle()
        assertEquals(Connection.ONLINE, beto.account.connection.value)
        assertEquals(0L to World.ALWAYS, beto.friend(ana).run { pausedUntil to iAllow })
    }

    // --- Proposed ------------------------------------------------------------------------------------------------

    @Test fun `outside the schedule it is proposed, and accepting asks for the finger`() {
        world.link(ana, beto, Settings(startMin = 8 * 60, endMin = 22 * 60))
        val id = at("2026-12-30", "05:00", "Flight")
        world.settle()
        assertEquals(AlarmState.AWAITING_APPROVAL, seen(id))
        assertTrue(beto.state.incoming.single().asks)
        assertEquals("Ana", beto.news.filterIsInstance<News.Proposal>().single().name)
        assertNull(beto.phone.next)
        val asked = beto.approver.asked
        beto.approver.next = Signature.Cancelled
        runBlocking {
            assertEquals(Answer.NotApproved, beto.account.accept(id))
            beto.account.accept(id).done()
        }
        assertEquals(asked + 2, beto.approver.asked)
        world.settle()
        assertEquals(AlarmState.STORED, seen(id))
        assertEquals("Flight", beto.account.textOf(id))
        world.until("2026-12-30T05:00")
        assertEquals(Playing.RINGING, beto.phone.scene.mode)
    }

    @Test fun `declined without a network`() {
        world.link(ana, beto, Settings(startMin = 8 * 60, endMin = 22 * 60))
        val id = at("2026-12-30", "05:00")
        world.settle()
        beto.net = World.Net.OFF
        beto.engine.decline(id)
        assertEquals(0, beto.state.incoming.size)
        assertTrue(beto.state.restrictionsWaiting)
        beto.net = World.Net.ON
        runBlocking { beto.account.tell() }
        world.settle()
        assertEquals(AlarmState.UNAVAILABLE, seen(id))
        assertTrue(!beto.state.restrictionsWaiting)
    }

    // --- Restrictions ------------------------------------------------------------------------------------------------

    @Test fun `pausing without a network makes it quiet at once, and Ana sees the same as when it is turned off`() {
        world.link(ana, beto)
        val id = wake()
        world.settle()
        beto.net = World.Net.OFF
        beto.engine.pause(ana.person, beto.phone.now() + 10 * HOUR)
        assertEquals(Playing.IDLE, beto.phone.scene.mode)
        world.pass(MINUTE)
        beto.net = World.Net.ON
        runBlocking { beto.account.tell() }
        world.settle()
        assertEquals(AlarmState.STOPPED, seen(id))
        assertEquals(0, beto.engine.orders().size)
        assertTrue(beto.friend(ana).pausedUntil > beto.phone.now())
        // Longer than the wait between two of the same person, which can be seen.
        world.pass(10 * MINUTE)
        // Nothing of the friend changes for Ana.
        assertNotNull(ana.friend(beto).theyAllow)
        val again = runBlocking { ana.account.send(Draft.now(listOf(beto.person))).done().single() }
        assertEquals(AlarmState.UNAVAILABLE to null, again.state to again.reason)
        runBlocking { beto.account.resume(ana.person).done() }
        assertEquals(0L, beto.friend(ana).pausedUntil)
    }

    @Test fun `each restriction gets to the server`() {
        for (name in listOf("revoke", "pauseAll", "cutAll", "block", "unlink")) World().use { world ->
            val ana = world.person("Ana")
            val beto = world.person("Beto")
            world.link(ana, beto)
            when (name) {
                "revoke" -> beto.engine.revoke(ana.person)
                "block" -> beto.engine.block(ana.person)
                "unlink" -> beto.engine.unlink(ana.person)
                "pauseAll" -> beto.engine.pauseAll()
                else -> beto.engine.cutAll()
            }
            world.settle()
            assertEquals(name, 0, beto.engine.orders().size)
            val state = beto.state
            when (name) {
                "revoke" -> assertNull(beto.friend(ana).iAllow)
                "block" -> assertEquals(ana.person, state.blocked.single().person)
                "unlink" -> assertEquals(0, state.friends.size)
                else -> assertTrue(state.allPausedUntil > world.time)
            }
        }
    }

    @Test fun `revoked from the web while it rings, it goes quiet (D44)`() {
        world.link(ana, beto)
        val browser = world.browserOf(beto)
        val id = wake()
        world.settle()
        browser.call("revokeGrant", "person" to ana.person)
        world.settle()
        assertEquals(Playing.IDLE, beto.phone.scene.mode)
        assertEquals(AlarmState.STOPPED, seen(id))
        world.pass(HOUR)
        assertEquals(Playing.IDLE, beto.phone.scene.mode)
    }

    @Test fun `cancelled by Ana while it rings`() {
        world.link(ana, beto)
        val id = wake()
        world.settle()
        assertTrue(runBlocking { ana.account.cancel(id).done() }.state != AlarmState.CANCELLED)
        world.settle()
        assertEquals(Playing.IDLE, beto.phone.scene.mode)
        assertEquals(AlarmState.CANCELLED, seen(id))
    }

    // --- Sessions -----------------------------------------------------------------------------------------------------

    @Test fun `closed from the web, what belongs to others goes and one's own stays`() {
        world.link(ana, beto)
        beto.engine.save(OwnAlarm("own", "09:00"))
        at("2026-12-30", "07:00")
        val browser = world.browserOf(beto)
        wake()
        world.settle()
        browser.call("closeDevice", "device" to beto.state.me!!.device)
        runBlocking { beto.account.synchronize() }
        assertEquals(Playing.IDLE, beto.phone.scene.mode)
        assertEquals(Stage.CLOSED_ELSEWHERE, beto.state.stage)
        assertEquals(listOf("own"), beto.engine.rows().map { it.alarm.id })
        runBlocking { beto.account.understood() }
        assertEquals(Stage.NONE, beto.state.stage)
        world.until("2026-12-30T09:00")
        assertEquals(Playing.RINGING, beto.phone.scene.mode)
    }

    @Test fun `on a new phone, and Beto says that it is her`() {
        world.link(ana, beto)
        val fresh = world.phone("Ana2")
        runBlocking {
            val login = fresh.account.startLogin().done()
            assertEquals(Links.Kind.LOGIN, Links.read(login.code)!!.kind)
            assertEquals("Test phone", ana.account.inspectLogin(login.code).done().label)
            ana.account.approveLogin(login.code).done()
            fresh.account.waitLogin(login).done()
        }
        world.settle()
        assertTrue(fresh.state.ringsHere)
        assertTrue(beto.friend(fresh).suspended)
        assertTrue(beto.news.any { it is News.Warning && it.notice.kind == NoticeKind.PERSON_CHANGED_PHONE })
        fun wake() = runBlocking { fresh.account.send(Draft.now(listOf(beto.person))).done().single() }
        assertEquals(AlarmState.UNAVAILABLE, wake().state)
        runBlocking { beto.account.trust(fresh.person).done() }
        world.settle()
        assertNotNull(wake().alarm)
        world.settle()
        assertEquals(Playing.RINGING, beto.phone.scene.mode)
    }

    @Test fun `the account is deleted, with the finger`() {
        world.link(ana, beto)
        runBlocking {
            beto.approver.next = Signature.Cancelled
            assertEquals(Answer.NotApproved, beto.account.delete())
            beto.account.delete().done()
            assertEquals(Stage.NONE, beto.state.stage)
            assertEquals(Answer.SignedOut, beto.account.synchronize())
        }
        world.settle()
        runBlocking { ana.account.synchronize() }
        assertEquals(0, ana.state.friends.size)
    }

    @Test fun `signing out needs a network, because friends would believe that this phone rings`() = runBlocking {
        beto.net = World.Net.OFF
        assertTrue(beto.account.signOut() is Answer.Offline)
        assertEquals(Stage.OPEN, beto.state.stage)
        beto.net = World.Net.ON
        beto.account.signOut().done()
        assertEquals(Stage.NONE, beto.state.stage)
    }

    // --- The key ---------------------------------------------------------------------------------------------------------

    @Test fun `a new key takes a day, and it is said`() {
        world.link(ana, beto, Settings())
        beto.approver.lose()
        runBlocking {
            val answer = beto.account.allow(ana.person, World.ALWAYS)
            assertEquals(Answer.KeyNotReady(world.time + DAY), answer)
            assertEquals(world.time + DAY, beto.state.approvalsFrom)
            // Allowing less never asks for it.
            beto.account.allow(ana.person, Settings(startMin = 6 * 60)).done()
        }
        world.pass(DAY + MINUTE)
        assertNull(beto.state.approvalsFrom)
        runBlocking { beto.account.allow(ana.person, World.ALWAYS).done() }
    }

    @Test fun `without a screen lock nothing can be allowed until there is one`() {
        val carla = world.phone("Carla").also { it.approver.lock = false }
        runBlocking {
            carla.account.create("Carla").done()
            val invite = ana.account.invite().done()
            assertEquals(Answer.NeedsScreenLock, carla.account.acceptInvite(invite.link.secret, World.ALWAYS))
            carla.approver.lock = true
            // The first key of a phone works at once.
            carla.account.acceptInvite(invite.link.secret, World.ALWAYS).done()
        }
    }

    @Test fun `allowing more asks for the finger, and less does not`() {
        world.link(ana, beto)
        val before = beto.approver.asked
        runBlocking {
            beto.account.allow(ana.person, Settings()).done()
            beto.account.setRepeatChanges(RepeatChanges.LATER).done()
            assertEquals(before, beto.approver.asked)
            beto.account.setRepeatChanges(RepeatChanges.AT_ONCE).done()
            beto.account.allow(ana.person, World.ALWAYS).done()
            assertEquals(before + 2, beto.approver.asked)
        }
        assertEquals(RepeatChanges.AT_ONCE, beto.state.me!!.repeatChanges)
    }

    // --- Sending -----------------------------------------------------------------------------------------------------------

    @Test fun `the same draft again does not make another alarm`() = runBlocking {
        world.link(ana, beto)
        val draft = Draft.now(listOf(beto.person))
        ana.net = World.Net.LOSES_ANSWERS
        assertEquals(Answer.Offline(maybeSent = true), ana.account.send(draft))
        ana.net = World.Net.ON
        val first = ana.account.send(draft).done().single().alarm!!.alarm
        ana.account.synchronize()
        assertEquals(listOf(first), ana.state.outgoing.map { it.alarm })
        ana.net = World.Net.OFF
        assertEquals(Answer.Offline(maybeSent = false), ana.account.send(Draft.now(listOf(beto.person))))
        ana.net = World.Net.ON
        ana.account.synchronize()
        // It was not kept to be sent later.
        assertEquals(1, ana.state.outgoing.size)
    }

    @Test fun `for oneself from the web it needs no permission`() {
        val browser = world.browserOf(beto)
        val made = browser.call(
            "createAlarm",
            body = JSON.parseToJsonElement("""{"kind":"at","request_id":"0123456789abcdef","to":["${beto.person}"],"date":"2026-12-30","local_time":"07:00"}""").let { it as kotlinx.serialization.json.JsonObject },
        )
        assertNull(made.toString(), made["error"])
        world.settle()
        world.until("2026-12-30T07:00")
        assertEquals(Playing.RINGING, beto.phone.scene.mode)
        assertNull(beto.phone.scene.rows.single().alarm.sender)
    }

    // --- Repeated (D50) -------------------------------------------------------------------------------------------------------

    @Test fun `it repeats on this phone, and Ana only knows that it is set`() {
        world.link(ana, beto)
        val id = at("2026-12-30", "07:00", days = setOf(3, 4, 5))
        world.settle()
        assertTrue(beto.state.incoming.single().asks)
        runBlocking { beto.account.accept(id).done() }
        world.settle()
        assertEquals(AlarmState.STORED, seen(id))
        beto.engine.skipNext(id)
        world.settle()
        assertEquals(0, beto.engine.orders().size)
        assertEquals("2026-12-30", beto.state.incoming.single().skip)
        runBlocking { beto.account.unskip(id).done() }
        assertEquals(at("2026-12-30T07:00"), beto.phone.next)
        world.until("2026-12-31T12:00")
        assertEquals(listOf(Outcome.NO_ANSWER, Outcome.NO_ANSWER), beto.phone.days(id))
        assertEquals(AlarmState.STORED, seen(id))
        beto.engine.revoke(ana.person)
        world.settle()
        assertNull(beto.phone.next)
    }

    // --- Clock and zone ---------------------------------------------------------------------------------------------------------

    @Test fun `with the clock wrong and in another zone it rings at the right time`() {
        val madrid = ZoneId.of("Europe/Madrid")
        val carla = world.person("Carla", madrid, skew = 7 * MINUTE)
        world.link(ana, carla)
        val id = runBlocking { ana.account.send(Draft.at(listOf(carla.person), "2026-12-30", "07:00")).done().single().alarm!!.alarm }
        world.settle()
        world.pass(at("2026-12-30T07:00", madrid) - world.time - SECOND)
        assertEquals(Playing.IDLE, carla.phone.scene.mode)
        world.pass(SECOND)
        assertEquals(Playing.RINGING, carla.phone.scene.mode)
        assertEquals(AlarmState.RINGING, seen(id))
    }

    // --- At the moment ------------------------------------------------------------------------------------------------------------

    @Test fun `with the app on screen Ana sees it without asking`() = runBlocking {
        world.link(ana, beto)
        val watching = CoroutineScope(Dispatchers.IO).launch { ana.account.watch() }
        delay(500)
        val id = wake()
        beto.phone.pass(0)
        world.settle()
        withTimeout(5_000) { while (ana.account.state.value.outgoing.firstOrNull { it.alarm == id }?.state != AlarmState.RINGING) delay(50) }
        watching.cancelAndJoin()
    }

    // --- Bad networks -----------------------------------------------------------------------------------------------------------------

    /** Messages lost, repeated and out of order, networks that go away and phones that restart. At the end both sides agree. */
    @Test fun `whatever the network does, Ana ends up seeing what happened`() {
        for (seed in 1..SEEDS) World(seed = seed).use { world ->
            val random = Random(seed)
            val ana = world.person("Ana")
            val beto = world.person("Beto")
            world.link(ana, beto, World.ALWAYS.copy(nowPerDay = 10, alarmsPerDay = 10))
            world.trouble(lose = 0.3, repeat = 0.3, delayMs = 0L..90_000L)
            val ids = mutableListOf<String>()
            repeat(40) {
                when (random.nextInt(12)) {
                    0, 1 -> runBlocking { (ana.account.send(Draft.now(listOf(beto.person), "x".takeIf { random.nextBoolean() })) as? Answer.Done)?.value?.single()?.alarm?.let { ids += it.alarm } }
                    2 -> {
                        val local = java.time.Instant.ofEpochMilli(world.time + (20 + random.nextInt(60)) * MINUTE).atZone(app.ringawake.core.LIMA).toLocalDateTime().toString().take(16)
                        runBlocking { (ana.account.send(Draft.at(listOf(beto.person), local.take(10), local.drop(11))) as? Answer.Done)?.value?.single()?.alarm?.let { ids += it.alarm } }
                    }
                    3 -> ids.randomOrNull(random)?.let { id -> runBlocking { ana.account.cancel(id) } }
                    4 -> beto.engine.stop()
                    5 -> beto.engine.awake()
                    6 -> beto.net = World.Net.entries.random(random)
                    7 -> ana.net = World.Net.entries.random(random)
                    8 -> beto.phone.restart(app.ringawake.core.Wake.WATCHDOG)
                    9 -> if (random.nextInt(4) == 0) beto.engine.pause(ana.person, beto.phone.now() + 5 * MINUTE)
                    else -> Unit
                }
                world.pass(random.nextLong(6 * MINUTE))
            }
            beto.net = World.Net.ON
            ana.net = World.Net.ON
            world.trouble()
            runBlocking { beto.account.synchronize().done() }
            // Longer than any alarm can last, and shorter than the time after which they disappear.
            world.pass(100 * MINUTE)
            runBlocking { beto.account.synchronize().done(); ana.account.synchronize().done() }
            assertEquals("seed $seed", 0, beto.engine.events().size + beto.engine.orders().size)
            for (seen in ana.state.outgoing) {
                val row = beto.engine.rows().firstOrNull { it.alarm.id == seen.alarm }
                val told = "seed $seed ${seen.alarm} ${seen.state} ${row?.phase} ${row?.outcome}"
                when (seen.state) {
                    AlarmState.AWAKE -> assertEquals(told, Outcome.AWAKE, row?.outcome)
                    AlarmState.STOPPED -> assertEquals(told, Outcome.STOPPED, row?.outcome)
                    AlarmState.NO_ANSWER -> assertEquals(told, Outcome.NO_ANSWER, row?.outcome)
                    AlarmState.NOT_RUNG -> assertEquals(told, Outcome.NOT_RUNG, row?.outcome)
                    AlarmState.CANCELLED -> assertEquals(told, Outcome.CANCELLED, row?.outcome)
                    AlarmState.STORED -> assertEquals(told, Phase.PENDING, row?.phase)
                    AlarmState.UNAVAILABLE, AlarmState.NOT_DELIVERED -> assertNull(told, row?.trace?.soundedAt)
                    else -> throw AssertionError(told)
                }
            }
        }
    }

    private companion object {
        const val SEEDS = 12
    }
}
