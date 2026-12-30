package app.ringawake.sync

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the independent review found. */
class ReviewTest {
    @Test fun `without space in the phone it is an answer, not a crash`() = World().use { world ->
        val ana = world.person("Ana")
        // The next version of the file cannot be written.
        assertTrue(File(ana.vaultFile.path + ".new").mkdir())
        runBlocking {
            assertEquals(Answer.Refused("no_space"), ana.account.rename("Ana María"))
            assertEquals(Answer.Refused("no_space"), ana.account.synchronize())
            assertTrue(File(ana.vaultFile.path + ".new").delete())
            ana.account.synchronize().done()
        }
        assertEquals("Ana María", ana.state.me!!.name)
    }

    @Test fun `what already left is not told as failed for lack of space`() = World().use { world ->
        val (ana, beto) = world.person("Ana") to world.person("Beto")
        world.link(ana, beto)
        assertTrue(File(ana.vaultFile.path + ".new").mkdir())
        val sent = runBlocking { ana.account.send(Draft.now(listOf(beto.person), null)).done() }
        assertTrue(sent.single().alarm != null)
    }

    // --- Second round -------------------------------------------------------------------------------------

    private fun links(more: String = "") = """[{"person":"b","name":"Beto","state":"active","since":1,
        "they_allow":{"mode":"later","wake_now":true,"start_min":0,"end_min":1440,"now_per_day":3,"alarms_per_day":3,"allow_text":true},
        "i_allow":{"settings":{"mode":"ask_twice","wake_now":true,"start_min":0,"end_min":1440,"now_per_day":3,"alarms_per_day":3,"allow_text":true,"speak_text":false,"lasts":"1h"},
        "granted_at":1,"expires_at":9999999999999}}$more]"""

    @Test fun `what is not known never allows more`() {
        val read = JSON.decodeFromString(kotlinx.serialization.builtins.ListSerializer(Link.serializer()), links(""",{"person":"c","name":"Caro","state":"frozen","since":1}"""))
        assertEquals(Mode.ASK, read[0].iAllow!!.settings.mode)
        assertEquals(Lasts.ONE_DAY, read[0].iAllow!!.settings.lasts)
        assertEquals(Mode.ASK, read[0].theyAllow!!.mode)
        assertEquals(LinkState.UNKNOWN, read[1].state)
        // What is known stays as it is, also once it was saved here, where the usual values are left out.
        for (mode in Mode.entries) for (lasts in Lasts.entries) {
            val grant = Grant(Settings(mode = mode, lasts = lasts), 1, 2)
            assertEquals(grant, JSON.decodeFromString(Grant.serializer(), JSON.encodeToString(Grant.serializer(), grant)))
        }
    }

    @Test fun `an alarm of a kind that is not known does not ring as if it were allowed`() = World().use { world ->
        val (ana, beto) = world.person("Ana") to world.person("Beto")
        world.link(ana, beto)
        val at = beto.phone.now() + 60_000
        val message = mapOf(
            "type" to "alarm", "alarm" to "x", "sender" to ana.person, "rev" to "1", "kind" to "louder", "at" to "$at", "expires_at" to "${at + 600_000}",
            "seq" to "${beto.engine.seq() + 1}", "server_time" to "${beto.phone.now()}",
        )
        runBlocking { beto.account.receive(message) }
        assertTrue(beto.engine.rows().none { it.alarm.id == "x" })
    }

    @Test fun `with the file of the account broken nothing of friends goes on, and it is said once`() = World().use { world ->
        val (ana, beto) = world.person("Ana") to world.person("Beto")
        world.link(ana, beto)
        runBlocking { ana.account.send(Draft.at(listOf(beto.person), "2026-12-30", "07:00")).done() }
        world.settle()
        beto.engine.save(app.ringawake.core.OwnAlarm("own", "08:00"))
        assertTrue(beto.engine.permissions().isNotEmpty())
        beto.vaultFile.writeText("""{"session":{"per""")

        val news = mutableListOf<News>()
        fun start() = beto.again(news::add).also { it.refresh() }
        assertEquals(Stage.UNREADABLE, start().state.value.stage)
        assertTrue(beto.engine.permissions().isEmpty())
        assertEquals(listOf("own"), beto.engine.rows().map { it.alarm.id })
        assertEquals(listOf<News>(News.AccountUnreadable), news)
        val later = start()
        assertEquals(Stage.UNREADABLE, later.state.value.stage)
        assertEquals(1, news.size)
        runBlocking { later.understood().done() }
        assertEquals(Stage.NONE, start().state.value.stage)
    }

    @Test fun `without the file of the account it is the same`() = World().use { world ->
        val (ana, beto) = world.person("Ana") to world.person("Beto")
        world.link(ana, beto)
        assertTrue(beto.vaultFile.delete())
        val news = mutableListOf<News>()
        assertEquals(Stage.UNREADABLE, beto.again(news::add).also { it.refresh() }.state.value.stage)
        assertTrue(beto.engine.permissions().isEmpty())
        assertEquals(1, news.size)
    }

    @Test fun `a message that arrives first does not ring either`() = World().use { world ->
        val (ana, beto) = world.person("Ana") to world.person("Beto")
        world.link(ana, beto)
        beto.asleep = true
        runBlocking { ana.account.send(Draft.now(listOf(beto.person), null)).done() }
        beto.vaultFile.writeText("broken")
        val account = beto.again {}
        runBlocking { for (message in beto.messages()) account.receive(message) }
        beto.phone.pass(0)
        assertEquals(app.ringawake.core.Mode.IDLE, beto.phone.scene.mode)
    }

    @Test fun `if the key cannot be used now nothing changes and it can be tried again`() = World().use { world ->
        val (ana, beto) = world.person("Ana") to world.person("Beto")
        world.link(ana, beto)
        beto.approver.next = Signature.Unavailable
        runBlocking {
            assertEquals(Answer.Refused("key_unavailable"), beto.account.allow(ana.person, World.ALWAYS.copy(nowPerDay = 9)))
            beto.approver.unavailable = true
            assertEquals(Answer.Refused("key_unavailable"), beto.account.allow(ana.person, World.ALWAYS.copy(nowPerDay = 9)))
            beto.approver.unavailable = false
            beto.account.allow(ana.person, World.ALWAYS.copy(nowPerDay = 9)).done()
        }
    }
}
