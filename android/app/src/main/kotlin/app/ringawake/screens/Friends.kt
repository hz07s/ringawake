package app.ringawake.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.ringawake.Act
import app.ringawake.Do
import app.ringawake.Route
import app.ringawake.core.HOUR
import app.ringawake.core.LocalTimes
import app.ringawake.logic.CanWake
import app.ringawake.logic.Group
import app.ringawake.logic.Limits
import app.ringawake.logic.Look
import app.ringawake.logic.World
import app.ringawake.logic.allowText
import app.ringawake.logic.byName
import app.ringawake.logic.canWake
import app.ringawake.logic.count
import app.ringawake.logic.hhmm
import app.ringawake.logic.lastsText
import app.ringawake.logic.minutesOf
import app.ringawake.logic.pauseText
import app.ringawake.logic.pausedUntil
import app.ringawake.logic.points
import app.ringawake.logic.probablyOutside
import app.ringawake.logic.sectionsOf
import app.ringawake.logic.wakeable
import app.ringawake.logic.widens
import app.ringawake.sync.Friend
import app.ringawake.sync.Lasts
import app.ringawake.sync.LinkState
import app.ringawake.sync.Mode
import app.ringawake.sync.NoticeKind
import app.ringawake.sync.Settings
import app.ringawake.sync.Stage
import app.ringawake.ui.Ask
import app.ringawake.ui.Avatar
import app.ringawake.ui.Avatars
import app.ringawake.ui.Btn
import app.ringawake.ui.Card
import app.ringawake.ui.Checks
import app.ringawake.ui.Chip
import app.ringawake.ui.DayBar
import app.ringawake.ui.Detail
import app.ringawake.ui.Divider
import app.ringawake.ui.Empty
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
import app.ringawake.ui.Sides
import app.ringawake.ui.Stepper
import app.ringawake.ui.SwitchItem
import app.ringawake.ui.Tab
import app.ringawake.ui.TextBtn
import app.ringawake.ui.TimeWheel
import app.ringawake.ui.Txt
import app.ringawake.ui.Type
import app.ringawake.ui.palette
import java.util.UUID
import kotlinx.serialization.json.Json

@Composable
fun FriendsTab(world: World, act: Act) {
    val open = world.signedIn
    Tab("Amigos", if (open) ({ Btn("Vincular", { act(Do.Go(Route.Invite)) }, kind = Kind.SOFT, icon = Icons.UserPlus, small = true) }) else null) {
        when {
            !world.hasServer -> Empty(Icons.Users, "Sin amigos en esta versión", "Esta versión de la app no tiene un servidor configurado. Tus alarmas funcionan igual.")
            world.account.stage == Stage.LOCKED || world.account.stage == Stage.OPEN && !open -> Loading("Abriendo tu cuenta")
            !open -> NoAccount(world, act)
            else -> People(world, act)
        }
    }
}

@Composable
private fun NoAccount(world: World, act: Act) {
    if (world.account.stage == Stage.CLOSED_ELSEWHERE) Note("Tu cuenta se cerró desde otro aparato. Aquí ya no pueden despertarte.", Look.WARN) { TextBtn("Entendido", { act(Do.UnderstoodClosed) }) }
    if (world.account.stage == Stage.UNREADABLE) Note("No se pudo leer tu cuenta en este celular. Aquí ya no pueden despertarte.", Look.WARN) { TextBtn("Entendido", { act(Do.UnderstoodClosed) }) }
    Empty(Icons.Users, "Despierta a tus amigos", "Y deja que te despierten los que tú autorices. Solo hace falta un nombre: ni correo ni teléfono.") {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Btn("Crear una cuenta", { act(Do.Go(Route.SignUp)) }, Modifier.fillMaxWidth())
            Btn("Ya tengo cuenta", { act(Do.Go(Route.SignIn)) }, Modifier.fillMaxWidth(), Kind.PLAIN)
        }
    }
}

