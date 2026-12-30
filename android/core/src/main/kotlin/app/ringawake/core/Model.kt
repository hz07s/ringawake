package app.ringawake.core

import java.time.ZoneId

const val SECOND = 1_000L
const val MINUTE = 60 * SECOND
const val HOUR = 60 * MINUTE
const val DAY = 24 * HOUR

/** "Until I remove it". The last instant that the contract accepts. */
const val FOREVER = 8_640_000_000_000_000L

enum class Kind { SCHEDULED, NOW }

/** How stubborn an alarm is. The owner of the phone decides it, never who creates the alarm. */
data class Insistence(
    val rounds: Int = 3,
    val roundMs: Long = 2 * MINUTE,
    val pauseMs: Long = MINUTE,
    /** How many times "Are you still awake?" is asked after turning it off. */
    val checks: Int = 2,
    val checkAfterMs: Long = 5 * MINUTE,
    val checkWaitMs: Long = MINUTE,
    /** Only for one's own alarms (D21). 0: there is no such button. */
    val snoozeMs: Long = 0,
) {
    fun encode() = listOf(rounds, roundMs, pauseMs, checks, checkAfterMs, checkWaitMs, snoozeMs).joinToString("|")

    companion object {
        /** An alarm of one's own does not ask afterwards unless one wants it to. */
        val OWN = Insistence(checks = 0, snoozeMs = 10 * MINUTE)

        fun decode(text: String): Insistence {
            val n = text.split("|").map(String::toLong)
            return Insistence(n[0].toInt(), n[1], n[2], n[3].toInt(), n[4], n[5], n[6])
        }
    }
}

/** How it sounds. Also decided by the owner of the phone. */
data class Style(
    val sound: Boolean = true,
    /** Percentage of the alarm volume of the phone. It never goes above. */
    val volume: Int = 80,
    val rampMs: Long = 8 * SECOND,
    val vibrate: Boolean = true,
    /** Turn the screen on over the lock screen. Without it only the notification appears. */
    val screen: Boolean = true,
    /** Name of one of the sounds of the app, or the address of one of the phone. Null: the usual one. */
    val tone: String? = null,
) {
    fun encode() = listOf(sound, volume, rampMs, vibrate, screen, tone.orEmpty()).joinToString("|")

    companion object {
        fun decode(text: String): Style {
            val s = text.split("|", limit = 6)
            return Style(s[0].toBoolean(), s[1].toInt(), s[2].toLong(), s[3].toBoolean(), s[4].toBoolean(), s[5].ifEmpty { null })
        }
    }
}

/** Days of the week on which it rings, at the time in [Alarm.local]. */
data class Repeat(
    /** 1 = Monday, 7 = Sunday. */
    val weekdays: Set<Int>,
    /** The first local day that counts. */
    val from: String,
    /** Nothing rings from this instant on. */
    val until: Long = FOREVER,
    /** A local day that does not ring: "skip only the next one". */
    val skip: String? = null,
) {
    init {
        require(weekdays.isNotEmpty() && weekdays.all { it in 1..7 }) { "Week days" }
    }
}

/**
 * An alarm, with everything needed to ring and nothing else: it is saved in storage readable before the first unlock,
 * so names, messages and tokens have no place here.
 */
data class Alarm(
    val id: String,
    /** If it repeats, the next time. */
    val at: Long,
    val rev: Int = 1,
    val kind: Kind = Kind.SCHEDULED,
    /** From then on it does not start to ring: it is reported as not rung. If it repeats, the limit of this time only. */
    val expiresAt: Long = at + if (kind == Kind.NOW) NOW_VALID else SCHEDULED_VALID,
    /** "2026-12-30T07:00": the time of whoever sleeps, which follows them when they travel. Null: a fixed instant. */
    val local: String? = null,
    /** Opaque identifier of the friend who created it, whose permission is needed. Null: one's own. */
    val sender: String? = null,
    val group: String? = null,
    val insistence: Insistence = Insistence(),
    val style: Style = Style(),
    val repeat: Repeat? = null,
    /** The server knows it and has to be told what happens. One's own alarms, made on this phone, never leave it. */
    val reported: Boolean = false,
    /** Accepted one by one: it may ring outside the schedule of the friend. */
    val accepted: Boolean = false,
    /** Number of the message or answer of the server that brought it. */
    val seq: Long = 0,
) {
    companion object {
        const val NOW_VALID = 10 * MINUTE
        const val SCHEDULED_VALID = 30 * MINUTE
    }
}

