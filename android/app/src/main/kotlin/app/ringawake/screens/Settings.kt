package app.ringawake.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.ringawake.Act
import app.ringawake.BuildConfig
import app.ringawake.Do
import app.ringawake.R
import app.ringawake.Route
import app.ringawake.logic.Accent
import app.ringawake.logic.Limits
import app.ringawake.logic.Look
import app.ringawake.logic.Theme
import app.ringawake.logic.World
import app.ringawake.logic.small
import app.ringawake.logic.soundLine
import app.ringawake.logic.toFix
import app.ringawake.logic.toneText
import app.ringawake.ring.Health
import app.ringawake.sync.Device
import app.ringawake.sync.Links
import app.ringawake.sync.RepeatChanges
import app.ringawake.ui.Ask
import app.ringawake.ui.Btn
import app.ringawake.ui.Card
import app.ringawake.ui.Chip
import app.ringawake.ui.Detail
import app.ringawake.ui.Divider
import app.ringawake.ui.Empty
import app.ringawake.ui.Field
import app.ringawake.ui.Heading
import app.ringawake.ui.Icons
import app.ringawake.ui.Item
import app.ringawake.ui.Kind
import app.ringawake.ui.Loading
import app.ringawake.ui.Note
import app.ringawake.ui.Options
import app.ringawake.ui.Palette
import app.ringawake.ui.Problem
import app.ringawake.ui.Rows
import app.ringawake.ui.Segments
import app.ringawake.ui.Stepper
import app.ringawake.ui.Tab
import app.ringawake.ui.TextBtn
import app.ringawake.ui.Txt
import app.ringawake.ui.Type
import app.ringawake.ui.palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun SettingsTab(world: World, act: Act) = Tab("Ajustes") {
    val taste = world.taste
    Heading("Este celular")
    val fix = world.toFix()
    val unknown = world.checks.orEmpty().any { it.health == Health.UNKNOWN }
    Card {
        Item(
            "¿Puede sonar?", when { world.checks == null -> "Revisando"; fix == 1 -> "Falta 1 ajuste"; fix > 1 -> "Faltan $fix ajustes"; unknown -> "Lo que se puede leer está bien"; else -> "Bien ajustado" },
            icon = if (fix > 0) Icons.TriangleAlert else Icons.ShieldCheck, textColor = if (fix > 0) palette.warn else palette.ink2, opens = true,
        ) { act(Do.Go(Route.Checkup)) }
        Divider()
        Item("Mis alarmas nuevas", "${toneText(taste.style)}. ${soundLine(taste.style)}", icon = Icons.Volume2, opens = true) { act(Do.Go(Route.Sound(Route.Sound.Of.MINE))) }
        if (world.hasServer) {
            Divider()
            Item("Alarmas de amigos", "${toneText(world.friendRings.first)}. ${soundLine(world.friendRings.first)}", icon = Icons.Users, opens = true) { act(Do.Go(Route.Sound(Route.Sound.Of.FRIENDS))) }
        }
    }
    Appearance(world, act)
    if (world.signedIn) Account(world, act)
    else if (world.hasServer) {
        Heading("Cuenta")
        Card {
            Item("Crear una cuenta", "Para despertar a tus amigos y que te despierten", icon = Icons.UserPlus, opens = true) { act(Do.Go(Route.SignUp)) }
            Divider()
            Item("Ya tengo cuenta", icon = Icons.Smartphone, opens = true) { act(Do.Go(Route.SignIn)) }
        }
    }
    Heading("Acerca de")
    Card {
        Item("Qué se guarda", "Dónde están tus datos y cuánto duran", icon = Icons.Database, opens = true) { act(Do.Go(Route.Privacy)) }
        Divider()
        Item("Licencias", icon = Icons.Info, opens = true) { act(Do.Go(Route.Licenses)) }
    }
    Txt("RingAwake ${BuildConfig.VERSION_NAME}", Modifier.padding(horizontal = 4.dp), Type.small, palette.ink2)
}

