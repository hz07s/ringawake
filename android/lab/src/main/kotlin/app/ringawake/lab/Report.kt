package app.ringawake.lab

import android.content.Context
import android.os.Build
import app.ringawake.core.HOUR
import app.ringawake.core.MINUTE
import app.ringawake.core.Outcome
import app.ringawake.core.Phase
import app.ringawake.core.Reliability
import app.ringawake.core.Row
import app.ringawake.core.SECOND
import app.ringawake.core.Wake
import app.ringawake.ring.Check
import app.ringawake.ring.Diagnosis
import app.ringawake.ring.Exit
import app.ringawake.ring.ExitHistory
import app.ringawake.ring.Health
import app.ringawake.ring.RingController
import app.ringawake.ring.Texts
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The text that is shared. Without Android except in [of], so that it can be tested. */
object Report {
    fun of(context: Context, ring: RingController): String = text(
        rows = ring.rows(),
        now = ring.state.now(),
        zone = ZoneId.systemDefault(),
        device = listOf(
            "Celular: ${Build.MANUFACTURER} ${Build.MODEL}",
            "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), compilación ${Build.DISPLAY}",
            // On Xiaomi it carries the version of MIUI or HyperOS.
            "Versión del fabricante: ${Build.VERSION.INCREMENTAL}",
            "Parche de seguridad: ${Build.VERSION.SECURITY_PATCH}",
            "Versión del laboratorio: ${context.packageManager.getPackageInfo(context.packageName, 0).versionName}",
        ),
        checks = Diagnosis.run(context),
        exits = ExitHistory.recent(context),
    )

    /** The rows of the last night trial. */
    fun lastNight(rows: List<Row>): List<Row> {
        val group = rows.mapNotNull { it.alarm.group }.filter { it.startsWith(Lab.NIGHT) }.maxOrNull() ?: return emptyList()
        return rows.filter { it.alarm.group == group }
    }

    fun summary(rows: List<Row>): String {
        val result = Reliability.of(rows)
        val done = result.total - result.pending
        return buildString {
            append("Sonaron ${result.sounded} de $done")
            if (result.pending > 0) append(" (faltan ${result.pending} por llegar)")
            append(". ")
            if (result.missed > 0) append("Fallaron ${result.missed}. ")
            result.worstDelay?.let { append("Retraso: ${seconds(result.medianDelay!!)} lo normal, ${seconds(it)} el peor.") }
            if (result.late > 0) append(" ${result.late} pasaron de 10 s.")
        }.trim()
    }

    /** The agreed limit: all of them, with less than 10 seconds of delay. Null until it ends. */
    fun passed(rows: List<Row>): Boolean? {
        val result = Reliability.of(rows)
        return if (result.total == 0 || result.pending > 0) null else result.onTime == result.total
    }

    fun text(rows: List<Row>, now: Long, zone: ZoneId, device: List<String>, checks: List<Check>, exits: List<Exit>): String = buildString {
        val time = DateTimeFormatter.ofPattern("dd/MM HH:mm:ss")
        fun stamp(at: Long) = time.format(Instant.ofEpochMilli(at).atZone(zone))

        appendLine("INFORME DE ALARM LAB")
        appendLine("Hecho el ${stamp(now)}")
        device.forEach(::appendLine)

        val night = lastNight(rows)
        appendLine()
        appendLine("PRUEBA NOCTURNA")
        if (night.isEmpty()) appendLine("No se hizo.")
        else {
            appendLine(summary(night))
            appendLine(when (passed(night)) { null -> "Todavía no termina."; true -> "RESULTADO: APROBADA"; false -> "RESULTADO: NO APROBADA" })
            night.forEachIndexed { i, row ->
                val rest = if (i == 0) 0 else row.alarm.at - night[i - 1].alarm.at
                // Only from here can Android have entered deep idle.
                if (rest >= 75 * MINUTE) appendLine("   (descanso de ${rest / HOUR} h ${rest / MINUTE % 60} min)")
                appendLine(line(i + 1, row, exits, ::stamp))
            }
        }

        val tries = rows.filter { it.alarm.group == Lab.TRY }.takeLast(20)
        if (tries.isNotEmpty()) {
            appendLine()
            appendLine("PRUEBAS SUELTAS")
            tries.forEachIndexed { i, row -> appendLine(line(i + 1, row, exits, ::stamp)) }
        }

        appendLine()
        appendLine("¿PUEDE SONAR?")
        for (check in checks) {
            val mark = when (check.health) { Health.OK -> "bien"; Health.WARNING -> "atención"; Health.BROKEN -> "MAL"; Health.UNKNOWN -> "por revisar" }
            appendLine("- ${check.name}: $mark. ${check.detail}")
        }

        val since = (night.ifEmpty { tries }).minOfOrNull { it.trace.scheduledAt ?: it.alarm.at }?.minus(60 * SECOND)
        val relevant = exits.filter { since == null || it.at >= since }.take(25)
        appendLine()
        appendLine("VECES QUE EL SISTEMA CERRÓ LA APP")
        if (relevant.isEmpty()) appendLine("Ninguna registrada.") else relevant.forEach { appendLine("- ${stamp(it.at)}: ${it.reason}") }
    }.trimEnd()

    private fun line(number: Int, row: Row, exits: List<Exit>, stamp: (Long) -> String): String {
        val delay = Reliability.delayOf(row)
        val what = when {
            delay != null -> "sonó con ${seconds(delay)} de retraso por ${row.trace.route}" + by(row) + ending(row)
            row.outcome == Outcome.CANCELLED -> "cancelada"
            row.outcome == Outcome.REFUSED -> "no sonó: ${Texts.reason(row.trace.reason)}"
            row.phase == Phase.CLOSED && row.outcome != Outcome.NOT_RUNG -> "NO SE OYÓ, pero la apagaste"
            row.phase == Phase.CLOSED -> "NO SONÓ. ${Texts.reason(row.trace.reason)}" + stopped(row, exits, stamp)
            row.trace.firedAt != null -> "en curso, aún sin sonido"
            row.trace.scheduledAt != null -> "programada"
            else -> "guardada, pero el sistema no la aceptó"
        }
        return "$number. ${stamp(row.alarm.at)}: $what" + row.trace.conditions?.let { " [$it]" }.orEmpty()
    }

    private fun by(row: Row) = when (row.trace.firedBy) {
        Wake.ALARM, Wake.MESSAGE, null -> ""
        Wake.KEEPER -> " (la rescató la revisión de cada hora)"
        Wake.BOOT -> " (al reiniciar)"
        Wake.APP -> " (al abrir la app)"
        Wake.CLOCK -> " (al cambiar la hora)"
        Wake.WATCHDOG -> " (la rescató la vigilancia)"
    }

    private fun ending(row: Row) = when (row.outcome) {
        Outcome.AWAKE -> "; confirmaste que estabas despierto"
        Outcome.STOPPED -> "; la apagaste"
        else -> ""
    }

    /** A stop between being programmed and its time erases the alarms: it is the usual suspect. */
    private fun stopped(row: Row, exits: List<Exit>, stamp: (Long) -> String): String {
        val from = row.trace.scheduledAt ?: return ""
        val exit = exits.filter { it.byUser && it.at in from..row.alarm.at }.maxByOrNull { it.at } ?: return ""
        return " La app fue detenida el ${stamp(exit.at)}."
    }

    fun seconds(ms: Long): String = if (ms < 100 * SECOND) "%.1f s".format(java.util.Locale.ROOT, ms / 1000.0) else "${ms / 60_000} min ${ms / 1000 % 60} s"
}
