package app.ringawake.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.ringawake.Act
import app.ringawake.Do
import app.ringawake.Route
import app.ringawake.core.Mode
import app.ringawake.core.OwnAlarm
import app.ringawake.logic.Look
import app.ringawake.logic.Next
import app.ringawake.logic.Sent
import app.ringawake.logic.World
import app.ringawake.logic.aboutFriend
import app.ringawake.logic.count
import app.ringawake.logic.dateOf
import app.ringawake.logic.hhmm
import app.ringawake.logic.isNow
import app.ringawake.logic.lineOf
import app.ringawake.logic.list
import app.ringawake.logic.lookOf
import app.ringawake.logic.naps
import app.ringawake.logic.next
import app.ringawake.logic.noticeText
import app.ringawake.logic.pauseText
import app.ringawake.logic.pausedUntil
import app.ringawake.logic.sectionsOf
import app.ringawake.logic.skipText
import app.ringawake.logic.skippedDay
import app.ringawake.logic.small
import app.ringawake.logic.span
import app.ringawake.logic.stateText
import app.ringawake.logic.weekdays
import app.ringawake.logic.whoOf
import app.ringawake.sync.IncomingAlarm
import app.ringawake.sync.Stage
import app.ringawake.ui.Avatar
import app.ringawake.ui.Avatars
import app.ringawake.ui.Btn
import app.ringawake.ui.Card
import app.ringawake.ui.Empty
import app.ringawake.ui.Glyph
import app.ringawake.ui.Heading
import app.ringawake.ui.Icons
import app.ringawake.ui.Item
import app.ringawake.ui.Kind
import app.ringawake.ui.Loading
import app.ringawake.ui.Note
import app.ringawake.ui.Pill
import app.ringawake.ui.Rows
import app.ringawake.ui.Segments
import app.ringawake.ui.Sides
import app.ringawake.ui.Switch
import app.ringawake.ui.Tab
import app.ringawake.ui.TextBtn
import app.ringawake.ui.Txt
import app.ringawake.ui.Type
import app.ringawake.ui.bigLetter
import app.ringawake.ui.palette
import app.ringawake.ui.pressable

private enum class Show { ALL, MINE, FRIENDS }

@Composable
fun AlarmsTab(world: World, act: Act) = Tab("Alarmas", { Btn("Siesta", { act(Do.Go(Route.Nap)) }, kind = Kind.SOFT, icon = Icons.Timer, small = true) }) {
    var show by rememberSaveable { mutableStateOf(Show.ALL) }
    Ringing(world, act)
    Warnings(world, act)
    val owns = world.owns
    if (owns == null) {
        Loading("Leyendo tus alarmas")
        return@Tab
    }
    val (asks, incoming) = world.account.incoming.partition { it.asks }
    val next = world.next()
    if (next != null) NextCard(world, next, act)
    if (asks.isNotEmpty()) {
        Heading("Por aceptar")
        Rows(asks) { FriendAlarm(world, it, act) }
    }
    if (owns.isEmpty() && incoming.isEmpty() && world.naps().isEmpty() && world.account.outgoing.isEmpty()) {
        if (asks.isEmpty()) Empty(Icons.AlarmClock, "Sin alarmas", "Crea la primera. Suena aunque no tengas internet ni cuenta.") { Btn("Nueva alarma", { act(Do.NewAlarm()) }, icon = Icons.Plus) }
        return@Tab
    }
    val both = owns.isNotEmpty() && incoming.isNotEmpty()
    if (both) Segments(listOf(Show.ALL to "Todas", Show.MINE to "Mías", Show.FRIENDS to "De amigos"), show, { show = it })
    val time = world.clock
    val mine = if (both && show == Show.FRIENDS) emptyList() else owns.map { it.time to it }
    val theirs = if (both && show == Show.MINE) emptyList() else incoming.map { hhmm(time.minuteOfDay(it.at)) to it }
    if (!both || show != Show.FRIENDS) for (nap in world.naps()) if (nap.alarm.id != next?.id) Card {
        Item("Siesta", "Suena ${time.moment(nap.alarm.at)}", icon = Icons.Timer, trailing = { TextBtn("Quitar", { act(Do.EndNap(nap.alarm.id)) }) })
    }
    for ((_, alarm) in (mine + theirs).sortedBy { it.first }) when (alarm) {
        is OwnAlarm -> OwnCard(world, alarm, act)
        is IncomingAlarm -> Card { FriendAlarm(world, alarm, act) }
    }
    Outgoings(world, act)
}