private val THEMES = listOf(Theme.SYSTEM to "Sistema", Theme.LIGHT to "Claro", Theme.DARK to "Oscuro")
private val ACCENTS = listOf(Accent.TEAL to "Verde azulado", Accent.BLUE to "Azul", Accent.CORAL to "Coral", Accent.NEUTRAL to "Neutro")

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Appearance(world: World, act: Act) {
    val taste = world.taste
    Heading("Apariencia")
    Segments(THEMES, taste.theme, { act(Do.SetTaste(taste.copy(theme = it))) })
    FlowRow(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((accent, name) in ACCENTS) Chip(
            name, taste.accent == accent, { act(Do.SetTaste(taste.copy(accent = accent))) },
            { Box(Modifier.padding(start = 6.dp).size(20.dp).clip(CircleShape).background(Palette.accentOf(accent, palette.dark))) }, role = Role.RadioButton,
        )
    }
    Heading("Reloj")
    Segments(listOf(true to "24 horas", false to "12 horas"), taste.hours24, { act(Do.SetTaste(taste.copy(hours24 = it))) })
}

private enum class Sure { TOTAL, NAME, OUT, DELETE }

@Composable
private fun Account(world: World, act: Act) {
    val me = world.account.me ?: return
    var sure by rememberSaveable { mutableStateOf<Sure?>(null) }
    val taste = world.taste
    Problem(world.problem)
    Heading("Horario para nuevos amigos")
    Hours(world, taste.startMin, taste.endMin) { start, end -> if (start != end) act(Do.SetTaste(taste.copy(startMin = start, endMin = end))) }
    Txt("Se propone al dar permiso a alguien. El de cada persona se cambia en su ficha.", Modifier.padding(horizontal = 4.dp), Type.small, palette.ink2)

    Heading("Cuando te despiertan")
    Card { Item("Avisos al momento", if (me.nowTotalPerDay == 0) "Ninguno" else "Hasta ${me.nowTotalPerDay} al día, entre todos", icon = Icons.Zap, opens = true) { sure = Sure.TOTAL } }
    Heading("Alarmas repetidas")
    Options(
        listOf(
            Triple(RepeatChanges.LATER, "Avisar más tarde", "A las 21:00 o 2 horas antes de la próxima vez. No delata qué pasó ese día"),
            Triple(RepeatChanges.AT_ONCE, "Avisar al instante", "Quien la puso puede deducir a qué hora la quitaste. Pide tu huella"),
        ),
        me.repeatChanges, { if (it != me.repeatChanges) act(Do.SetRepeatChanges(it)) },
    )
    Txt("Cuándo se entera quien puso una alarma repetida de que ya no está disponible.", Modifier.padding(horizontal = 4.dp), Type.small, palette.ink2)

    Heading("Cuenta")
    Card {
        Item("Tu nombre", me.name, icon = Icons.Contact, opens = true) { sure = Sure.NAME }
        Divider()
        Item("Sesiones abiertas", if (world.account.ringsHere) "Las alarmas de tus amigos suenan aquí" else "Las alarmas de tus amigos suenan en otro celular", icon = Icons.Smartphone, opens = true) { act(Do.Go(Route.Sessions)) }
        Divider()
        Item("Abrir en otro aparato", "La web o un celular nuevo", icon = Icons.Globe, opens = true) { act(Do.Go(Route.Elsewhere)) }
        Divider()
        Item("Bloqueados", if (world.account.blocked.isEmpty()) "Nadie" else "${world.account.blocked.size}", icon = Icons.Ban, opens = true) { act(Do.Go(Route.Blocked)) }
        Divider()
        Item("Cerrar sesión", icon = Icons.LogOut) { sure = Sure.OUT }
        Divider()
        Item("Borrar cuenta", icon = Icons.Trash2, titleColor = palette.bad) { sure = Sure.DELETE }
    }
    if (!world.push) Note("En esta versión no llegan avisos al momento: las alarmas de tus amigos se reciben al abrir la app o cada 6 horas.", Look.WARN)
    else if (!world.reachable) Note(
        "Este celular todavía no puede recibir avisos al momento: las alarmas de tus amigos se reciben al abrir la app o cada 6 horas. Revisa tu internet y los servicios de Google, y vuelve a abrir la app.", Look.WARN,
    )
    val close = { sure = null }
    when (sure) {
        Sure.TOTAL -> {
            var most by rememberSaveable { mutableStateOf(me.nowTotalPerDay) }
            Ask("Avisos al momento", close, "Cuántas veces al día pueden despertarte entre todos. Subirlo pide tu huella o PIN.", "Guardar", enabled = most != me.nowTotalPerDay, onYes = { act(Do.SetNowTotal(most)) }) {
                Stepper("Al día", most, 0..20, { most = it })
            }
        }
        Sure.NAME -> {
            var name by rememberSaveable { mutableStateOf(me.name) }
            Ask("Tu nombre", close, yes = "Guardar", enabled = name.isNotBlank(), onYes = { act(Do.Rename(name.trim())) }) {
                Field("Nombre", name, { name = it }, most = Limits.NAME, note = "Quien ya tiene un vínculo contigo sigue viendo el nombre anterior.")
            }
        }
        Sure.OUT -> Ask(
            "¿Cerrar la sesión?", close, "Tus amigos ya no podrán despertarte en este celular. Si no la tienes abierta en otro sitio, perderás la cuenta. Tus alarmas propias se quedan.", "Cerrar sesión", danger = true, onYes = { act(Do.SignOut) },
        )
        Sure.DELETE -> Ask(
            "¿Borrar tu cuenta?", close,
            "Se borran tus datos del servidor y se cortan todos tus vínculos. No se puede deshacer. Las alarmas ya guardadas en el celular de un amigo pueden sonar hasta que se conecte. Te pediremos tu huella o PIN.",
            "Borrar para siempre", danger = true, onYes = { act(Do.DeleteAccount) },
        )
        null -> Unit
    }
}