@Composable
private fun People(world: World, act: Act) {
    val account = world.account
    val friends = account.friends
    var pausing by rememberSaveable { mutableStateOf(false) }
    val can = wakeable(friends, world::nameOf)
    LaunchedEffect(can.map { it.person }) { act(Do.LookAt(can.map { it.person })) }
    OfflineNote(world)
    Problem(world.problem)
    Notices(world, act)
    if (account.linking.isNotEmpty()) {
        Heading("Por confirmar")
        Rows(account.linking) { link ->
            val match = link.match
            Item(
                world.nameOf(link.person), if (link.state == LinkState.UNKNOWN) "Actualiza la app para ver este vínculo" else if (link.state == LinkState.CONFIRM_HERE) "Elige el número que te diga" else if (match != null) "Dile el número $match" else "Esperando a que confirme",
                leading = { Avatar(world.nameOf(link.person), world.colors[link.person] ?: 0) }, opens = true, textColor = palette.warn,
            ) { act(Do.Go(Route.Confirm(link.person))) }
        }
    }
    if (friends.isEmpty() && account.linking.isEmpty()) Empty(Icons.UserPlus, "Todavía no tienes amigos vinculados", "Invita a alguien, o escribe el código que te pasó.") {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Btn("Invitar", { act(Do.Go(Route.Invite)) }, Modifier.fillMaxWidth())
            Btn("Tengo un código", { act(Do.Go(Route.EnterCode)) }, Modifier.fillMaxWidth(), Kind.PLAIN)
        }
    }
    if (can.isNotEmpty()) {
        Heading("Puedes despertar")
        Rows(can) { friend -> Wakeable(world, friend, act) }
    }
    if (can.size > 1 || world.book.groups.isNotEmpty()) {
        Heading("Grupos") { TextBtn("Nuevo grupo", { act(Do.Go(Route.EditGroup(null))) }) }
        if (world.book.groups.isEmpty()) Txt("Un grupo es un atajo para despertar a varios a la vez.", Modifier.padding(horizontal = 4.dp), Type.small, palette.ink2)
        Rows(world.book.groups) { group ->
            Item(
                group.name, count(group.people.size, "amigo", "amigos"), leading = { Avatars(group.people.map { world.nameOf(it) to (world.colors[it] ?: 0) }) }, opens = true,
                onClickLabel = "Editar el grupo", onClick = { act(Do.Go(Route.EditGroup(group.id))) },
            )
            Row(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
                Btn("Despertar al grupo", { act(Do.Go(Route.Wake(group.people))) }, Modifier.fillMaxWidth(), Kind.SOFT, small = true)
            }
        }
    }
    if (friends.isNotEmpty()) {
        val paused = world.pausedUntil()
        Heading("Pueden despertarte") {
            if (paused > 0) TextBtn("Quitar la pausa", { act(Do.ResumeAll) }, enabled = !world.busy) else TextBtn("Pausar a todos", { pausing = true })
        }
        if (paused > 0) Note("Nadie puede despertarte. ${world.pauseText(paused)}.", Look.WARN)
        Rows(friends.sortedWith { a, b -> byName.compare(world.nameOf(a.person), world.nameOf(b.person)) }) { friend ->
            Item(
                world.nameOf(friend.person), allowText(friend, world.clock, account.allPausedUntil), leading = { Avatar(world.nameOf(friend.person), world.colors[friend.person] ?: 0) }, opens = true,
                textColor = if (friend.suspended) palette.warn else palette.ink2,
            ) { act(Do.Go(Route.Person(friend.person))) }
        }
        if (account.restrictionsWaiting) Note("Ya está aplicado en este celular. Se enviará al servidor cuando haya conexión.")
    }
    if (account.invites.isNotEmpty()) {
        Heading("Invitaciones sin usar")
        Rows(account.invites) { invite ->
            Item("Invitación", "Vence ${world.clock.moment(invite.expiresAt)}", icon = Icons.Link, trailing = { TextBtn("Anular", { act(Do.CancelInvite(invite.invite)) }, color = palette.bad, enabled = !world.busy) })
        }
    }
    if (pausing) PauseAsk("¿Pausar a todos?", world, { pausing = false }, { act(Do.PauseAll(it)) }) {
        Divider()
        Txt("«Cortar todo» pausa a todos hasta que lo quites, calla lo que esté sonando y cierra las sesiones web de tu cuenta.", style = Type.small, color = palette.ink2)
        Btn("Cortar todo", { pausing = false; act(Do.CutAll) }, Modifier.fillMaxWidth(), Kind.DANGER, Icons.Ban)
    }
}