/** What is happening right now with an alarm on this phone. To turn it off never takes more than one press, here either. */
@Composable
private fun Ringing(world: World, act: Act) {
    val scene = world.scene
    val until = scene.until
    val (title, text) = when (scene.mode) {
        Mode.RINGING -> "Está sonando una alarma" to null
        Mode.PAUSED -> "Nadie la apagó todavía" to until?.let { "Volverá a sonar a las ${world.clock.time(it)}." }
        Mode.CHECKING -> "¿Ya despertaste?" to "Si no respondes, volverá a sonar."
        Mode.WAITING -> "La apagaste" to until?.let { "Si no confirmas que despertaste, te preguntaremos a las ${world.clock.time(it)}." }
        Mode.SNOOZED -> "Pospuesta" to until?.let { "Volverá a sonar a las ${world.clock.time(it)}." }
        Mode.HELD -> "Una alarma está vibrando" to until?.let { "Estás en una llamada. Sonará a las ${world.clock.time(it)} aunque siga." }
        Mode.IDLE -> return
    }
    Card {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column {
                Txt(title, style = Type.titleSmall)
                if (text != null) Txt(text, color = palette.ink2)
            }
            when (scene.mode) {
                Mode.CHECKING, Mode.WAITING -> Btn("Ya desperté", { act(Do.ImAwake) }, Modifier.fillMaxWidth())
                Mode.SNOOZED -> Btn("Quitar", { act(Do.StopRinging) }, Modifier.fillMaxWidth(), Kind.PLAIN)
                else -> Btn("Apagar", { act(Do.StopRinging) }, Modifier.fillMaxWidth())
            }
        }
    }
}

/** What can make something fail, before the list. */
@Composable
private fun Warnings(world: World, act: Act) {
    val account = world.account
    if (world.broken > 0) Note(
        "${count(world.broken, "ajuste impide", "ajustes impiden")} que tus alarmas suenen o se vean.", Look.BAD, title = "Revisa tu celular",
    ) { TextBtn("Ver qué falta", { act(Do.Go(Route.Checkup)) }, color = palette.bad) }
    if (account.stage == Stage.CLOSED_ELSEWHERE) Note(
        "Tus amigos ya no pueden despertarte en este celular. Tus alarmas siguen aquí.", Look.WARN, title = "Tu cuenta se cerró desde otro aparato",
    ) { TextBtn("Entendido", { act(Do.UnderstoodClosed) }) }
    if (account.stage == Stage.UNREADABLE) Note(
        "Tus amigos ya no pueden despertarte en este celular. Tus alarmas siguen aquí. En «Amigos» puedes volver a entrar o crear otra.", Look.WARN, title = "No se pudo leer tu cuenta",
    ) { TextBtn("Entendido", { act(Do.UnderstoodClosed) }) }
    if (!world.signedIn) return
    OfflineNote(world)
    if (!account.ringsHere) Note("Las alarmas de tus amigos suenan en otro celular de tu cuenta, no en este.", Look.WARN)
    val paused = world.pausedUntil()
    if (paused > 0) Note("${world.pauseText(paused)}. Tus alarmas propias suenan igual.", Look.WARN, title = "Tus amigos no pueden despertarte") {
        TextBtn("Quitar la pausa", { act(Do.ResumeAll) }, enabled = !world.busy)
    }
    for (notice in account.notices.filter { !it.kind.aboutFriend }) Note(noticeText(notice.kind, world.nameOf(notice.person)), Look.WARN) {
        val alarm = notice.alarm?.let(world::outgoing)
        if (alarm != null) TextBtn("Ver", { act(Do.Go(Route.Track(alarm.alarm))) })
        TextBtn("Entendido", { act(Do.ReadNotice(notice.notice)) })
    }
}

/** What comes from the server is only as new as the last time that it answered. */
@Composable
fun OfflineNote(world: World) {
    val synced = world.account.syncedAt?.takeIf { it > 0 }
    if (!world.online) Note(
        if (synced == null) "Tus alarmas suenan igual. Lo de tus amigos no se puede ver ahora." else "Tus alarmas suenan igual. Lo de tus amigos es lo que se sabía ${world.clock.moment(synced)}.",
        Look.WARN, title = "Sin conexión",
    )
}

@Composable
private fun NextCard(world: World, next: Next, act: Act) = Card {
    val time = world.clock
    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(Modifier.semantics(mergeDescendants = true) {}) {
            Txt("Próxima, ${time.day(next.at).small()}", color = palette.ink2)
            Txt(time.time(next.at), Modifier.padding(vertical = 4.dp), Type.hourHuge)
            val left = "en ${span(next.at - world.now)}"
            if (bigLetter) {
                Txt(next.name, style = Type.strong, color = palette.ink2)
                Pill(left, Look.ACCENT, Modifier.padding(top = 6.dp))
            } else Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Txt(next.name, Modifier.weight(1f), Type.strong, palette.ink2)
                Pill(left, Look.ACCENT)
            }
        }
        val incoming = world.account.incoming.firstOrNull { it.id == next.id }
        val repeats = next.kind == Next.Kind.REPEATED || incoming?.weekdays != null
        // One day at a time.
        val skips = incoming?.let(world::skippedDay) == null && world.owns?.firstOrNull { it.id == next.id }?.let(world::skippedDay) == null
        val skip = { act(if (incoming != null) Do.SkipFriend(next.id) else Do.Skip(next.id)) }
        when {
            next.kind == Next.Kind.NAP -> Btn("Quitar la siesta", { act(Do.EndNap(next.id)) }, Modifier.fillMaxWidth(), Kind.PLAIN, small = true)
            repeats && skips -> Sides(wide = true, first = { Btn(world.skipText(next.at), skip, it, Kind.PLAIN, Icons.SkipForward, small = true) }) {
                if (incoming != null) Btn("Ver", { act(Do.Go(Route.Incoming(next.id))) }, it, Kind.PLAIN, small = true)
                else Btn("Editar", { act(Do.EditOwn(next.id)) }, it, Kind.PLAIN, small = true)
            }
            incoming != null -> Btn("Ver", { act(Do.Go(Route.Incoming(next.id))) }, Modifier.fillMaxWidth(), Kind.PLAIN, small = true)
            else -> Btn("Editar", { act(Do.EditOwn(next.id)) }, Modifier.fillMaxWidth(), Kind.PLAIN, small = true)
        }
    }
}

