package app.ringawake.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.ringawake.Act
import app.ringawake.Do
import app.ringawake.Route
import app.ringawake.core.DAY
import app.ringawake.core.Insistence
import app.ringawake.core.MINUTE
import app.ringawake.core.SECOND
import app.ringawake.core.Style
import app.ringawake.logic.Expectation
import app.ringawake.logic.Form
import app.ringawake.logic.Limits
import app.ringawake.logic.Look
import app.ringawake.logic.ME
import app.ringawake.logic.STALE_NOTE
import app.ringawake.logic.World
import app.ringawake.logic.dayOf
import app.ringawake.logic.expectText
import app.ringawake.logic.expectationsOf
import app.ringawake.logic.lookOf
import app.ringawake.logic.obstacle
import app.ringawake.logic.ringsText
import app.ringawake.logic.saveText
import app.ringawake.logic.soundLine
import app.ringawake.logic.toneText
import app.ringawake.logic.wakeable
import app.ringawake.logic.weekdays
import app.ringawake.ring.Tone
import app.ringawake.ui.Ask
import app.ringawake.ui.Avatar
import app.ringawake.ui.Avatars
import app.ringawake.ui.Btn
import app.ringawake.ui.Card
import app.ringawake.ui.Chip
import app.ringawake.ui.Days
import app.ringawake.ui.Detail
import app.ringawake.ui.Divider
import app.ringawake.ui.Field
import app.ringawake.ui.Heading
import app.ringawake.ui.IconBtn
import app.ringawake.ui.Icons
import app.ringawake.ui.Item
import app.ringawake.ui.Kind
import app.ringawake.ui.Loading
import app.ringawake.ui.Note
import app.ringawake.ui.Options
import app.ringawake.ui.Problem
import app.ringawake.ui.Rows
import app.ringawake.ui.Stepper
import app.ringawake.ui.SwitchItem
import app.ringawake.ui.TextBtn
import app.ringawake.ui.TimeWheel
import app.ringawake.ui.Txt
import app.ringawake.ui.Type
import app.ringawake.ui.palette
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** One's own, for friends, or for both at once. */
@Composable
fun FormScreen(world: World, act: Act) {
    val form = world.form ?: return Detail("Alarma", act, close = true) { Loading("Abriendo") }
    var leaving by rememberSaveable { mutableStateOf(false) }
    val outgoing = form.outgoing
    val obstacle = world.obstacle(form)
    val title = when {
        outgoing != null -> "Alarma para ${world.nameOf(outgoing.to)}"
        form.own != null -> "Editar alarma"
        else -> "Nueva alarma"
    }
    Detail(
        title, act, close = true,
        action = { form.own?.let { IconBtn(Icons.Trash2, "Borrar la alarma", { leaving = true }, color = palette.bad) } },
        bottom = {
            if (obstacle != null) Note(obstacle, Look.WARN, loud = true)
            Problem(world.problem)
            Btn(world.saveText(form), { act(Do.SaveForm) }, Modifier.fillMaxWidth(), enabled = obstacle == null, busy = world.busy)
        },
    ) {
        fun change(new: Form) = act(Do.Change(new.copy(refused = emptyMap())))
        TimeWheel(form.time, world.clock.hours24, { change(form.copy(time = it)) })
        if (form.me && obstacle == null) Txt(world.ringsText(form), Modifier.fillMaxWidth(), Type.small, palette.ink2, TextAlign.Center)
        val friends = wakeable(world.account.friends, world::nameOf)
        if (!form.editing && world.signedIn && friends.isNotEmpty()) ForWhom(world, form, friends.map { it.person }, ::change)
        When(world, form, ::change)
        if (form.friends.isNotEmpty()) ToFriends(world, form, ::change)
        if (form.me) Mine(world, form, act, ::change)
    }
    val own = form.own
    if (leaving && own != null) Ask(
        "¿Borrar esta alarma?", { leaving = false }, "Podrás deshacerlo durante unos segundos.", yes = "Borrar", danger = true, onYes = { act(Do.Delete(own)) },
    )
}