/** What needs an answer about a person. */
@Composable
private fun Notices(world: World, act: Act) {
    for (friend in world.account.friends.filter { it.suspended }) {
        val name = world.nameOf(friend.person)
        Note("Hasta que confirmes que es $name, nada suyo suena aquí. Pregúntale por llamada o en persona.", Look.WARN, title = "$name entró en un celular nuevo") {
            TextBtn("Sí, es $name", { act(Do.Trust(friend.person)) }, enabled = !world.busy)
            TextBtn("Ver", { act(Do.Go(Route.Person(friend.person))) })
        }
    }
    for (notice in world.account.notices.filter { it.kind == NoticeKind.GRANT_EXPIRING }) {
        Note("El permiso de ${world.nameOf(notice.person)} vence pronto. Si no lo renuevas, dejará de poder despertarte.", Look.WARN) {
            TextBtn("Renovar", { act(Do.Renew(notice.person)) }, enabled = !world.busy)
            TextBtn("Dejar que venza", { act(Do.ReadNotice(notice.notice)) })
        }
    }
}

@Composable
private fun Wakeable(world: World, friend: Friend, act: Act) {
    val terms = friend.theyAllow ?: return
    val now = canWake(terms) == CanWake.NOW
    val ready = world.cards[friend.person]?.ready
    // By the time of this phone: they may be in another zone, so it can still be tried.
    val outside = now && world.clock.probablyOutside(terms)
    val name = world.nameOf(friend.person)
    val text = when {
        !now -> "Acepta cada alarma"
        outside -> "Fuera de su horario, ${world.range(terms)}"
        // Without an answer nothing is said about their phone.
        ready == null -> world.range(terms)
        ready -> "Listo, ${world.range(terms)}"
        else -> "Sin señal reciente, ${world.range(terms)}"
    }
    Item(
        name, text, leading = { Avatar(name, world.colors[friend.person] ?: 0) },
        trailing = {
            if (now) Btn("Despertar", { act(Do.Go(Route.Wake(listOf(friend.person)))) }, small = true)
            else Btn("Proponer", { act(Do.NewAlarm(listOf(friend.person))) }, kind = Kind.PLAIN, small = true)
        },
        textColor = if (outside) palette.warn else if (ready == true && now) palette.ok else palette.ink2, onClickLabel = "Ver la ficha", onClick = { act(Do.Go(Route.Person(friend.person))) },
    )
}

/** Restricting is at once, without a network and without asking for the finger. */
@Composable
fun PauseAsk(title: String, world: World, onClose: () -> Unit, onPause: (Long?) -> Unit, more: @Composable () -> Unit = {}) =
    Ask(title, onClose, "Se aplica al momento, también sin internet, y no se le avisa a nadie. Para quitar la pausa hará falta conexión.") {
        fun pause(until: Long?) { onClose(); onPause(until) }
        Btn("1 hora", { pause(world.now + HOUR) }, Modifier.fillMaxWidth(), Kind.PLAIN)
        Btn("Hasta mañana", { pause(LocalTimes.untilTomorrow(world.now, world.clock.zone)) }, Modifier.fillMaxWidth(), Kind.PLAIN)
        Btn("Hasta que yo la quite", { pause(null) }, Modifier.fillMaxWidth(), Kind.PLAIN)
        more()
    }

private enum class Asking { PAUSE, REVOKE, UNLINK, BLOCK, NAME, PHONE }

