package app.ringawake.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.ringawake.Act
import app.ringawake.Do
import app.ringawake.Route
import app.ringawake.logic.CanWake
import app.ringawake.logic.Limits
import app.ringawake.logic.Look
import app.ringawake.logic.Progress
import app.ringawake.logic.STALE_NOTE
import app.ringawake.logic.World
import app.ringawake.logic.asksToCall
import app.ringawake.logic.canCancel
import app.ringawake.logic.canEdit
import app.ringawake.logic.canWake
import app.ringawake.logic.count
import app.ringawake.logic.dateOf
import app.ringawake.logic.detailText
import app.ringawake.logic.isNow
import app.ringawake.logic.list
import app.ringawake.logic.lookOf
import app.ringawake.logic.probablyOutside
import app.ringawake.logic.small
import app.ringawake.logic.stateText
import app.ringawake.logic.stepText
import app.ringawake.logic.stepsOf
import app.ringawake.logic.wakingNow
import app.ringawake.logic.weekdays
import app.ringawake.sync.AlarmState
import app.ringawake.sync.Outgoing
import app.ringawake.ui.Ask
import app.ringawake.ui.Avatar
import app.ringawake.ui.Btn
import app.ringawake.ui.Card
import app.ringawake.ui.Detail
import app.ringawake.ui.Empty
import app.ringawake.ui.Field
import app.ringawake.ui.Halo
import app.ringawake.ui.Heading
import app.ringawake.ui.Icons
import app.ringawake.ui.Item
import app.ringawake.ui.Kind
import app.ringawake.ui.Loading
import app.ringawake.ui.Note
import app.ringawake.ui.Problem
import app.ringawake.ui.Rows
import app.ringawake.ui.Sides
import app.ringawake.ui.TextBtn
import app.ringawake.ui.Txt
import app.ringawake.ui.Type
import app.ringawake.ui.palette

/** Before making noise in somebody's room: who, with which words and what can be expected. */
@Composable
fun WakeScreen(world: World, people: List<String>, act: Act) {
    var text by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(people) { act(Do.LookAt(people)) }
    val (can, cannot) = people.partition { canWake(world.termsOf(it)) == CanWake.NOW }
    val waking = world.waking
    val title = if (can.size == 1) "Despertar a ${world.nameOf(can[0])}" else "Despertar ahora"
    Detail(title, act, close = true, bottom = {
        if (waking.problem != null) Note(waking.problem, if (waking.maybeSent) Look.WARN else Look.BAD, loud = true)
        if (can.isNotEmpty()) Btn(
            when {
                waking.maybeSent -> "Volver a intentar"
                can.size == 1 -> "Despertar a ${world.nameOf(can[0])}"
                else -> "Despertar a los ${can.size}"
            },
            { act(Do.WakeNow(can, text.trim())) }, Modifier.fillMaxWidth(), icon = Icons.Zap, busy = world.busy,
        )
    }) {
        if (can.isEmpty()) return@Detail Empty(Icons.Ban, "No se puede despertar al momento", "${list(cannot.map(world::nameOf))} tiene que aceptar cada alarma. Puedes proponerle una hora.") {
            Btn("Proponer una alarma", { act(Do.NewAlarm(cannot)) })
        }
        if (can.size == 1) Halo(world.nameOf(can[0]), world.colors[can[0]] ?: 0, Look.ACCENT, false, Modifier.align(Alignment.CenterHorizontally))
        Txt(
            if (can.size == 1) "Suena aunque su celular esté en silencio. Puede tardar unos segundos en llegar." else "Suena aunque sus celulares estén en silencio. Puede tardar unos segundos en llegar.",
            Modifier.fillMaxWidth(), Type.lead, palette.ink2, TextAlign.Center,
        )
        Rows(can) { person ->
            val terms = world.termsOf(person)
            val card = world.cards[person]
            val refused = waking.refused[person]
            val going = wakingNow(world.account.outgoing, person)
            val name = world.nameOf(person)
            val outside = terms != null && world.clock.probablyOutside(terms)
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(name, world.colors[person] ?: 0)
                Column(Modifier.weight(1f)) {
                    Txt(name, style = Type.strong)
                    if (terms != null && outside && refused == null && going == null) Txt("Fuera de su horario, ${world.range(terms)}. Si está en tu misma zona, se rechazará.", style = Type.small, color = palette.warn)
                    when {
                        refused != null -> Txt("No se envió. $refused", style = Type.small, color = palette.bad)
                        going != null -> Txt("Ya hay un aviso en curso: ${stateText(going).small()}", style = Type.small, color = palette.warn)
                        person !in world.cards -> Txt("Consultando su celular", style = Type.small, color = palette.ink2)
                        card == null -> Txt("No se pudo consultar su celular. Puedes intentarlo igual.", style = Type.small, color = palette.warn)
                        else -> {
                            if (!outside || !card.ready) Txt(if (card.ready) "Listo" else "Su celular no ha dado señal hace poco. Puede que no llegue.", style = Type.small, color = if (card.ready) palette.ok else palette.warn)
                            Txt(if (card.nowLeft == 0) "Ya usaste los intentos de hoy." else "Te ${if (card.nowLeft == 1) "queda" else "quedan"} ${count(card.nowLeft, "intento", "intentos")} hoy.", style = Type.small, color = palette.ink2)
                        }
                    }
                }
                if (going != null) TextBtn("Ver", { act(Do.Go(Route.Track(going.alarm))) })
            }
        }
        if (cannot.isNotEmpty()) Note("${list(cannot.map(world::nameOf))} no entra: no permite que le despierten al momento.")
        if (can.any { world.termsOf(it)?.allowText == true }) Field("Mensaje", text, { text = it }, hint = "Opcional", most = Limits.TEXT, lines = 2, note = "Lo verá al desbloquear el celular.")
        else Txt("No recibe mensajes.", Modifier.padding(horizontal = 4.dp), Type.small, palette.ink2)
        Note("Para algo importante, que ponga también su propia alarma.")
    }
}