enum class Phase {
    /** A friend asks for it and it has not been accepted: it does not ring. */
    PROPOSED,

    /** Waiting for its time, or for a call to end. */
    PENDING,
    RINGING,

    /** Between rounds. */
    PAUSED,

    /** "10 more minutes". Only one's own. */
    SNOOZED,

    /** Turned off, but whoever sleeps has not said that they are awake. */
    WAITING,

    /** Asking "Are you still awake?". */
    CHECKING,
    CLOSED,
}

/** [REFUSED]: this phone said no, because of the permissions or because it arrived too late. */
enum class Outcome { AWAKE, STOPPED, NO_ANSWER, NOT_RUNG, CANCELLED, REFUSED }

/** Why it was not heard. */
enum class Reason {
    DEVICE_OFF,

    /** The phone was rebooted and the system did not tell the app in time. */
    REBOOT_UNTOLD,

    /** The system did not accept the alarm. */
    NOT_SCHEDULED,

    /** It was programmed and the system did not deliver it. */
    NOT_DELIVERED,
    CLOCK_CHANGED,
    ZONE_CHANGED,

    /** The message arrived too late. */
    EXPIRED,
    IN_CALL,

    /** Do not disturb in "total silence". */
    TOTAL_SILENCE,

    /** Do not disturb with alarms blocked. */
    ALARMS_SILENCED,
    VOLUME_ZERO,

    /** The system refused to play in the background. */
    AUDIO_BLOCKED,
    PLAYER_FAILED,

    /** The service that rings could not start. */
    SERVICE_BLOCKED,

    /** Whoever sleeps paused or silenced that person, or everybody. */
    MUTED,
    NO_PERMISSION,

    /** The permission had an end, and it passed. */
    PERMISSION_ENDED,
    OUTSIDE_SCHEDULE,
}

/** Who made the engine look at the clock. It tells an alarm delivered by the system from one saved by the second net. */
enum class Wake { ALARM, WATCHDOG, BOOT, CLOCK, KEEPER, MESSAGE, APP }

/** What happened with an alarm, with its times: what the report is made of. */
data class Trace(
    /** Last time the system accepted it. */
    val scheduledAt: Long? = null,
    val firedAt: Long? = null,
    val firedBy: Wake? = null,
    /** The sound was checked to be going forward, not only asked for. */
    val soundedAt: Long? = null,
    /** Where it came out: speaker, headphones, vibration. */
    val route: String? = null,
    val stoppedAt: Long? = null,
    val reason: Reason? = null,
    /** State of the phone when it was delivered. */
    val conditions: String? = null,
    /** In which start of the phone it was [scheduledAt], as [Environment.boots] counts them. */
    val scheduledBoot: Int? = null,
)

data class Row(
    val alarm: Alarm,
    val phase: Phase = Phase.PENDING,
    /** When the phase ends. Null once closed. */
    val nextAt: Long? = alarm.at,
    val round: Int = 0,
    /** Whether the sound of this round was confirmed. */
    val heard: Boolean = false,
    val checks: Int = 0,
    val outcome: Outcome? = null,
    val trace: Trace = Trace(),
    /** Last number given to an event of this alarm: it gives them their order, not the clock. */
    val n: Int = 0,
    /** The time that the server was told that it is programmed for. */
    val told: Long? = null,
) {
    /** Due, but there is a call: it vibrates and does not sound yet (D68). */
    val held get() = phase == Phase.PENDING && trace.firedAt != null

    /** It has already rung or tried to, and has not finished. */
    val started get() = phase != Phase.PENDING && phase != Phase.PROPOSED && phase != Phase.CLOSED

    /** Whether "10 more minutes" can be offered. */
    val snoozes get() = alarm.sender == null && !alarm.reported && alarm.insistence.snoozeMs > 0

    /** All its times, moved to another clock. */
    internal fun moved(ms: Long): Row = if (ms == 0L) this else copy(
        alarm = alarm.copy(at = alarm.at + ms, expiresAt = alarm.expiresAt + ms), nextAt = nextAt?.plus(ms),
        trace = trace.copy(
            scheduledAt = trace.scheduledAt?.plus(ms), firedAt = trace.firedAt?.plus(ms), soundedAt = trace.soundedAt?.plus(ms), stoppedAt = trace.stoppedAt?.plus(ms),
        ),
    )
}

