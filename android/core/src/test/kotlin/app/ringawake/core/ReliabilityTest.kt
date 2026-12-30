package app.ringawake.core

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReliabilityTest {
    @Test fun `the night trial fits, is spread and does not bother`() {
        val from = at("2026-12-29T23:30")
        val to = at("2026-12-30T06:30")
        repeat(50) { seed ->
            val plan = NightTrial.plan("g", from, to, Style(volume = 5), random = Random(seed))
            assertEquals(20, plan.size)
            assertTrue(plan.first().at >= from && plan.last().at + NightTrial.RING_MS <= to)
            val gaps = plan.zipWithNext { a, b -> b.at - a.at }
            assertTrue(gaps.all { it >= 2 * MINUTE })
            // Enough to fall into deep idle, which needs more than an hour without alarms.
            assertEquals(2, gaps.count { it >= 140 * MINUTE })
            assertTrue(plan.all { !it.style.screen && it.insistence.checks == 0 && it.insistence.rounds == 1 })
        }
    }

    @Test fun `it counts on time, late, missed and pending`() {
        val phone = Phone()
        val from = phone.now() + MINUTE
        val plan = NightTrial.plan("g", from, from + 7 * HOUR, Style(), random = Random(1))
        plan.forEach { phone.engine.put(it) }
        phone.until(plan[4].at + MINUTE)
        // The sixth is delivered 40 seconds late and the seventh is not.
        phone.jump(plan[5].at + 40 * SECOND - phone.now())
        phone.until(plan[5].at + MINUTE)
        phone.jump(plan[6].at + HOUR - phone.now())
        phone.engine.tick(Wake.KEEPER)
        val result = Reliability.of(phone.engine.rows())
        assertEquals(20, result.total)
        assertEquals(5, result.onTime)
        assertTrue(result.late >= 1)
        assertTrue(result.missed >= 1)
        assertEquals(20, result.sounded + result.missed + result.pending)
        phone.engine.cancelGroup("g")
        assertEquals(result.sounded + result.missed, Reliability.of(phone.engine.rows()).total)
    }

    @Test fun `what stops the sound goes before what seems to play`() {
        val playing = Signals(advancing = true)
        assertEquals(Verdict.Audible, Audibility.judge(playing))
        assertEquals(Verdict.Unknown, Audibility.judge(Signals()))
        assertEquals(Verdict.Inaudible(Reason.TOTAL_SILENCE), Audibility.judge(playing.copy(totalSilence = true, muted = true)))
        assertEquals(Verdict.Inaudible(Reason.ALARMS_SILENCED), Audibility.judge(playing.copy(muted = true, volume = 0)))
        assertEquals(Verdict.Inaudible(Reason.AUDIO_BLOCKED), Audibility.judge(playing.copy(focusRefused = true)))
    }
}
