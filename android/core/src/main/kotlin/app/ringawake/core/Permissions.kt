package app.ringawake.core

import java.time.Instant
import java.time.ZoneId

/** May it ring at that instant? The same rule as the server, with the copy of this phone: contract/vectors/permission.json. */
object Permissions {
    private const val DAY_MINUTES = 24 * 60

    enum class Verdict { RING, ASK, NO_PERMISSION, EXPIRED, PAUSED, OUTSIDE_SCHEDULE }

    fun judge(permission: Permission?, allPausedUntil: Long, kind: Kind, at: Long, accepted: Boolean, zone: ZoneId): Verdict = when {
        permission == null || permission.suspended -> Verdict.NO_PERMISSION
        at >= permission.expiresAt -> Verdict.EXPIRED
        at < maxOf(permission.pausedUntil, allPausedUntil) -> Verdict.PAUSED
        kind == Kind.NOW && (permission.ask || !permission.wakeNow) -> Verdict.NO_PERMISSION
        accepted -> Verdict.RING
        permission.ask -> Verdict.ASK
        inSchedule(at, permission.startMin, permission.endMin, zone) -> Verdict.RING
        kind == Kind.SCHEDULED -> Verdict.ASK
        else -> Verdict.OUTSIDE_SCHEDULE
    }

    /** What both allow: it can never give more than before. */
    fun narrow(old: Limits, wanted: Limits): Limits {
        val both = List(DAY_MINUTES) { inSchedule(it, old.startMin, old.endMin) && inSchedule(it, wanted.startMin, wanted.endMin) }
        val (ask, wakeNow) = (old.ask || wanted.ask) to (old.wakeNow && wanted.wakeNow)
        if (both.all { it }) return Limits(ask, wakeNow, 0, DAY_MINUTES)
        // The longest stretch, which may cross midnight. Two schedules can leave two stretches, and a permission only has one.
        var (start, length) = 0 to 0
        for (from in 0 until DAY_MINUTES) if (both[from] && !both[(from + DAY_MINUTES - 1) % DAY_MINUTES]) {
            val long = (0 until DAY_MINUTES).takeWhile { both[(from + it) % DAY_MINUTES] }.size
            if (long > length) { start = from; length = long }
        }
        // No hour is left, and a schedule cannot be empty: everything has to be accepted.
        if (length == 0) return Limits(ask = true, wakeNow = false, old.startMin, old.endMin)
        val end = (start + length) % DAY_MINUTES
        return Limits(ask, wakeNow, start, if (end == 0) DAY_MINUTES else end)
    }

    private fun inSchedule(at: Long, start: Int, end: Int, zone: ZoneId): Boolean {
        val time = Instant.ofEpochMilli(at).atZone(zone)
        return inSchedule(time.hour * 60 + time.minute, start, end)
    }

    fun inSchedule(minute: Int, start: Int, end: Int) = if (start < end) minute in start until end else minute >= start || minute < end
}