@Composable
private fun ForWhom(world: World, form: Form, friends: List<String>, change: (Form) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Heading("Para quién")
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip("Yo", form.me, { change(form.copy(me = !form.me)) }, { Avatar("Yo", ME, 30.dp) })
        for (person in friends) {
            val on = person in form.friends
            Chip(world.nameOf(person), on, { change(form.copy(friends = if (on) form.friends - person else form.friends + person)) }, { Avatar(world.nameOf(person), world.colors[person] ?: 0, 30.dp) })
        }
        for (group in world.book.groups) {
            val people = group.people.filter { it in friends }
            if (people.isEmpty()) continue
            val on = form.friends.containsAll(people)
            Chip(
                group.name, on, { change(form.copy(friends = if (on) form.friends - people.toSet() else (form.friends + people).distinct())) },
                { Avatars(people.map { world.nameOf(it) to (world.colors[it] ?: 0) }, 26.dp, palette.raised) },
            )
        }
    }
}

@Composable
private fun When(world: World, form: Form, change: (Form) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    val day = world.dayOf(form)
    // An accepted one that repeats is replaced, not edited; whoever has it may not get days that they did not accept.
    val fixed = form.outgoing != null && form.outgoing.repeat == null
    if (!fixed) {
        Heading("Repetir") { Txt(if (form.weekdays.isEmpty()) "Una vez" else weekdays(form.weekdays), style = Type.small, color = palette.ink2) }
        Days(form.weekdays, { change(form.copy(weekdays = it, date = if (it.isEmpty()) form.date else null)) })
    }
    if (form.weekdays.isEmpty()) Card {
        Item(world.clock.day(day), if (form.date == null) "La próxima vez que llegue esa hora" else "Solo ese día", icon = Icons.Calendar, opens = true, onClickLabel = "Elegir el día") { choosing = true }
        if (form.date != null && form.outgoing == null) {
            Divider()
            TextBtn("Quitar la fecha", { change(form.copy(date = null)) }, Modifier.padding(horizontal = 8.dp))
        }
    }
    if (choosing) ChooseDay(day, world.clock.today, { choosing = false }) { change(form.copy(date = it.toString())) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChooseDay(day: LocalDate, today: LocalDate, onClose: () -> Unit, onChoose: (LocalDate) -> Unit) {
    // The calendar works with midnights in UTC.
    fun millis(date: LocalDate) = date.toEpochDay() * DAY
    val state = rememberDatePickerState(
        initialSelectedDateMillis = millis(day), yearRange = today.year..today.plusDays(Limits.DAYS_AHEAD).year,
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis in millis(today)..millis(today.plusDays(Limits.DAYS_AHEAD))
        },
    )
    val colors = DatePickerDefaults.colors(containerColor = palette.card)
    DatePickerDialog(
        onClose, colors = colors,
        confirmButton = {
            TextBtn("Elegir", { state.selectedDateMillis?.let { onChoose(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }; onClose() }, enabled = state.selectedDateMillis != null)
        },
        dismissButton = { TextBtn("Cancelar", onClose) },
    ) { DatePicker(state, colors = colors) }
}

/** What each one will see and what can be expected of it, before sending. */
@Composable
private fun ToFriends(world: World, form: Form, change: (Form) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Heading("Qué pasará")
    Rows(form.friends) { person ->
        val terms = world.termsOf(person)
        val refused = form.refused[person]
        val expected = world.expectationsOf(form, person)
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Avatar(world.nameOf(person), world.colors[person] ?: 0)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Txt(world.nameOf(person), style = Type.strong)
                if (refused != null) Txt("No se creó. $refused", style = Type.small, color = palette.bad)
                else for (one in expected) Txt(expectText(one, terms?.let(world::range).orEmpty(), world.clock), style = Type.small, color = palette.of(lookOf(one)))
            }
        }
    }
    if (form.weekdays.isNotEmpty()) Note(STALE_NOTE)
    Txt("La hora es la del celular de cada persona, aunque esté en otro país.", Modifier.padding(horizontal = 4.dp), Type.small, palette.ink2)
    val takes = form.friends.any { world.termsOf(it)?.allowText != false }
    if (takes) {
        Field(
            if (form.friends.size == 1) "Mensaje para ${world.nameOf(form.friends[0])}" else "Mensaje", form.text, { change(form.copy(text = it, keepsText = false)) },
            hint = if (form.keepsText) "Tiene un mensaje tuyo. Escribe otro para cambiarlo" else "Opcional", most = Limits.TEXT, lines = 2,
            note = "Se ve al desbloquear el celular, no antes.",
        )
        if (form.keepsText) TextBtn("Quitar el mensaje que tiene", { change(form.copy(keepsText = false, text = "")) })
    }
    if (form.friends.any { Expectation.Rings in world.expectationsOf(form, it) }) Note("Para algo importante, que se ponga también su propia alarma: su celular podría estar apagado.")
}