@Composable
fun PersonScreen(world: World, person: String, act: Act) {
    val friend = world.friend(person)
    var asking by rememberSaveable { mutableStateOf<Asking?>(null) }
    val name = world.nameOf(person)
    if (friend == null) return Detail("Persona", act) { Empty(Icons.Contact, "Ya no está en tu lista", "Se quitó el vínculo, o esa persona borró su cuenta.") }
    LaunchedEffect(person) { act(Do.LookAt(listOf(person))) }
    val allowed = friend.iAllow
    Detail(
        name, act, action = { IconBtn(Icons.Pencil, "Cambiar el nombre", { asking = Asking.NAME }) },
        bottom = if (allowed == null) null else ({
            val paused = friend.pausedUntil > world.now
            Sides({
                if (paused) Btn("Reanudar", { act(Do.Resume(person)) }, it, Kind.PLAIN, Icons.Play, busy = world.busy) else Btn("Pausar", { asking = Asking.PAUSE }, it, Kind.PLAIN, Icons.Pause)
            }) { Btn("Quitar permiso", { asking = Asking.REVOKE }, it, Kind.DANGER) }
        }),
    ) {
        OfflineNote(world)
        Problem(world.problem)
        if (friend.suspended) Note("Entró en un celular nuevo. Hasta que confirmes que es $name, nada suyo suena aquí.", Look.WARN) { TextBtn("Sí, es $name", { act(Do.Trust(person)) }, enabled = !world.busy) }
        Heading("Qué puede hacer")
        if (allowed == null) Card {
            Item("No puede despertarte", "Dale permiso para que te ponga alarmas", icon = Icons.Ban)
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) { Btn("Dar permiso", { act(Do.Go(Route.Allow(person))) }, Modifier.fillMaxWidth()) }
        } else Card {
            Item(
                allowText(friend, world.clock, world.account.allPausedUntil), "Hasta ${count(allowed.alarmsPerDay, "alarma", "alarmas")} al día" + if (allowed.mode == Mode.ALLOW && allowed.wakeNow) " y ${count(allowed.nowPerDay, "aviso", "avisos")} al momento" else "",
                icon = Icons.ShieldCheck,
            )
            Divider()
            Item("Cambiar permiso", "Horario, límites y mensajes", icon = Icons.Settings, opens = true) { act(Do.Go(Route.Allow(person))) }
        }
        Theirs(world, friend, act)
        val sent = sectionsOf(world.account.outgoing.filter { it.to == person }, world.now).let { it.now + it.next }
        if (sent.isNotEmpty()) {
            Heading("Tus alarmas para $name")
            Rows(sent) { SentRow(world, it, act) }
        }
        val phone = world.book.phones[person]
        Heading("Para llamarle")
        Card { Item(phone ?: "Guardar su número", "Solo se guarda en este celular", icon = Icons.Phone, opens = true) { asking = Asking.PHONE } }
        Heading("Vínculo")
        Card {
            Item("Quitar de mis amigos", icon = Icons.LogOut, titleColor = palette.bad) { asking = Asking.UNLINK }
            Divider()
            Item("Bloquear", icon = Icons.Ban, titleColor = palette.bad) { asking = Asking.BLOCK }
        }
    }
    val close = { asking = null }
    when (asking) {
        Asking.PAUSE -> PauseAsk("¿Pausar a $name?", world, close, { act(Do.Pause(person, it)) })
        Asking.REVOKE -> Ask(
            "¿Quitar el permiso a $name?", close, "Dejará de poder despertarte desde este momento y se quitan las alarmas que te puso. No se le avisa.", "Quitar permiso", danger = true, onYes = { act(Do.Revoke(person)) },
        )
        Asking.UNLINK -> Ask(
            "¿Quitar a $name?", close, "Se corta el vínculo y sus alarmas dejan de sonarte. No se le avisa. Para volver hará falta otra invitación. Las alarmas que tú le pusiste no se cancelan solas.", "Quitar", danger = true,
            onYes = { act(Do.Unlink(person)) },
        )
        Asking.BLOCK -> Ask(
            "¿Bloquear a $name?", close, "No podrá despertarte ni volver a vincularse contigo. No se le avisa. Puedes desbloquear en Ajustes.", "Bloquear", danger = true, onYes = { act(Do.Block(person)) },
        )
        Asking.NAME -> {
            var text by rememberSaveable { mutableStateOf(world.book.names[person].orEmpty()) }
            Ask("Nombre para ti", close, yes = "Guardar", onYes = { act(Do.Nickname(person, text)) }) {
                Field("Nombre", text, { text = it }, hint = friend.name, most = Limits.NAME, note = "Solo se ve en este celular. Se vinculó como «${friend.name}».")
            }
        }
        Asking.PHONE -> {
            var text by rememberSaveable { mutableStateOf(world.book.phones[person].orEmpty()) }
            Ask("Número de $name", close, yes = "Guardar", onYes = { act(Do.SetPhone(person, text)) }) {
                Field("Teléfono", text, { text = it.take(24) }, options = KeyboardOptions(keyboardType = KeyboardType.Phone), note = "Solo se guarda en este celular, para el botón «Llamar».")
                Btn("Elegir de mis contactos", { close(); act(Do.PickPhone(person)) }, Modifier.fillMaxWidth(), Kind.PLAIN, Icons.Contact)
            }
        }
        null -> Unit
    }
}