/** What is known of an alarm that I set. The state is what their phone confirmed, and it is followed live. */
@Composable
fun TrackScreen(world: World, id: String, act: Act) {
    val alarm = world.outgoing(id) ?: return Detail("Alarma", act) {
        if (world.account.syncedAt == null) Loading("Buscando la alarma") else Empty(Icons.History, "Esta alarma ya no está en la lista", "Los resultados se ocultan 2 horas después de terminar.")
    }
    var cancelling by rememberSaveable { mutableStateOf(false) }
    val name = world.nameOf(alarm.to)
    val call = asksToCall(alarm.state)
    Detail(if (alarm.isNow) "Despertar a $name" else "Alarma para $name", act, bottom = {
        Problem(world.problem)
        val can = alarm.canCancel(world.now)
        val busy = alarm.alarm in world.cancelling
        val phone: @Composable (Modifier) -> Unit = { Btn("Llamar", { act(Do.Call(alarm.to)) }, it, if (call) Kind.MAIN else Kind.PLAIN, Icons.Phone) }
        if (can) Sides({ Btn("Cancelar", { cancelling = true }, it, Kind.PLAIN, busy = busy) }, phone) else phone(Modifier.fillMaxWidth())
    }) {
        StaleNote(world)
        Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Halo(name, world.colors[alarm.to] ?: 0, lookOf(alarm.state), alarm.state == AlarmState.RINGING && world.online)
            // Announced alone when it changes: it is what one is waiting for.
            Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Txt(stateText(alarm), Modifier.semantics { heading() }, Type.title, align = TextAlign.Center)
                Txt(detailText(alarm, world.clock), color = palette.ink2, align = TextAlign.Center)
            }
        }
        if (!alarm.isNow) When(world, alarm)
        val steps = if (alarm.repeat == null) stepsOf(alarm.state) else null
        if (steps != null) Card { Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) { steps.forEachIndexed { i, (step, progress) -> StepRow(stepText(step, progress), progress, i == steps.lastIndex) } } }
        if (alarm.hasText) {
            val text = alarm.text
            Card { Item(text?.let { "«$it»" } ?: "Lleva un mensaje", if (text == null) "Solo se puede leer en su celular" else "Lo verá al desbloquear", icon = Icons.MessageSquare) }
        }
        if (alarm.repeat != null) Note(STALE_NOTE)
        if (alarm.canEdit(world.now)) Btn("Editar", { act(Do.EditSent(alarm.alarm)) }, Modifier.fillMaxWidth(), Kind.PLAIN, Icons.Pencil)
        else if (alarm.repeat != null && alarm.canCancel(world.now)) Txt("Para cambiarla, cancélala y crea otra: ya la aceptó como está.", Modifier.padding(horizontal = 4.dp), Type.small, palette.ink2)
        if (alarm.isNow && alarm.state.finished && canWake(world.termsOf(alarm.to)) == CanWake.NOW) Btn("Despertar otra vez", { act(Do.Go(Route.Wake(listOf(alarm.to)))) }, Modifier.fillMaxWidth(), Kind.PLAIN, Icons.RotateCcw)
    }
    if (cancelling) CancelAsk(listOf(alarm), { cancelling = false }, act)
}

