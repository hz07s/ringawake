package app.ringawake.logic

import app.ringawake.core.HOUR
import app.ringawake.core.LocalTimes
import app.ringawake.core.MINUTE
import app.ringawake.sync.AlarmState
import app.ringawake.sync.Friend
import app.ringawake.sync.Mode
import app.ringawake.sync.Outgoing
import app.ringawake.sync.Terms
import java.time.LocalDate

// What to show of the alarms that I set for others. The state comes from the server: here it is only put in order. It is the same
// as web/src/logic/alarms.ts.

/** Of the contract: contract/generated/limits.json. */
object Limits {
    const val NAME = 40
    const val TEXT = 140
    const val DAYS_AHEAD = 60L
    const val PENDING_PER_PERSON = 5
    const val GAP_MINUTES = 10
    const val START_WINDOW = 10 * MINUTE
    const val LONGEST_RING = HOUR
    const val LINKS = 20
    const val INVITES = 5
    const val MOST_PER_DAY = 10
}

enum class Look { PLAIN, ACCENT, OK, WARN, BAD }

fun lookOf(state: AlarmState): Look = when (state) {
    AlarmState.SENT, AlarmState.CANCELLED, AlarmState.UNAVAILABLE -> Look.PLAIN
    AlarmState.STORED, AlarmState.AWAKE -> Look.OK
    AlarmState.RINGING -> Look.ACCENT
    AlarmState.AWAITING_APPROVAL, AlarmState.PAUSED_BETWEEN_ROUNDS, AlarmState.STOPPED, AlarmState.CANCEL_PENDING, AlarmState.UNKNOWN -> Look.WARN
    AlarmState.LATE, AlarmState.NO_ANSWER, AlarmState.NOT_DELIVERED, AlarmState.UNCONFIRMED, AlarmState.NOT_RUNG -> Look.BAD
}

/** Those whose text says «Llámale». */
fun asksToCall(state: AlarmState) = state == AlarmState.NO_ANSWER || state == AlarmState.LATE || state == AlarmState.UNCONFIRMED || state == AlarmState.NOT_RUNG

val Outgoing.isNow get() = kind == "now"

/** One that repeats is over only when it was cancelled or its 30 days passed (D50): "unavailable" can come back. */
fun Outgoing.isOver(now: Long): Boolean {
    val repeat = repeat ?: return state.finished
    return state == AlarmState.CANCELLED || state == AlarmState.NOT_DELIVERED || now >= repeat.until
}

fun Outgoing.canCancel(now: Long): Boolean = when {
    state == AlarmState.CANCEL_PENDING || state == AlarmState.CANCELLED -> false
    repeat != null -> !isOver(now)
    // It could ring again (D46).
    else -> !state.finished || state.mayRingAgain && now < at + Limits.START_WINDOW + Limits.LONGEST_RING
}

/** One that repeats and was accepted is replaced, not edited. */
fun Outgoing.canEdit(now: Long): Boolean = !isNow && date != null && localTime != null && when {
    repeat != null -> state == AlarmState.AWAITING_APPROVAL
    else -> now < at && (state == AlarmState.SENT || state == AlarmState.STORED || state == AlarmState.AWAITING_APPROVAL)
}

enum class Step { SENT, STORED, RINGING, STOPPED, AWAKE }
enum class Progress { DONE, CURRENT, PENDING }

/** How far it got, or null where the path was cut: there the only truth is the text of the state. */
fun stepsOf(state: AlarmState): List<Pair<Step, Progress>>? {
    val reached = when (state) {
        AlarmState.SENT, AlarmState.LATE -> Step.SENT
        AlarmState.STORED -> Step.STORED
        AlarmState.RINGING, AlarmState.PAUSED_BETWEEN_ROUNDS, AlarmState.NO_ANSWER -> Step.RINGING
        AlarmState.STOPPED -> Step.STOPPED
        AlarmState.AWAKE -> Step.AWAKE
        else -> return null
    }
    return Step.entries.map {
        it to when {
            it < reached || it == reached && state == AlarmState.AWAKE -> Progress.DONE
            it == reached -> Progress.CURRENT
            else -> Progress.PENDING
        }
    }
}

/** What needs to be looked at goes first. */
private val URGENCY = listOf(
    AlarmState.LATE, AlarmState.NO_ANSWER, AlarmState.NOT_RUNG, AlarmState.UNCONFIRMED, AlarmState.NOT_DELIVERED, AlarmState.UNKNOWN, AlarmState.RINGING,
    AlarmState.PAUSED_BETWEEN_ROUNDS, AlarmState.CANCEL_PENDING, AlarmState.STOPPED, AlarmState.UNAVAILABLE, AlarmState.AWAITING_APPROVAL, AlarmState.SENT, AlarmState.STORED,
    AlarmState.AWAKE, AlarmState.CANCELLED,
)