/** What they allow me. It does not change if they pause or remove it, and it is said (D16). */
@Composable
private fun Theirs(world: World, friend: Friend, act: Act) {
    val terms = friend.theyAllow
    val name = world.nameOf(friend.person)
    Heading("Lo que te permite")
    if (terms == null) return Card { Item("Todavía no te ha dado permiso", "Se activa en su app, en tu ficha. Si solo usa la web, no se le puede despertar.", icon = Icons.Info) }
    val now = canWake(terms) == CanWake.NOW
    val left = world.cards[friend.person]?.nowLeft
    Card {
        Item(
            "Despertarle ahora", if (!now) "No" else if (left != null) "Te quedan ${count(left, "intento", "intentos")} hoy" else "Hasta ${count(terms.nowPerDay, "vez", "veces")} al día", icon = Icons.Zap,
        )
        Divider()
        Item("Ponerle alarmas", if (terms.mode == Mode.ASK) "Tiene que aceptar cada una" else "Hasta ${terms.alarmsPerDay} por día, ${world.range(terms)}", icon = Icons.AlarmClock)
        Divider()
        Item("Mensajes", if (terms.allowText) "Los recibe" else "No los recibe", icon = Icons.MessageSquare)
        Column(Modifier.padding(16.dp)) {
            Sides({ Btn("Nueva alarma", { act(Do.NewAlarm(listOf(friend.person))) }, it, Kind.PLAIN, small = true) }) {
                Btn("Despertar", { act(Do.Go(Route.Wake(listOf(friend.person)))) }, it, small = true, enabled = now)
            }
        }
    }
    if (!now) Txt("$name acepta cada alarma, así que no se le puede despertar al momento.", Modifier.padding(horizontal = 4.dp), Type.small, palette.ink2)
}

// --- What I allow -------------------------------------------------------------------------------------------

private val SETTINGS = Saver<Settings, String>({ Json.encodeToString(Settings.serializer(), it) }, { Json.decodeFromString(Settings.serializer(), it) })

@Composable
fun rememberSettings(first: Settings) = rememberSaveable(stateSaver = SETTINGS) { mutableStateOf(first) }

/** The usual ones of a new permission, with the hours that were chosen in Settings. */
fun World.newSettings() = Settings(startMin = taste.startMin, endMin = taste.endMin)

@Composable
fun AllowScreen(world: World, person: String, act: Act) {
    val friend = world.friend(person) ?: return PersonScreen(world, person, act)
    val old = friend.iAllow
    var settings by rememberSettings(old ?: world.newSettings())
    val name = world.nameOf(person)
    val more = widens(old, settings)
    Detail(
        "Permiso de $name", act, close = true,
        bottom = {
            Problem(world.problem)
            val from = world.account.approvalsFrom
            if (more && !world.screenLock) Note("Para dar permisos, este celular necesita un bloqueo de pantalla.", Look.WARN) { TextBtn("Activarlo", { act(Do.OpenLockSettings) }) }
            else if (more && from != null) Note("La clave de este celular es nueva. Por seguridad, podrás ampliar permisos ${world.clock.moment(from)}.", Look.WARN)
            Btn(
                if (old == null) "Dar permiso" else "Guardar", { act(Do.Allow(person, settings)) }, Modifier.fillMaxWidth(), icon = if (more) Icons.FingerprintPattern else null,
                enabled = settings != old && settings.startMin != settings.endMin && !(more && (!world.screenLock || from != null)), busy = world.busy,
            )
        },
    ) {
        AllowEditor(world, settings) { settings = it }
        Txt(if (more) "Te pediremos tu huella o PIN para confirmarlo." else "Reducir un permiso no pide huella.", Modifier.padding(horizontal = 4.dp), Type.small, palette.ink2)
    }
}