/** What the server is told. `wire` is the name in the contract. */
enum class EventType(val wire: String) {
    STORED("stored"),
    RINGING("ringing"),
    PAUSED("round_ended"),
    STOPPED("stopped"),
    AWAKE("awake"),
    NO_ANSWER("no_answer"),
    NOT_RUNG("not_rung"),
    REFUSED("refused"),
    CANCELLED("cancelled"),
}

/** Its times are those of the server, not those of the clock of the phone. */
data class Event(
    val alarmId: String,
    val rev: Int,
    val n: Int,
    val type: EventType,
    val at: Long,
    val reason: Reason? = null,
    /** When it will ring ([EventType.STORED]), when the round ends ([EventType.RINGING]) or when the next one starts ([EventType.PAUSED]). */
    val until: Long? = null,
    /** Never used twice, not even after deleting it. */
    val seq: Long = 0,
)

enum class Mode { IDLE, WAITING, SNOOZED, HELD, PAUSED, CHECKING, RINGING }

/** What the phone must be doing right now. Whoever rings only makes the phone match it. */
data class Scene(val mode: Mode, val rows: List<Row> = emptyList()) {
    val until: Long? get() = rows.mapNotNull { it.nextAt }.minOrNull()

    /** Only if nobody else is waking this person up: with friends there is no "10 more minutes" (D21). */
    val canSnooze get() = (mode == Mode.RINGING || mode == Mode.PAUSED) && rows.isNotEmpty() && rows.all { it.snoozes }

    /** With several at the same time, the loudest wins. */
    val style: Style
        get() = rows.map { it.alarm.style }.reduceOrNull { a, b ->
            Style(a.sound || b.sound, maxOf(if (a.sound) a.volume else 0, if (b.sound) b.volume else 0), minOf(a.rampMs, b.rampMs), a.vibrate || b.vibrate, a.screen || b.screen, a.tone ?: b.tone)
        } ?: Style()

    companion object {
        val IDLE = Scene(Mode.IDLE)
    }
}

enum class PutResult {
    STORED,
    DUPLICATE,
    EXPIRED,

    /** The system does not accept it. */
    NOT_SCHEDULED,
    REFUSED,

    /** It would be refused, but the permissions here may be old. Nothing was saved: ask the server and put it again (D60). */
    DOUBTFUL,
}

/** An alarm of one's own, as it is seen in the list. The name is kept elsewhere: it is private. */
data class OwnAlarm(
    val id: String,
    /** "07:00". */
    val time: String,
    /** Empty: only once, and then it turns itself off. */
    val weekdays: Set<Int> = emptySet(),
    val enabled: Boolean = true,
    val style: Style = Style(),
    val insistence: Insistence = Insistence.OWN,
    val skip: String? = null,
    /** "2026-12-30": only that day or, with [weekdays], the first one that counts. Null: from now on. */
    val date: String? = null,
)

/** What a friend may do on this phone. */
data class Permission(
    /** Only propose: each alarm has to be accepted. */
    val ask: Boolean = false,
    val wakeNow: Boolean = true,
    /** Minutes of the local day. If the start is later than the end, it crosses midnight. */
    val startMin: Int = 0,
    val endMin: Int = 24 * 60,
    val expiresAt: Long = FOREVER,
    val pausedUntil: Long = 0,
    /** That friend signed in on another phone and one has not said yet that it is them. */
    val suspended: Boolean = false,
    /** It ends only without being used for 90 days. */
    val idle: Boolean = false,
) {
    val limits get() = Limits(ask, wakeNow, startMin, endMin)
    fun with(limits: Limits) = copy(ask = limits.ask, wakeNow = limits.wakeNow, startMin = limits.startMin, endMin = limits.endMin)

    companion object {
        const val IDLE_LASTS = 90 * DAY
    }
}