/** Offline, what is on the screen is a photograph, and it says of when. */
@Composable
private fun StaleNote(world: World) {
    val synced = world.account.syncedAt
    if (!world.online) Note(if (synced == null) "No se puede saber cómo va." else "Esto es lo último que se supo, ${world.clock.moment(synced)}.", Look.WARN, title = "Sin conexión", loud = true)
}

@Composable
private fun CancelAsk(alarms: List<Outgoing>, onClose: () -> Unit, act: Act) = Ask(
    if (alarms.size == 1) "¿Cancelar esta alarma?" else "¿Cancelar todas?", onClose, "Hasta que su celular lo confirme, todavía puede sonar.", "Sí, cancelar", "No", danger = true, onYes = { act(Do.Cancel(alarms.map { it.alarm })) },
)

@Composable
private fun When(world: World, alarm: Outgoing) = Card {
    val clock = world.clock
    val theirs = alarm.localTime?.let(clock::time) ?: clock.time(alarm.at)
    val mine = clock.time(alarm.at)
    val repeat = alarm.repeat
    val day = if (repeat != null) weekdays(repeat.weekdays) else alarm.date?.let { clock.day(dateOf(it)) } ?: clock.day(alarm.at)
    Item(
        "$day, $theirs", listOfNotNull("Hora de su celular", "$mine en tu zona".takeIf { mine != theirs && repeat == null }, repeat?.let { "termina ${clock.on(it.until)}" }).joinToString(", "),
        icon = if (repeat != null) Icons.Repeat else Icons.Clock,
    )
}

@Composable
private fun ColumnScope.StepRow(text: String, progress: Progress, last: Boolean) {
    val colors = palette
    val on = progress != Progress.PENDING
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min).semantics(mergeDescendants = true) {
            stateDescription = when (progress) { Progress.DONE -> "Hecho"; Progress.CURRENT -> "Ahora"; Progress.PENDING -> "Todavía no" }
        },
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(Modifier.width(22.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(22.dp).clip(CircleShape).background(if (on) colors.accent else Color.Transparent).border(2.dp, if (on) colors.accent else colors.edge, CircleShape), contentAlignment = Alignment.Center) {
                if (progress == Progress.CURRENT) Box(Modifier.size(8.dp).clip(CircleShape).background(colors.onAccent))
            }
            if (!last) Box(Modifier.width(2.dp).weight(1f).background(if (progress == Progress.DONE) colors.accent else colors.edge))
        }
        Txt(text, Modifier.padding(bottom = if (last) 0.dp else 20.dp), if (progress == Progress.CURRENT) Type.strong else Type.body, if (on) colors.ink else colors.ink2)
    }
}

/** The same one for several: each has its own state. */
@Composable
fun TrackGroupScreen(world: World, group: String, act: Act) {
    val alarms = world.account.outgoing.filter { it.group == group }
    var cancelling by rememberSaveable { mutableStateOf(false) }
    if (alarms.isEmpty()) return Detail("Alarmas", act) { Empty(Icons.History, "Estas alarmas ya no están en la lista", "Los resultados se ocultan 2 horas después de terminar.") }
    val can = alarms.filter { it.canCancel(world.now) }
    val first = alarms.first()
    Detail(if (first.isNow) "Despertar a ${alarms.size}" else "Alarma para ${alarms.size}", act, bottom = {
        Problem(world.problem)
        if (can.isNotEmpty()) Btn(if (can.size == alarms.size) "Cancelar todas" else "Cancelar las que faltan", { cancelling = true }, Modifier.fillMaxWidth(), Kind.PLAIN, busy = can.any { it.alarm in world.cancelling })
    }) {
        StaleNote(world)
        if (!first.isNow) When(world, first)
        Heading("Cómo va cada persona")
        Rows(alarms) { alarm ->
            val name = world.nameOf(alarm.to)
            Item(
                name, stateText(alarm), leading = { Avatar(name, world.colors[alarm.to] ?: 0) }, textColor = palette.of(lookOf(alarm.state)), opens = !asksToCall(alarm.state),
                trailing = if (asksToCall(alarm.state)) ({ Btn("Llamar", { act(Do.Call(alarm.to)) }, small = true, icon = Icons.Phone) }) else null,
            ) { act(Do.Go(Route.Track(alarm.alarm))) }
        }
        if (first.repeat != null) Note(STALE_NOTE)
    }
    if (cancelling) CancelAsk(can, { cancelling = false }, act)
}