@Composable
fun AllowEditor(world: World, settings: Settings, onChange: (Settings) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Options(
        listOf(Triple(Mode.ALLOW, "Suenan sin preguntarme", "Las que caen en el horario"), Triple(Mode.ASK, "Preguntarme siempre", "Ninguna suena hasta que la aceptes")),
        settings.mode, { onChange(settings.copy(mode = it)) },
    )
    val direct = settings.mode == Mode.ALLOW
    Card {
        if (direct) {
            SwitchItem("Despertarme ahora", settings.wakeNow, { onChange(settings.copy(wakeNow = it)) }, "Suena aunque el celular esté en silencio", Icons.Zap)
            Divider()
        }
        SwitchItem("Mandarme mensajes", settings.allowText, { onChange(settings.copy(allowText = it)) }, "Se ven al desbloquear el celular", Icons.MessageSquare)
        if (settings.allowText) {
            Divider()
            SwitchItem("Leer su mensaje en voz alta", settings.speakText, { onChange(settings.copy(speakText = it)) }, "Mientras suena. Lo oirá quien esté cerca", Icons.Volume2)
        }
    }
    if (direct) {
        Heading("Horario")
        Hours(world, settings.startMin, settings.endMin) { start, end -> onChange(settings.copy(startMin = start, endMin = end)) }
        Txt("Fuera de estas horas tendrás que aceptar cada alarma, y no podrá despertarte al momento.", Modifier.padding(horizontal = 4.dp), Type.small, palette.ink2)
    }
    Heading("Límites")
    Card {
        if (direct && settings.wakeNow) {
            Stepper("Avisos al momento", settings.nowPerDay, 1..Limits.MOST_PER_DAY, { onChange(settings.copy(nowPerDay = it)) }, "Por día")
            Divider()
        }
        Stepper("Alarmas a una hora", settings.alarmsPerDay, 1..Limits.MOST_PER_DAY, { onChange(settings.copy(alarmsPerDay = it)) }, "Por día")
    }
    Heading("Vence")
    Options(Lasts.entries.map { Triple(it, lastsText(it), null) }, settings.lasts, { onChange(settings.copy(lasts = it)) })
}

/** Two hours, or the whole day. */
@Composable
fun Hours(world: World, startMin: Int, endMin: Int, onChange: (Int, Int) -> Unit) {
    var editing by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val all = startMin == 0 && endMin == 24 * 60
    Card {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Txt(if (all) "A cualquier hora" else world.clock.range(startMin, endMin), style = Type.strong)
            DayBar(startMin, endMin)
            if (startMin == endMin) Txt("El inicio y el final no pueden ser iguales.", style = Type.small, color = palette.bad)
            if (!all) Sides({ Btn("Desde ${world.clock.time(startMin)}", { editing = true }, it, Kind.PLAIN, small = true) }) { Btn("Hasta ${world.clock.time(endMin)}", { editing = false }, it, Kind.PLAIN, small = true) }
        }
        Divider()
        SwitchItem("Todo el día", all, { if (it) onChange(0, 24 * 60) else onChange(5 * 60, 22 * 60) })
    }
    val start = editing ?: return
    var time by rememberSaveable(start) { mutableStateOf(hhmm((if (start) startMin else endMin) % (24 * 60))) }
    Ask(if (start) "Desde" else "Hasta", { editing = null }, yes = "Listo", onYes = { minutesOf(time).let { if (start) onChange(it, endMin) else onChange(startMin, if (it == 0) 24 * 60 else it) } }) {
        TimeWheel(time, world.clock.hours24, { time = it })
    }
}

// --- Groups ---------------------------------------------------------------------------------------------------

@Composable
fun GroupScreen(world: World, id: String?, act: Act) {
    val group = world.book.groups.firstOrNull { it.id == id }
    var name by rememberSaveable { mutableStateOf(group?.name.orEmpty()) }
    var people by rememberSaveable { mutableStateOf(group?.people.orEmpty()) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val can = wakeable(world.account.friends, world::nameOf).map { it.person }
    Detail(
        if (group == null) "Nuevo grupo" else "Editar grupo", act, close = true, action = { if (group != null) IconBtn(Icons.Trash2, "Borrar el grupo", { deleting = true }, color = palette.bad) },
        bottom = {
            Btn(
                "Guardar", { act(Do.SaveGroup(Group(group?.id ?: UUID.randomUUID().toString(), name.trim(), people))) }, Modifier.fillMaxWidth(),
                enabled = name.trim().points() > 0 && people.isNotEmpty(),
            )
        },
    ) {
        Field("Nombre del grupo", name, { name = it }, most = Limits.NAME)
        Txt("Es un atajo para elegir a varios. No da permisos y solo está en este celular.", Modifier.padding(horizontal = 4.dp), Type.small, palette.ink2)
        Heading("Quiénes")
        Checks((can + people).distinct().map { person -> Triple(person, world.nameOf(person)) { Avatar(world.nameOf(person), world.colors[person] ?: 0, 36.dp) } }, people, { person, on -> people = if (on) people + person else people - person })
    }
    if (deleting && group != null) Ask("¿Borrar «${group.name}»?", { deleting = false }, "El vínculo con tus amigos se mantiene.", "Borrar", danger = true, onYes = { act(Do.RemoveGroup(group.id)) })
}