@Composable
fun SessionsScreen(world: World, act: Act) {
    LaunchedEffect(Unit) { act(Do.LoadDevices) }
    var closing by rememberSaveable { mutableStateOf<String?>(null) }
    val devices = world.devices
    val list = devices.value
    Detail("Sesiones abiertas", act) {
        Problem(world.problem ?: devices.problem)
        if (list == null) {
            if (devices.loading) Loading("Buscando tus sesiones") else Btn("Reintentar", { act(Do.LoadDevices) }, Modifier.fillMaxWidth(), Kind.PLAIN)
            return@Detail
        }
        Rows(list) { device ->
            Item(
                device.label, listOfNotNull("Este celular".takeIf { device.thisOne }, "suena aquí".takeIf { device.rings }, "desde ${world.clock.on(device.createdAt)}").joinToString(", ").replaceFirstChar { it.uppercase() },
                icon = if (device.kind == "android") Icons.Smartphone else Icons.Globe,
                trailing = if (device.thisOne) null else ({ TextBtn("Cerrar", { closing = device.device }, color = palette.bad, enabled = !world.busy) }),
            )
        }
        Btn("Abrir en otro aparato", { act(Do.Go(Route.Elsewhere)) }, Modifier.fillMaxWidth(), Kind.PLAIN, Icons.Plus)
    }
    val device: Device = list?.firstOrNull { it.device == closing } ?: return
    Ask(
        "¿Cerrar la sesión de ${device.label}?", { closing = null },
        if (device.rings) "Es el celular que suena: ahí dejarán de sonar las alarmas de tus amigos." else "Tendrá que volver a entrar.", "Cerrar", danger = true, onYes = { act(Do.CloseDevice(device.device)) },
    )
}