@Composable
private fun Mine(world: World, form: Form, act: Act, change: (Form) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    if (form.friends.isNotEmpty()) Heading("La tuya")
    Field("Nombre", form.name, { change(form.copy(name = it)) }, hint = "Opcional", most = Limits.NAME)
    Card {
        Item(toneText(form.style), soundLine(form.style), icon = Icons.Volume2, opens = true, onClickLabel = "Cambiar el sonido") { act(Do.Go(Route.Sound(Route.Sound.Of.FORM))) }
        Divider()
        val asks = form.insistence.checks > 0
        SwitchItem(
            "Comprobar que me levanté", asks, { change(form.copy(insistence = form.insistence.copy(checks = if (it) Insistence().checks else 0))) },
            "A los ${form.insistence.checkAfterMs / MINUTE} minutos de apagarla, pregunta si ya despertaste", Icons.ShieldCheck,
        )
        Divider()
        val snooze = (form.insistence.snoozeMs / MINUTE).toInt()
        SwitchItem(
            "Posponer", snooze > 0, { change(form.copy(insistence = form.insistence.copy(snoozeMs = if (it) Insistence.OWN.snoozeMs else 0))) },
            if (snooze > 0) "$snooze minutos cada vez" else "Sin botón para posponer", Icons.Moon,
        )
    }
}