@Composable
private fun OwnCard(world: World, own: OwnAlarm, act: Act) {
    val time = world.clock.time(own.time)
    val skipped = world.skippedDay(own)
    Card(onClick = { act(Do.EditOwn(own.id)) }, label = "Editar") {
        Row(Modifier.padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Txt(time, style = Type.hourBig, color = if (own.enabled) palette.ink else palette.ink3)
                Txt(world.lineOf(own), color = palette.ink2, style = Type.small)
            }
            Switch(own.enabled, "Alarma de las $time", { act(Do.Enable(own.id, it)) })
        }
        if (skipped != null) Skipped(skipped) { act(Do.Unskip(own.id)) }
    }
}

@Composable
private fun Skipped(day: String, onUndo: () -> Unit) = Row(Modifier.padding(start = 16.dp, end = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    Txt("No sonará ${day.small()}", Modifier.weight(1f), Type.small, palette.warn)
    TextBtn("Volver a activar", onUndo)
}

/** Without a switch: declining one cannot be undone from here, so it has its own screen. */
@Composable
private fun FriendAlarm(world: World, alarm: IncomingAlarm, act: Act) {
    val who = world.whoOf(alarm)
    val state = when {
        // Its heading already says that it waits.
        alarm.asks -> null
        world.skippedDay(alarm) != null -> "Salta ${world.skippedDay(alarm)!!.small()}" to Look.WARN
        alarm.from != null && world.pausedUntil(alarm.from) > alarm.at -> "En pausa" to Look.WARN
        else -> null
    }
    TimeRow(
        world.clock.time(alarm.at), who, world.lineOf(alarm), state, { alarm.from?.let { Avatar(who, world.colors[it] ?: 0, 24.dp) } },
    ) { act(Do.Go(Route.Incoming(alarm.id))) }
}

/** An hour, whose it is and what is known about it. */
@Composable
fun TimeRow(time: String, title: String, text: String, state: Pair<String, Look>?, leading: @Composable () -> Unit, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().pressable(onClick).heightIn(min = 76.dp).padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Txt(time, style = Type.hourBig)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                leading()
                Txt("$title, ${text.small()}", Modifier.weight(1f), Type.small, palette.ink2)
            }
            if (state != null) Pill(state.first, state.second, Modifier.padding(top = 3.dp))
        }
        Glyph(Icons.ChevronRight, size = 18.dp, color = palette.ink3)
    }
}

/** Those that I set for others: here one only sees how they are. */
@Composable
private fun Outgoings(world: World, act: Act) {
    val sections = sectionsOf(world.account.outgoing, world.now)
    if (sections.now.isNotEmpty()) {
        Heading("Despertando ahora")
        Rows(sections.now) { SentRow(world, it, act) }
    }
    if (sections.next.isNotEmpty()) {
        Heading("Para tus amigos")
        Rows(sections.next) { SentRow(world, it, act) }
    }
    if (sections.done.isNotEmpty()) {
        Heading("Resultados recientes")
        Rows(sections.done) { SentRow(world, it, act) }
    }
}

@Composable
fun SentRow(world: World, sent: Sent, act: Act) {
    val first = sent.first
    val names = sent.alarms.map { world.nameOf(it.to) }
    val group = first.group
    val whenText = when {
        first.isNow -> "Ahora"
        else -> first.repeat?.let { weekdays(it.weekdays) } ?: first.date?.let { world.clock.day(dateOf(it)) } ?: world.clock.day(first.at)
    }
    val state = stateText(sent.state, first.repeat != null).let { if (sent.alarms.size > 1) "$it (${sent.same} de ${sent.alarms.size})" else it }
    TimeRow(
        first.localTime?.let(world.clock::time) ?: world.clock.time(first.at), list(names), whenText, state to lookOf(sent.state),
        { Avatars(sent.alarms.map { world.nameOf(it.to) to (world.colors[it.to] ?: 0) }, 24.dp) },
    ) { act(Do.Go(if (sent.alarms.size > 1 && group != null) Route.TrackGroup(group) else Route.Track(first.alarm))) }
}
