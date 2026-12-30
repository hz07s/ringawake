package app.ringawake.logic

import app.ringawake.core.DAY
import app.ringawake.core.FOREVER
import app.ringawake.core.LocalTimes
import app.ringawake.core.MINUTE
import app.ringawake.core.Permissions
import app.ringawake.core.Repeat
import java.text.Collator
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** The only language of the app, also for what is not written here: the calendar and what the components say with TalkBack. */
val SPANISH: Locale = Locale.forLanguageTag("es")

/** Dates and hours put into words. The present always arrives with it. */
data class Clock(val now: Long, val zone: ZoneId, val hours24: Boolean = true) {
    val today: LocalDate get() = LocalTimes.date(now, zone)

    /** «06:30» or «6:30 a. m.». 24:00 is the end of the day. */
    fun time(minutes: Int): String {
        val (hour, minute) = minutes / 60 to "%02d".format(Locale.ROOT, minutes % 60)
        if (hours24) return "%02d".format(Locale.ROOT, hour) + ":$minute"
        return "${if (hour % 12 == 0) 12 else hour % 12}:$minute ${if (hour % 24 < 12) "a. m." else "p. m."}"
    }

    fun time(hhmm: String): String = time(minutesOf(hhmm))
    fun time(at: Long): String = time(Instant.ofEpochMilli(at).atZone(zone).let { it.hour * 60 + it.minute })

    fun minuteOfDay(at: Long = now): Int = Instant.ofEpochMilli(at).atZone(zone).let { it.hour * 60 + it.minute }

    /** «Hoy», «Mañana», «Jueves 31», «Lunes 11 de enero». */
    fun day(date: LocalDate): String = when (date) {
        today -> "Hoy"
        today.plusDays(1) -> "Mañana"
        today.minusDays(1) -> "Ayer"
        else -> {
            val far = date.year != today.year || date.month != today.month
            (date.dayOfWeek.getDisplayName(TextStyle.FULL, SPANISH) + " ${date.dayOfMonth}" + if (far) " de ${month(date)}" else "").capital()
        }
    }

    fun day(at: Long): String = day(LocalTimes.date(at, zone))

    /** Inside a sentence: «mañana», «el jueves 31». */
    fun on(date: LocalDate): String = day(date).small().let { if (it[it.lastIndex].isDigit() || " de " in it) "el $it" else it }
    fun on(at: Long): String = on(LocalTimes.date(at, zone))

    /** «mañana a las 05:00», «el jueves 31 a las 05:00» */
    fun moment(at: Long): String = "${on(at)} a las ${time(at)}"

    /** `at` can be "forever", which has no hour. */
    fun until(at: Long): String = if (at >= FOREVER) "hasta que lo quites" else "hasta ${moment(at)}"

    /** «05:00 a 22:00» */
    fun range(startMin: Int, endMin: Int): String = if (startMin == 0 && endMin == 24 * 60) "a cualquier hora" else "${time(startMin)} a ${time(endMin)}"

    private fun month(date: LocalDate) = date.month.getDisplayName(TextStyle.FULL, SPANISH)
}

fun minutesOf(hhmm: String): Int = hhmm.substring(0, 2).toInt() * 60 + hhmm.substring(3, 5).toInt()
fun hhmm(minutes: Int): String = "%02d:%02d".format(Locale.ROOT, minutes / 60, minutes % 60)

/**
 * An alarm of a friend is moved to the clock of this phone, which is never exactly that of the server: 06:59:59.4 is said as 07:00,
 * and one of midnight does not fall on the day before.
 */
fun wholeMinute(at: Long): Long = Math.floorDiv(at + MINUTE / 2, MINUTE) * MINUTE

/** «7 h 42 min», «1 día 15 h», «3 días». Rounded up, so that it never says zero before its time. */
fun span(ms: Long): String {
    val minutes = maxOf(1, (ms + MINUTE - 1) / MINUTE)
    return when {
        minutes < 60 -> "$minutes min"
        minutes < 1440 -> if (minutes % 60 == 0L) "${minutes / 60} h" else "${minutes / 60} h ${minutes % 60} min"
        // «en 2 días» would contradict «mañana».
        minutes < 3 * 1440 -> ((minutes + 59) / 60).let { hours -> count((hours / 24).toInt(), "día", "días") + if (hours % 24 == 0L) "" else " ${hours % 24} h" }
        else -> count(Math.round(minutes / 1440.0).toInt(), "día", "días")
    }
}

