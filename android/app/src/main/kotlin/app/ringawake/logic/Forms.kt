package app.ringawake.logic

import app.ringawake.core.LocalTimes
import java.time.LocalDate
import java.time.LocalTime

/** The day of the first time: the chosen one, or the next one on which that hour comes. */
fun World.dayOf(form: Form): LocalDate = firstOf(form.weekdays, form.date?.let(::dateOf) ?: clock.nextDate(form.time))

/** Why it cannot be saved as it is, or null. What the server decides is not here: that can always be tried. */
fun World.obstacle(form: Form): String? {
    val day = dayOf(form)
    return when {
        !form.me && form.friends.isEmpty() -> "Elige para quién es."
        // One that repeats and whose first day already passed goes on with the next one.
        LocalTimes.instant(day.atTime(LocalTime.parse(form.time)), clock.zone) <= now && (form.weekdays.isEmpty() || form.friends.isNotEmpty()) -> "Ese día y hora ya pasaron. Elige otro día."
        else -> null
    }
}

fun World.saveText(form: Form): String {
    val names = form.friends.map(::nameOf)
    return when {
        form.editing -> "Guardar cambios"
        names.isEmpty() -> "Guardar"
        form.me && names.size == 1 -> "Guardar para los dos"
        form.me -> "Guardar para todos"
        form.weekdays.isNotEmpty() || form.friends.all { canWake(termsOf(it)) == CanWake.ASK } -> if (names.size == 1) "Proponer a ${names[0]}" else "Proponer a ${names.size} amigos"
        else -> if (names.size == 1) "Enviar a ${names[0]}" else "Enviar a ${names.size} amigos"
    }
}

/** «Suena mañana a las 06:30, en 7 h 42 min». Only of one's own. */
fun World.ringsText(form: Form): String {
    val at = clock.nextRing(form.time, form.weekdays, form.date)
    return "Sonará ${clock.moment(at)}, en ${span(at - now)}"
}

/** What happens with each friend, with what can already be known. The first one is always whether it rings by itself. */
fun World.expectationsOf(form: Form, person: String): List<Expectation> = expect(
    termsOf(person), dayOf(form), form.time, form.weekdays, form.text.isNotBlank() || form.keepsText,
    account.outgoing.filter { it.to == person && it.alarm != form.outgoing?.alarm }, clock,
)

/** «Saltar solo mañana», with the day that is going to be skipped. */
fun World.skipText(at: Long): String = "Saltar solo ${clock.on(at)}"