/** The part of a [Permission] that can be cut down here without a network. */
data class Limits(val ask: Boolean, val wakeNow: Boolean, val startMin: Int, val endMin: Int) {
    fun encode() = listOf(ask, wakeNow, startMin, endMin).joinToString("|")

    companion object {
        fun decode(text: String) = text.split("|").let { (ask, now, start, end) -> Limits(ask.toBoolean(), now.toBoolean(), start.toInt(), end.toInt()) }
    }
}

/** A restriction made on this phone. It already rules here; the server has to be told. */
data class Order(
    val type: Type,
    /** A person, or an alarm in [Type.DECLINE] and [Type.SKIP]. */
    val target: String? = null,
    /** End of the pause. Null: until it is removed. */
    val until: Long? = null,
    /** The local day that is skipped. */
    val date: String? = null,
    val seq: Long = 0,
    /** What remains with [Type.LIMIT]. */
    val limits: Limits? = null,
) {
    enum class Type { PAUSE, PAUSE_ALL, CUT_ALL, REVOKE, BLOCK, UNLINK, DECLINE, SKIP, LIMIT }
}

/** The whole state that the server gives. What is not here no longer exists. */
data class RemoteState(
    val seq: Long,
    val serverTime: Long,
    val permissions: Map<String, Permission>,
    val allPausedUntil: Long,
    val alarms: List<RemoteAlarm>,
    /** Whose phone this is: what comes from them needs no permission. */
    val me: String? = null,
)

data class RemoteAlarm(val action: Action, val alarm: Alarm) {
    enum class Action { RING, ASK, REMOVE }
}

interface Environment {
    fun now(): Long
    fun bootedAt(): Long

    /** How many times the phone was turned on. Unlike [bootedAt], it does not move with the clock. */
    fun boots(): Int

    /** Milliseconds since the phone was turned on, also asleep. Nobody can move it. */
    fun elapsed(): Long
    fun zone(): ZoneId
    fun inCall(): Boolean
    fun conditions(): String
}

interface AlarmScheduler {
    /** Replaces everything programmed before. False if the system does not allow it. */
    fun program(times: List<Long>): Boolean
}

/** Called after saving, never in the middle. */
interface Display {
    fun render(scene: Scene)
    fun missed(rows: List<Row>)

    /** There are new events or orders for the server. */
    fun toTell()
}

/** A corner of the disk reserved beforehand: it can be written although there is no space left. Short, and nothing private. */
interface Aside {
    fun read(): String
    fun write(text: String)

    companion object {
        /** It remembers nothing. */
        val NONE = object : Aside {
            override fun read() = ""
            override fun write(text: String) = Unit
        }
    }
}

interface AlarmStore {
    fun <T> transaction(block: () -> T): T
    fun rows(): List<Row>

    /** Those that still have something to do. */
    fun open(): List<Row> = rows().filter { it.nextAt != null }
    fun row(id: String): Row?
    fun put(row: Row)
    fun remove(id: String)
    fun prune(closedBefore: Long)

    fun owns(): List<OwnAlarm>
    fun own(id: String): OwnAlarm? = owns().firstOrNull { it.id == id }
    fun putOwn(own: OwnAlarm)
    fun removeOwn(id: String)

    fun permissions(): Map<String, Permission>
    fun setPermission(sender: String, permission: Permission?)

    fun events(): List<Event>
    fun addEvent(event: Event)
    fun removeEvents(seqs: Collection<Long>)

    fun orders(): List<Order>
    fun addOrder(order: Order)
    fun removeOrder(seq: Long)

    /** Loose values: the clock of the server, the general pause… */
    fun value(key: String): String?
    fun setValue(key: String, value: String?)
}