/** For what ends soon: «45 s», «9 min». */
fun countdown(ms: Long): String = if (ms < 90_000) "${maxOf(0, (ms + 999) / 1000)} s" else span(ms)

private val SHORT = listOf("lun", "mar", "mié", "jue", "vie", "sáb", "dom")
val WEEKDAYS = listOf("Lunes", "Martes", "Miércoles", "Jueves", "Viernes", "Sábado", "Domingo")
val LETTERS = listOf("L", "M", "X", "J", "V", "S", "D")

/** «Todos los días», «Lun a vie», «Lun, mié y vie», «Cada jueves». */
fun weekdays(days: Collection<Int>): String {
    if (days.size == 7) return "Todos los días"
    if (days.size == 1) return "Cada ${WEEKDAYS[days.first() - 1].small()}"
    val sorted = days.sorted()
    val names = sorted.map { SHORT[it - 1] }
    val row = sorted.size > 2 && sorted.zipWithNext().all { (a, b) -> b == a + 1 }
    return (if (row) "${names.first()} a ${names.last()}" else list(names)).capital()
}

/** «Ana, Beto e Inés» */
fun list(names: List<String>): String {
    if (names.size < 2) return names.firstOrNull().orEmpty()
    val last = names.last()
    val sound = last.lowercase(SPANISH)
    val and = if (sound.startsWith("i") && !sound.startsWith("ia") && !sound.startsWith("ie") || sound.startsWith("hi") && !sound.startsWith("hie") || sound.startsWith("í")) "e" else "y"
    return names.dropLast(1).joinToString(", ") + " $and $last"
}

fun count(n: Int, one: String, more: String) = "$n ${if (n == 1) one else more}"
fun String.capital() = replaceFirstChar { it.titlecase(SPANISH) }

/** Only the first letter: «Jueves 31» in the middle of a sentence. */
fun String.small() = replaceFirstChar { it.lowercase(SPANISH) }

/** «A» for «ana». Whole characters: an emoji is not cut in half. */
fun initial(name: String): String = name.trim().let { if (it.isEmpty()) "?" else String(Character.toChars(it.codePointAt(0))).uppercase(SPANISH) }

/** As people count it, which is how the contract limits it. */
fun String.cut(most: Int): String = if (codePointCount(0, length) <= most) this else substring(0, offsetByCodePoints(0, most))
fun String.points(): Int = codePointCount(0, length)

val byName: Comparator<String> = Collator.getInstance(SPANISH).let { collator -> Comparator { a, b -> collator.compare(a, b) } }

// --- Choosing a day ---------------------------------------------------------------------------------------

/** The next day on which the clock shows that hour, for whoever does not choose one. */
fun Clock.nextDate(time: String): LocalDate = LocalTimes.next(LocalTime.parse(time), now, zone).toLocalDate()

/** The first day that counts, if it repeats. */
fun firstOf(weekdays: Set<Int>, from: LocalDate): LocalDate = if (weekdays.isEmpty()) from else (0L..6L).map(from::plusDays).first { it.dayOfWeek.value in weekdays }

/** When it would ring for the first time. */
fun Clock.nextRing(time: String, weekdays: Set<Int>, date: String? = null): Long {
    val first = date?.let(::dateOf)
    if (weekdays.isEmpty()) return LocalTimes.instant((first ?: nextDate(time)).atTime(LocalTime.parse(time)), zone)
    return LocalTimes.instant(LocalTimes.repeats(Repeat(weekdays, maxOf(first ?: today, today).toString()), LocalTime.parse(time), now, zone).first(), zone)
}

fun inSchedule(minute: Int, startMin: Int, endMin: Int) = Permissions.inSchedule(minute, startMin, endMin)
fun Clock.daysSince(at: Long): Long = (now - at) / DAY

private val DATE = DateTimeFormatter.ISO_LOCAL_DATE
fun dateOf(text: String): LocalDate = LocalDate.parse(text, DATE)