/** The other one shows a code and this phone, which has the key, approves it. */
@Composable
fun ElsewhereScreen(world: World, act: Act) {
    var text by rememberSaveable { mutableStateOf("") }
    val approving = world.approving
    val seen = approving?.found?.value
    val found = Links.read(text)
    val login = found?.kind == Links.Kind.LOGIN
    if (approving != null) return Detail("Abrir en otro aparato", act, onBack = { act(Do.ForgetLogin) }, bottom = {
        if (seen != null) {
            Problem(world.problem)
            Btn("Abrir ahí", { act(Do.ApproveLogin) }, Modifier.fillMaxWidth(), icon = Icons.FingerprintPattern, busy = world.busy)
            Btn("No fui yo", { act(Do.ForgetLogin) }, Modifier.fillMaxWidth(), Kind.PLAIN)
        }
    }) {
        if (seen != null) {
            Empty(if (seen.kind == "android") Icons.Smartphone else Icons.Globe, "¿Abrir tu cuenta en ${seen.label}?", "Hazlo solo si el código lo creaste tú. Quien lo tenga verá a tus amigos y podrá despertarlos.")
            if (seen.kind == "android") Note("Es un celular: desde entonces, las alarmas de tus amigos sonarán ahí y no aquí.", Look.WARN)
        } else if (approving.found.loading) Loading("Revisando el código") else Problem(approving.found.problem)
    }
    Detail("Abrir en otro aparato", act, bottom = {
        Problem(world.problem)
        Btn("Revisar", { act(Do.Read(text)) }, Modifier.fillMaxWidth(), enabled = login)
    }) {
        Txt("En el otro aparato, entra a ${world.web.removePrefix("https://").ifEmpty { "la web de RingAwake" }} o abre la app, elige «Ya tengo cuenta» y lee aquí el código que te muestre.", Modifier.padding(horizontal = 4.dp), Type.lead, palette.ink2)
        Btn("Leer el QR", { act(Do.Go(Route.Scan)) }, Modifier.fillMaxWidth(), icon = Icons.ScanLine)
        Field("O pega aquí el código", text, { text = it.take(300) }, error = if (text.isNotBlank() && !login) "Ese código no es para abrir una cuenta. Empieza por «d_»." else null)
    }
}

@Composable
fun BlockedScreen(world: World, act: Act) {
    var person by rememberSaveable { mutableStateOf<String?>(null) }
    val blocked = world.account.blocked
    Detail("Bloqueados", act) {
        Problem(world.problem)
        if (blocked.isEmpty()) Empty(Icons.Ban, "No has bloqueado a nadie", "A quien bloquees no podrá despertarte ni volver a vincularse contigo.")
        Rows(blocked) { Item(world.nameOf(it.person), "Desde ${world.clock.on(it.since)}", icon = Icons.Ban, trailing = { TextBtn("Desbloquear", { person = it.person }, enabled = !world.busy) }) }
    }
    val chosen = person ?: return
    Ask("¿Desbloquear a ${world.nameOf(chosen)}?", { person = null }, "Podrá volver a vincularse contigo si le das una invitación nueva. No se le avisa. Te pediremos tu huella o PIN.", "Desbloquear", onYes = { act(Do.Unblock(chosen)) })
}

@Composable
fun PrivacyScreen(act: Act) = Detail("Qué se guarda", act) {
    for ((title, rows) in PRIVACY) {
        Heading(title)
        Rows(rows) { (name, text) -> Item(name, text) }
    }
}

private val PRIVACY = listOf(
    "Solo en este celular" to listOf(
        "Tus alarmas propias" to "Con su nombre, su tono y su registro de 30 días. No salen de aquí.",
        "Nombres, grupos y teléfonos" to "Los que pones a tus amigos. El servidor no los conoce.",
        "La clave para aprobar" to "Firma con tu huella o PIN, y nunca sale del celular.",
    ),
    "En el servidor, si creas una cuenta" to listOf(
        "Tu nombre y tus vínculos" to "Hasta que borres la cuenta. También los permisos que da cada persona.",
        "Las alarmas que envías" to "El resultado se oculta a las 2 horas y se borra a las 24.",
        "Los mensajes" to "El servidor puede leerlos. Los borra cuando el celular los recibe y, como máximo, 24 horas después de la alarma.",
        "Las direcciones de internet" to "Solo ocultas y para limitar intentos, como máximo un día.",
    ),
    "Google" to listOf(
        "El aviso que despierta a la app" to "Pasa por Firebase Cloud Messaging, solo si creas una cuenta.",
    ),
    "Lo que no se pide" to listOf(
        "Ni correo ni ubicación" to "Tampoco hay publicidad ni medición de terceros. La cámara solo lee códigos y el contacto que elijas se queda aquí.",
    ),
)

@Composable
fun LicensesScreen(act: Act) = Detail("Licencias", act) {
    val context = LocalContext.current
    val texts by produceState(emptyList<Pair<String, String>>()) {
        value = withContext(Dispatchers.IO) {
            listOf("Geist, SIL Open Font License 1.1" to R.raw.geist_license, "Lucide, licencia ISC" to R.raw.lucide_license)
                .map { (name, id) -> name to context.resources.openRawResource(id).bufferedReader().use { it.readText() } }
        }
    }
    Rows(LIBRARIES) { (name, license) -> Item(name, license) }
    for ((name, text) in texts) {
        Heading(name)
        Card { Column(Modifier.padding(16.dp)) { Txt(text.trim(), style = Type.small, color = palette.ink2) } }
    }
}

private val LIBRARIES = listOf(
    "Android Jetpack y Compose" to "Apache 2.0, Google", "Kotlin y sus bibliotecas" to "Apache 2.0, JetBrains", "OkHttp" to "Apache 2.0, Square", "ZXing" to "Apache 2.0, ZXing",
    "Firebase Cloud Messaging" to "Apache 2.0, Google",
)