/** Tone, volume and insistence: of an alarm, of the new ones, or of those of friends on this phone. */
@Composable
fun SoundScreen(world: World, of: Route.Sound.Of, act: Act) {
    val (style, insistence) = when (of) {
        Route.Sound.Of.FORM -> (world.form ?: return).let { it.style to it.insistence }
        Route.Sound.Of.MINE -> world.taste.style to world.taste.insistence
        Route.Sound.Of.FRIENDS -> world.friendRings
    }
    val friends = of == Route.Sound.Of.FRIENDS
    fun set(newStyle: Style = style, newInsistence: Insistence = insistence) = act(Do.SetSound(of, newStyle, newInsistence))
    val title = when (of) {
        Route.Sound.Of.FORM -> "Sonido"
        Route.Sound.Of.MINE -> "Mis alarmas nuevas"
        Route.Sound.Of.FRIENDS -> "Alarmas de amigos"
    }
    LaunchedEffect(style.tone) { act(Do.TryTone(style.tone)) }
    Detail(title, act) {
        if (friends) Txt("Así suenan en este celular todas las que te pongan. Tus amigos no lo ven ni lo cambian.", Modifier.padding(horizontal = 4.dp), color = palette.ink2)
        val sampling = world.sampling
        Heading("Tono") {
            val key = style.tone ?: Tone.CLASSIC.key
            if (sampling != null) TextBtn("Detener", { act(Do.Sample(null)) }) else TextBtn("Escuchar", { act(Do.Sample(style.copy(tone = key))) })
        }
        val own = Tone.entries.map { Triple<String?, String, String?>(it.key, it.label, null) }
        val chosen = if (style.tone == null) Tone.CLASSIC.key else style.tone
        val other = if (Tone.of(style.tone) == null) listOf(Triple(style.tone, "Tono del celular", if (world.lostTone == style.tone) "Ya no se puede leer: sonaría «Clásico». Elige otro." else "Si falta, suena «Clásico»")) else emptyList()
        Options(own + other, chosen, { set(style.copy(tone = it)); act(Do.Sample(style.copy(tone = it))) })
        Btn("Elegir un tono del celular", { act(Do.PickTone) }, Modifier.fillMaxWidth(), Kind.PLAIN, Icons.Music)

        Heading("Volumen y vibración")
        Card {
            // Never silent: an alarm that nobody hears is a failure that nobody sees.
            Stepper("Volumen", style.volume / 10, 2..10, { set(style.copy(volume = it * 10)) }, "Del volumen de alarma del celular", "${style.volume} %")
            Divider()
            SwitchItem("Vibrar", style.vibrate, { set(style.copy(vibrate = it)) }, icon = Icons.Vibrate)
        }
        Heading("Subir poco a poco")
        Options(RAMPS, RAMPS.map { it.first }.minBy { kotlin.math.abs(it - style.rampMs) }, { set(style.copy(rampMs = it)) })

        Heading("Si nadie la apaga")
        Card {
            Stepper("Rondas", insistence.rounds, 1..5, { set(newInsistence = insistence.copy(rounds = it)) }, "Veces que vuelve a sonar")
            Divider()
            Stepper("Cada ronda", (insistence.roundMs / MINUTE).toInt(), 1..5, { set(newInsistence = insistence.copy(roundMs = it * MINUTE)) }, "Con ${insistence.pauseMs / MINUTE} min de pausa", "${insistence.roundMs / MINUTE} min")
        }
        if (!friends) {
            Heading("Posponer")
            Options(SNOOZES, SNOOZES.map { it.first }.minBy { kotlin.math.abs(it - insistence.snoozeMs) }, { set(newInsistence = insistence.copy(snoozeMs = it)) })
        }
        Heading("Después de apagarla")
        Options(CHECKS, insistence.checks.coerceIn(0, 2), { set(newInsistence = insistence.copy(checks = it)) })
        if (friends) Note("Las de amigos no se pueden posponer.")
    }
}

private val RAMPS = listOf<Triple<Long, String, String?>>(
    Triple(0, "Desde el principio", null), Triple(8 * SECOND, "En 8 segundos", null), Triple(30 * SECOND, "En 30 segundos", null), Triple(MINUTE, "En 1 minuto", null),
)
private val SNOOZES = listOf<Triple<Long, String, String?>>(
    Triple(0, "Sin posponer", null), Triple(5 * MINUTE, "5 minutos", null), Triple(10 * MINUTE, "10 minutos", null), Triple(15 * MINUTE, "15 minutos", null),
)
private val CHECKS = listOf<Triple<Int, String, String?>>(
    Triple(0, "No preguntar", null), Triple(1, "Preguntar una vez", "Si no respondes en 1 minuto, vuelve a sonar"), Triple(2, "Preguntar dos veces", "Más seguro si te vuelves a dormir"),
)

@Composable
fun NapScreen(world: World, act: Act) {
    var minutes by rememberSaveable { mutableStateOf(20) }
    Detail("Siesta", act, close = true, bottom = { Btn("Empezar", { act(Do.Nap(minutes)) }, Modifier.fillMaxWidth()) }) {
        Txt("Sonará a las ${world.clock.time(world.now + minutes * MINUTE)}, con el tono de tus alarmas nuevas.", Modifier.padding(horizontal = 4.dp), color = palette.ink2)
        Options(NAPS.map { Triple(it, "$it minutos", null) }, minutes, { minutes = it })
        Card { Stepper("Otro tiempo", minutes, 1..180, { minutes = it }, shown = "$minutes min") }
    }
}

private val NAPS = listOf(10, 20, 30, 45, 60, 90)