/** The same alarm for several people is a single line while it says the same. */
data class Sent(val alarms: List<Outgoing>) {
    val first get() = alarms.first()
    val state: AlarmState = URGENCY.first { state -> alarms.any { it.state == state } }

    /** How many are in [state]. */
    val same = alarms.count { it.state == state }
}

fun sentOf(alarms: List<Outgoing>): List<Sent> = alarms.groupBy { a -> a.group?.let { "$it ${a.date} ${a.localTime}" } ?: a.alarm }.values.map(::Sent)

/** `now`: happening. `next`: for later. `done`: results, which the server hides after 2 hours (D15). */
data class Sections(val now: List<Sent>, val next: List<Sent>, val done: List<Sent>)

fun sectionsOf(alarms: List<Outgoing>, now: Long): Sections {
    val (over, alive) = alarms.partition { it.isOver(now) }
    val (later, running) = alive.partition { !it.isNow && (it.repeat != null || now < it.at) }
    return Sections(sentOf(running).sortedByDescending { it.first.at }, sentOf(later).sortedBy { it.first.at }, sentOf(over).sortedByDescending { it.first.at })
}

/** The "wake now" of this person that is still going on. */
fun wakingNow(alarms: List<Outgoing>, person: String): Outgoing? = alarms.firstOrNull { it.isNow && it.to == person && !it.state.finished }

enum class CanWake { NOW, ASK, NONE }

fun canWake(terms: Terms?): CanWake = when {
    terms == null -> CanWake.NONE
    terms.mode == Mode.ALLOW && terms.wakeNow -> CanWake.NOW
    else -> CanWake.ASK
}

/** First those who can be woken up with a single button. */
fun wakeable(friends: List<Friend>, nameOf: (String) -> String): List<Friend> =
    friends.filter { it.theyAllow != null }.sortedWith(compareBy<Friend> { canWake(it.theyAllow) }.then { a, b -> byName.compare(nameOf(a.person), nameOf(b.person)) })

// --- Before sending -----------------------------------------------------------------------------------

/** What will happen with this alarm for this person, with what both can already see (S18). The server decides: nothing here prevents trying. */
sealed interface Expectation {
    data object Rings : Expectation
    data object Outside : Expectation
    data object Asks : Expectation
    data object Repeats : Expectation
    data object NoPermission : Expectation
    data class DayFull(val limit: Int) : Expectation
    data class TooMany(val limit: Int) : Expectation
    data class TooClose(val time: String) : Expectation
    data object NoText : Expectation
}

/** `mine`: the others that I already set for them. */
fun expect(terms: Terms?, date: LocalDate, time: String, weekdays: Set<Int>, hasText: Boolean, mine: List<Outgoing>, clock: Clock): List<Expectation> {
    if (terms == null) return listOf(Expectation.NoPermission)
    val alive = mine.filter { a -> !a.isNow && a.date != null && a.localTime != null && if (a.repeat != null) !a.isOver(clock.now) else !a.state.finished }
    // Each day of the ones that repeat counts too.
    val days = if (weekdays.isEmpty()) listOf(date) else (0L until 30L).map(date::plusDays).filter { it.dayOfWeek.value in weekdays }
    val sameDay = days.map { day -> alive.filter { it.isOn(day, clock) } }
    return buildList {
        add(
            when {
                weekdays.isNotEmpty() -> Expectation.Repeats
                terms.mode == Mode.ASK -> Expectation.Asks
                inSchedule(minutesOf(time), terms.startMin, terms.endMin) -> Expectation.Rings
                else -> Expectation.Outside
            },
        )
        if (sameDay.any { it.size >= terms.alarmsPerDay }) add(Expectation.DayFull(terms.alarmsPerDay))
        else if (alive.size >= Limits.PENDING_PER_PERSON) add(Expectation.TooMany(Limits.PENDING_PER_PERSON))
        sameDay.flatten().firstOrNull { kotlin.math.abs(minutesOf(it.localTime!!) - minutesOf(time)) < Limits.GAP_MINUTES }?.let { add(Expectation.TooClose(it.localTime!!)) }
        if (hasText && !terms.allowText) add(Expectation.NoText)
    }
}

private fun Outgoing.isOn(day: LocalDate, clock: Clock): Boolean {
    val first = dateOf(date!!)
    val repeat = repeat ?: return day == first
    return day >= first && LocalTimes.instant(day.atStartOfDay(), clock.zone) < repeat.until && day.dayOfWeek.value in repeat.weekdays
}

/** With my clock, because theirs is not known. Only to warn. */
fun Clock.probablyOutside(terms: Terms): Boolean = !inSchedule(minuteOfDay(), terms.startMin, terms.endMin)
