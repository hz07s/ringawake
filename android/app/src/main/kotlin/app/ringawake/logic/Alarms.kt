package app.ringawake.logic

import app.ringawake.core.AlarmEngine
import app.ringawake.core.FOREVER
import app.ringawake.core.LocalTimes
import app.ringawake.core.MINUTE
import app.ringawake.core.Outcome
import app.ringawake.core.OwnAlarm
import app.ringawake.core.Phase
import app.ringawake.core.Reliability
import app.ringawake.core.Row
import app.ringawake.core.SECOND
import app.ringawake.core.Style
import app.ringawake.ring.Texts
import app.ringawake.ring.Tone
import app.ringawake.sync.IncomingAlarm
import java.time.LocalDate

// One's own alarms, those that friends set for me and what already happened on this phone.

/** What rings next, whoever set it. */
data class Next(
    /** Of the alarm, for its actions. */
    val id: String,
    val at: Long,
    val name: String,
    /** Null: one's own. */
    val sender: String?,
    val kind: Kind,
) {
    enum class Kind { REPEATED, ONCE, NAP, FRIEND }
}

fun World.next(): Next? {
    val row = rows.filter { it.phase == Phase.PENDING && !it.held && it.alarm.at > now }.minByOrNull { it.alarm.at } ?: return null
    val alarm = row.alarm
    val kind = when {
        alarm.reported -> Next.Kind.FRIEND
        alarm.group == AlarmEngine.NAP -> Next.Kind.NAP
        alarm.repeat != null -> Next.Kind.REPEATED
        else -> Next.Kind.ONCE
    }
    return Next(alarm.id, alarm.at, titleOf(row), alarm.sender, kind)
}

fun World.naps(): List<Row> = rows.filter { it.alarm.group == AlarmEngine.NAP && it.phase == Phase.PENDING }

/** How the identifier of «Probar en 10 segundos» starts. For the engine it is a nap. */
const val TEST = "test:"

/** Who or what it is, for a line of a list. */
fun World.titleOf(row: Row): String = when {
    row.alarm.sender != null -> nameOf(row.alarm.sender)
    row.alarm.id.startsWith(TEST) -> "Prueba"
    row.alarm.group == AlarmEngine.NAP -> "Siesta"
    row.alarm.reported -> "Tuya, desde la web"
    else -> ownNames[row.alarm.id.substringBefore('@')] ?: "Alarma"
}

/** «Clase de Redes, lun a vie» */
fun World.lineOf(own: OwnAlarm): String {
    val name = ownNames[own.id]
    val time = clock
    val days = when {
        own.weekdays.isNotEmpty() -> weekdays(own.weekdays) + own.date?.let(::dateOf)?.takeIf { it > time.today }?.let { ", desde ${time.on(it)}" }.orEmpty()
        own.enabled -> "Solo ${time.on(time.nextRing(own.time, emptySet(), own.date))}"
        else -> "Una vez"
    }
    return if (name == null) days else "$name, ${days.small()}"
}

/** The day that is skipped, if it has not passed. */
fun World.skippedDay(own: OwnAlarm): String? = own.skip?.let(::dateOf)?.takeIf { own.enabled && LocalTimes.instant(it.atTime(java.time.LocalTime.parse(own.time)), clock.zone) > now }?.let { clock.on(it) }
fun World.skippedDay(alarm: IncomingAlarm): String? = alarm.skip?.let(::dateOf)?.takeIf { it >= clock.today }?.let { clock.on(it) }

fun World.lineOf(alarm: IncomingAlarm): String {
    val days = alarm.weekdays
    return if (days != null) weekdays(days) else clock.day(alarm.at)
}

/** «Yo», or whoever set it from the web in my name. */
fun World.whoOf(alarm: IncomingAlarm): String = alarm.from?.let(::nameOf) ?: "Tuya, desde la web"

// --- Sound ------------------------------------------------------------------------------------------------

fun toneText(style: Style): String = if (style.tone == null) Tone.CLASSIC.label else Tone.of(style.tone)?.label ?: "Tono del celular"
fun rampText(ms: Long): String = when {
    ms <= 0 -> "Desde el principio"
    ms < MINUTE -> "Sube en ${ms / SECOND} segundos"
    else -> "Sube en ${count((ms / MINUTE).toInt(), "minuto", "minutos")}"
}

fun soundLine(style: Style): String = listOfNotNull(rampText(style.rampMs), "vibra".takeIf { style.vibrate }).joinToString(", ")

// --- Activity ----------------------------------------------------------------------------------------------

/** A line of the log of this phone. `missed`: it should have rung and did not. */
data class Past(val id: String, val at: Long, val sender: String?, val title: String, val text: String, val missed: Boolean, val why: String?)

/** By day, the newest first. Without what was cancelled before being set here: the engine only keeps it so that it never rings. */
fun World.past(): List<Pair<LocalDate, List<Past>>> =
    rows.filter { it.phase == Phase.CLOSED && it.outcome != null && (it.outcome != Outcome.CANCELLED || it.trace.scheduledAt != null || it.alarm.sender != null) }
        .sortedByDescending { it.alarm.at }
        .map(::pastOf)
        .groupBy { LocalTimes.date(it.at, clock.zone) }.toList()

private fun World.pastOf(row: Row): Past {
    val who = row.alarm.sender?.let(::nameOf)
    val missed = row.outcome == Outcome.NOT_RUNG
    val hour = clock.time(row.alarm.at)
    val title = when {
        missed -> if (who != null) "La alarma de $who no sonó" else "${titleOf(row)} no sonó"
        who == null -> titleOf(row)
        row.outcome == Outcome.REFUSED -> "$who quiso despertarte"
        row.trace.soundedAt == null -> "Alarma de $who"
        else -> "$who te despertó"
    }
    val text = when (row.outcome) {
        Outcome.AWAKE -> "$hour, ${rang(row).replace(" y la apagaste", ", la apagaste")} y confirmaste que despertaste"
        Outcome.STOPPED -> "$hour, ${rang(row)}"
        Outcome.NO_ANSWER -> "$hour, sonó y nadie la apagó"
        Outcome.NOT_RUNG, Outcome.REFUSED -> "$hour. ${Texts.reason(row.trace.reason)}"
        Outcome.CANCELLED, null -> "$hour, cancelada antes de sonar"
    }
    return Past(row.alarm.id, row.alarm.at, row.alarm.sender, title, text, missed, if (missed) Texts.reason(row.trace.reason) else null)
}

private fun rang(row: Row): String {
    val delay = Reliability.delayOf(row) ?: return "la apagaste antes de que se oyera"
    val times = if (row.round > 1) " en la ronda ${row.round}" else ""
    return if (delay <= Reliability.ON_TIME) "sonó a su hora y la apagaste$times" else "sonó ${if (delay < MINUTE) "${delay / SECOND} s" else span(delay)} tarde y la apagaste$times"
}

/** Of somebody or of everybody, whichever lasts longer. 0: not paused. */
fun World.pausedUntil(person: String? = null): Long =
    maxOf(account.allPausedUntil, person?.let(::friend)?.pausedUntil ?: 0).takeIf { it > now } ?: 0

fun World.pauseText(until: Long): String = if (until >= FOREVER) "En pausa hasta que la quites" else "En pausa ${clock.until(until)}"
