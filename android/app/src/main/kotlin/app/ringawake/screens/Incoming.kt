package app.ringawake.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.ringawake.Act
import app.ringawake.Do
import app.ringawake.Route
import app.ringawake.logic.Look
import app.ringawake.logic.ME
import app.ringawake.logic.Past
import app.ringawake.logic.World
import app.ringawake.logic.aboutFriend
import app.ringawake.logic.lineOf
import app.ringawake.logic.noticeText
import app.ringawake.logic.past
import app.ringawake.logic.pauseText
import app.ringawake.logic.pausedUntil
import app.ringawake.logic.sectionsOf
import app.ringawake.logic.skipText
import app.ringawake.logic.skippedDay
import app.ringawake.logic.small
import app.ringawake.logic.span
import app.ringawake.logic.whoOf
import app.ringawake.ui.Ask
import app.ringawake.ui.Avatar
import app.ringawake.ui.Btn
import app.ringawake.ui.Card
import app.ringawake.ui.Detail
import app.ringawake.ui.Divider
import app.ringawake.ui.Empty
import app.ringawake.ui.Heading
import app.ringawake.ui.Icons
import app.ringawake.ui.Item
import app.ringawake.ui.Kind
import app.ringawake.ui.Loading
import app.ringawake.ui.Note
import app.ringawake.ui.Pill
import app.ringawake.ui.Problem
import app.ringawake.ui.Rows
import app.ringawake.ui.Segments
import app.ringawake.ui.Sides
import app.ringawake.ui.Tab
import app.ringawake.ui.TextBtn
import app.ringawake.ui.Txt
import app.ringawake.ui.Type
import app.ringawake.ui.palette

/** One that a friend set for this phone. */
@Composable
fun IncomingScreen(world: World, id: String, act: Act) {
    val alarm = world.account.incoming.firstOrNull { it.id == id }
        ?: return Detail("Alarma", act) { Empty(Icons.AlarmClock, "Esta alarma ya no está", "Ya sonó, venció o la quitaron.") }
    var declining by rememberSaveable { mutableStateOf(false) }
    val who = world.whoOf(alarm)
    val repeats = alarm.weekdays != null
    val skipped = world.skippedDay(alarm)
    val paused = alarm.from?.let(world::pausedUntil) ?: 0
    Detail(if (alarm.asks) "Te proponen una alarma" else "Alarma de $who", act, bottom = {
        Problem(world.problem)
        if (alarm.asks && !world.screenLock) Note("Para aceptarla, este celular necesita un bloqueo de pantalla.", Look.WARN) { TextBtn("Activarlo", { act(Do.OpenLockSettings) }) }
        if (alarm.asks) Sides({ Btn("Rechazar", { declining = true }, it, Kind.DANGER) }) { Btn("Aceptar", { act(Do.Accept(id)) }, it, icon = Icons.FingerprintPattern, busy = world.busy, enabled = world.screenLock) }
        else Btn("Quitar", { declining = true }, Modifier.fillMaxWidth(), Kind.DANGER)
    }) {
        OfflineNote(world)
        Card { Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.semantics(mergeDescendants = true) {}) {
                Txt(world.lineOf(alarm), color = palette.ink2)
                Txt(world.clock.time(alarm.at), Modifier.padding(vertical = 4.dp), Type.hourHuge)
            }
            if (alarm.asks) Pill("No suena hasta que la aceptes", Look.WARN) else if (alarm.at > world.now) Pill("en ${span(alarm.at - world.now)}", Look.ACCENT)
        } }
        Card {
            Item(who, if (alarm.from == null) "La creaste desde la web" else "Quien la puso", leading = { Avatar(who, alarm.from?.let(world.colors::get) ?: ME) }, opens = alarm.from != null, onClick = alarm.from?.let { { act(Do.Go(Route.Person(it))) } })
            if (alarm.text != null) {
                Divider()
                Item("«${alarm.text}»", "Su mensaje", icon = Icons.MessageSquare)
            }
        }
        if (paused > alarm.at) Note("${world.pauseText(paused)}: mientras dure, esta alarma no sonará.", Look.WARN)
        if (!alarm.asks && repeats) {
            if (skipped != null) Note("No sonará ${skipped.small()}. Las demás siguen igual.", Look.WARN) { TextBtn("Volver a activar", { act(Do.UnskipFriend(id)) }, enabled = !world.busy) }
            else {
                Btn(world.skipText(alarm.at), { act(Do.SkipFriend(id)) }, Modifier.fillMaxWidth(), Kind.PLAIN, Icons.SkipForward)
                Txt("No se le avisa a quien la puso. Volver a activarla pide tu huella.", Modifier.padding(horizontal = 4.dp), Type.small, palette.ink2)
            }
        }
        if (alarm.asks && repeats) Note("Se repite durante 30 días como máximo. Puedes quitarla cuando quieras.")
        if (!world.account.ringsHere) Note("Sonará en otro celular de tu cuenta, no en este.", Look.WARN)
    }
    if (declining) Ask(
        if (alarm.asks) "¿Rechazar esta alarma?" else "¿Quitar esta alarma?", { declining = false },
        "Se aplica al momento en este celular." + if (repeats) " Se quitan todos los días que faltan, y quien la puso puede tardar unas horas en verlo." else " Quien la puso verá «No disponible ahora».",
        if (alarm.asks) "Rechazar" else "Quitar", danger = true, onYes = { act(Do.Decline(id)) },
    )
}

