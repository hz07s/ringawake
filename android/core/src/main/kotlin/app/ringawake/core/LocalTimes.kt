package app.ringawake.core

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

object LocalTimes {
    /** A time skipped by a clock change moves to the first one that exists; a repeated one is its first pass. */
    fun instant(local: LocalDateTime, zone: ZoneId): Long {
        val gap = zone.rules.getTransition(local)?.takeIf { it.isGap }
        return (gap?.instant ?: local.atZone(zone).withEarlierOffsetAtOverlap().toInstant()).toEpochMilli()
    }

    fun instant(local: String, zone: ZoneId): Long = instant(LocalDateTime.parse(local), zone)

    // `LocalDate.ofInstant` needs Android 14.
    fun date(at: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()

    /** Today at that time, or tomorrow if it already passed. */
    fun next(time: LocalTime, now: Long, zone: ZoneId): LocalDateTime {
        val today = date(now, zone).atTime(time)
        return if (instant(today, zone) > now) today else today.plusDays(1)
    }

    /** "Until tomorrow": the first 5:00 that leaves some hours of peace, also when it is said in the middle of the night. */
    fun untilTomorrow(now: Long, zone: ZoneId): Long = instant(next(LocalTime.of(5, 0), now + 4 * HOUR, zone), zone)

    /** Every time that it rings after an instant, in order. The clock on the wall rules: contract/vectors/repeat.json. */
    fun repeats(repeat: Repeat, time: LocalTime, after: Long, zone: ZoneId): Sequence<LocalDateTime> {
        val first = maxOf(LocalDate.parse(repeat.from), date(after, zone))
        return generateSequence(first) { it.plusDays(1) }
            .map { it.atTime(time) }
            .takeWhile { instant(it, zone) < repeat.until }
            .filter { it.dayOfWeek.value in repeat.weekdays && it.toLocalDate().toString() != repeat.skip && instant(it, zone) > after }
    }
}
