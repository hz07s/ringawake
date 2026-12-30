package app.ringawake.lab

import app.ringawake.core.Alarm
import app.ringawake.core.HOUR
import app.ringawake.core.MINUTE
import app.ringawake.core.Outcome
import app.ringawake.core.Phase
import app.ringawake.core.Reason
import app.ringawake.core.Row
import app.ringawake.core.SECOND
import app.ringawake.core.Trace
import app.ringawake.core.Wake
import app.ringawake.ring.BootRecord
import app.ringawake.ring.DeviceGuide
import app.ringawake.ring.Exit
import app.ringawake.ring.Texts
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportTest {
    private val start = Instant.parse("2026-12-30T05:00:00Z").toEpochMilli()
    private val group = "${Lab.NIGHT}1"

    private fun rang(n: Int, delay: Long, by: Wake = Wake.ALARM) = Row(
        Alarm("$n", start + n * HOUR, group = group), Phase.CLOSED, null, 1, true, 0, Outcome.NO_ANSWER,
        Trace(start, start + n * HOUR, by, start + n * HOUR + delay, "altavoz", conditions = "bloqueado"),
    )

    private fun lost(n: Int, reason: Reason) =
        Row(Alarm("$n", start + n * HOUR, group = group), Phase.CLOSED, null, outcome = Outcome.NOT_RUNG, trace = Trace(start, reason = reason))

    private fun text(rows: List<Row>, exits: List<Exit> = emptyList()) =
        Report.text(rows, start + 9 * HOUR, ZoneId.of("America/Lima"), listOf("Celular: X"), emptyList(), exits)

    @Test fun `a good night`() {
        val rows = List(20) { rang(it, 700) }
        assertEquals("Sonaron 20 de 20. Retraso: 0.7 s lo normal, 0.7 s el peor.", Report.summary(rows))
        assertTrue("RESULTADO: APROBADA" in text(rows))
    }

    @Test fun `each failure has its reason and the stop that explains it`() {
        val rows = listOf(rang(0, 800), rang(1, 42 * SECOND, Wake.KEEPER), lost(2, Reason.NOT_DELIVERED))
        val text = text(rows, listOf(Exit(start + 90 * MINUTE, "detenida por el usuario o el sistema (remove task)", true)))
        assertTrue(text, "Sonaron 2 de 3. Fallaron 1. Retraso: 0.8 s lo normal, 42.0 s el peor. 1 pasaron de 10 s." in text)
        assertTrue(text, "RESULTADO: NO APROBADA" in text)
        assertTrue(text, "la rescató la revisión de cada hora" in text)
        assertTrue(text, "La app fue detenida el 30/12 01:30:00." in text)
    }

    @Test fun `without finishing there is no result, and only the last night counts`() {
        val pending = Row(Alarm("p", start + 10 * HOUR, group = group), trace = Trace(start))
        assertNull(Report.passed(listOf(rang(0, 1), pending)))
        val old = rang(3, 1).let { it.copy(alarm = it.alarm.copy(group = "${Lab.NIGHT}0")) }
        assertEquals(1, Report.lastNight(listOf(old, rang(0, 1))).size)
        assertFalse(Report.passed(listOf(rang(0, 1), lost(1, Reason.DEVICE_OFF)))!!)
    }

    @Test fun `whether it started alone after a reboot`() {
        assertEquals(true, BootRecord.judge(boots = 5, first = 4, told = 5, uptime = MINUTE))
        assertNull(BootRecord.judge(boots = 5, first = 5, told = null, uptime = HOUR))
        assertNull(BootRecord.judge(boots = 5, first = 4, told = 4, uptime = MINUTE))
        assertEquals(false, BootRecord.judge(boots = 5, first = 4, told = 4, uptime = HOUR))
    }

    @Test fun `titles and brands`() {
        assertEquals("Alarma de un amigo", Texts.title(listOf(null)))
        assertEquals("Alarma de Ana y 1 más", Texts.title(listOf("Ana", "Luis")))
        assertEquals("2 alarmas de Ana", Texts.title(listOf("Ana", "Ana")))
        assertTrue(DeviceGuide.of("Xiaomi", "X").strict && DeviceGuide.of("Redmi", "X").steps.size >= 8)
        for (brand in listOf("TECNO MOBILE LIMITED", "INFINIX MOBILITY LIMITED")) assertEquals("Tecno e Infinix", DeviceGuide.of(brand, "X").brand)
        assertEquals("Pixel", DeviceGuide.of("Google", "X").brand)
    }
}