private enum class Side { HERE, SENT }

/** 30 days of what rang here, which never leaves this phone, and the last results of what I sent. */
@Composable
fun ActivityTab(world: World, act: Act) = Tab("Actividad") {
    var side by rememberSaveable { mutableStateOf(Side.HERE) }
    if (world.signedIn) Segments(listOf(Side.HERE to "En mi celular", Side.SENT to "Las que envié"), side, { side = it })
    if (side == Side.SENT && world.signedIn) return@Tab SentOnes(world, act)
    if (world.owns == null) return@Tab Loading("Leyendo el registro")
    val days = world.past()
    if (days.isEmpty()) return@Tab Empty(Icons.History, "Todavía no hay nada", "Aquí verás qué pasó con cada alarma de este celular: si sonó a su hora, si la apagaste o por qué no sonó.")
    for ((day, list) in days) {
        Heading(world.clock.day(day))
        Rows(list) { PastRow(world, it, act) }
    }
    Txt("El registro guarda 30 días y está solo en este celular.", Modifier.padding(horizontal = 4.dp), Type.small, palette.ink2)
}

@Composable
private fun PastRow(world: World, past: Past, act: Act) {
    val open = when {
        past.missed -> ({ act(Do.Go(Route.Checkup)) })
        past.sender != null && world.friend(past.sender) != null -> ({ act(Do.Go(Route.Person(past.sender))) })
        else -> null
    }
    Item(
        past.title, past.text, icon = if (past.missed) Icons.TriangleAlert else Icons.AlarmClock, textColor = if (past.missed) palette.bad else palette.ink2, opens = open != null,
        leading = if (past.sender != null && !past.missed) ({ Avatar(world.nameOf(past.sender), world.colors[past.sender] ?: 0) }) else null, onClick = open, onClickLabel = if (past.missed) "Revisar el celular" else "Ver la ficha",
    )
}

@Composable
private fun SentOnes(world: World, act: Act) {
    OfflineNote(world)
    val sections = sectionsOf(world.account.outgoing, world.now)
    val notices = world.account.notices.filter { !it.kind.aboutFriend }
    for (notice in notices) Note(noticeText(notice.kind, world.nameOf(notice.person)), Look.WARN) { TextBtn("Entendido", { act(Do.ReadNotice(notice.notice)) }) }
    if (sections.now.isNotEmpty()) {
        Heading("En curso")
        Rows(sections.now) { SentRow(world, it, act) }
    }
    if (sections.done.isNotEmpty()) {
        Heading("Resultados")
        Rows(sections.done) { SentRow(world, it, act) }
    }
    if (sections.now.isEmpty() && sections.done.isEmpty()) Empty(Icons.History, "Sin actividad reciente", "Aquí verás cómo termina cada alarma que envíes.")
    Txt("Los resultados se ocultan 2 horas después de terminar.", Modifier.padding(horizontal = 4.dp), Type.small, palette.ink2)
}
