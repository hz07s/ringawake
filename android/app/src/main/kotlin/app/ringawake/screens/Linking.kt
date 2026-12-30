package app.ringawake.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.ringawake.Act
import app.ringawake.Do
import app.ringawake.Route
import app.ringawake.logic.Limits
import app.ringawake.logic.Look
import app.ringawake.logic.ME
import app.ringawake.logic.World
import app.ringawake.logic.span
import app.ringawake.sync.LinkState
import app.ringawake.sync.Links
import app.ringawake.sync.Settings
import app.ringawake.ui.Avatar
import app.ringawake.ui.Btn
import app.ringawake.ui.Card
import app.ringawake.ui.Detail
import app.ringawake.ui.Empty
import app.ringawake.ui.FactRow
import app.ringawake.ui.Field
import app.ringawake.ui.Heading
import app.ringawake.ui.Icons
import app.ringawake.ui.Item
import app.ringawake.ui.Kind
import app.ringawake.ui.Loading
import app.ringawake.ui.Note
import app.ringawake.ui.Problem
import app.ringawake.ui.QrCode
import app.ringawake.ui.Rows
import app.ringawake.ui.Segments
import app.ringawake.ui.SwitchItem
import app.ringawake.ui.TextBtn
import app.ringawake.ui.Txt
import app.ringawake.ui.Type
import app.ringawake.ui.palette
import kotlinx.coroutines.delay

@Composable
fun SignUp(world: World, act: Act) {
    var name by rememberSaveable { mutableStateOf("") }
    fun create() { if (name.isNotBlank() && !world.busy) act(Do.SignUp(name.trim())) }
    Detail("Crear una cuenta", act, bottom = {
        Problem(world.problem)
        Btn("Crear cuenta", ::create, Modifier.fillMaxWidth(), enabled = name.isNotBlank(), busy = world.busy)
        TextBtn("Ya tengo cuenta", { act(Do.Go(Route.SignIn)) }, Modifier.fillMaxWidth())
    }) {
        Field(
            "¿Cómo te conocen tus amigos?", name, { name = it }, most = Limits.NAME, note = "Lo verán las personas con las que te vincules.",
            options = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done), actions = KeyboardActions { create() },
        )
        Card { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            FactRow(Icons.Lock, "No pedimos correo, teléfono ni contactos.")
            FactRow(Icons.Database, "El servidor guarda tu nombre, tus vínculos y las alarmas que envías. Tus alarmas propias no salen de este celular.")
            FactRow(Icons.Smartphone, "La cuenta vive en este celular: si lo pierdes sin tenerla abierta en otro sitio, tendrás que vincularte otra vez.")
        } }
        if (!world.screenLock) Note("Este celular no tiene bloqueo de pantalla. Podrás despertar a otros, pero no dar permiso para que te despierten hasta activarlo.", Look.WARN) {
            TextBtn("Activarlo", { act(Do.OpenLockSettings) })
        }
        TextBtn("Qué se guarda", { act(Do.Go(Route.Privacy)) })
    }
}

/** This phone asks, and the one that already has the account approves. */
@Composable
fun SignIn(world: World, act: Act) {
    if (world.signedIn) return Detail("Ya tengo cuenta", act) { Empty(Icons.CircleCheck, "Tu cuenta está abierta en este celular", "Ya puedes ver a tus amigos.") { Btn("Continuar", { act(Do.Go(Route.Friends)) }) } }
    LaunchedEffect(Unit) { act(Do.StartSignIn) }
    val login = world.login.value
    val over = login != null && login.expiresAt <= world.now
    Detail("Ya tengo cuenta", act) {
        Txt("En el celular donde ya tienes la cuenta, abre Ajustes, «Abrir en otro aparato», y lee este código.", Modifier.padding(horizontal = 4.dp), Type.lead, palette.ink2)
        when {
            world.login.loading -> Loading("Pidiendo un código")
            login == null || over -> {
                Problem(world.login.problem)
                if (over) Note("Ese código venció.", Look.WARN, loud = true)
                Btn("Pedir otro código", { act(Do.StartSignIn) }, Modifier.fillMaxWidth())
            }
            else -> {
                QrCode(login.code, "Código QR para abrir tu cuenta aquí", Modifier.align(Alignment.CenterHorizontally))
                Txt("Vence en ${span(login.expiresAt - world.now)}", Modifier.align(Alignment.CenterHorizontally), Type.small, palette.ink2)
                Btn("Copiar el código", { act(Do.Copy(login.code)) }, Modifier.fillMaxWidth(), Kind.PLAIN, Icons.Copy)
                Note("No se lo pases a nadie: quien apruebe este código abre su propia cuenta en este celular.")
                Loading("Esperando a que lo apruebes")
            }
        }
        Note("Desde entonces, las alarmas de tus amigos sonarán en este celular y no en el anterior, y ellos tendrán que confirmar que eres tú. Si perdiste el anterior y no la tienes abierta en ningún sitio, crea una cuenta nueva.")
    }
}

private enum class By { LINK, CODE, QR }

@Composable
fun InviteScreen(world: World, act: Act) {
    var by by rememberSaveable { mutableStateOf(By.LINK) }
    val account = world.account
    val full = account.friends.size + account.linking.size >= Limits.LINKS
    val many = world.invite.value == null && account.invites.size >= Limits.INVITES
    LaunchedEffect(full || many) { if (!full && !many) act(Do.MakeInvite()) }
    Detail("Invitar a alguien", act, bottom = { Btn("Tengo un código", { act(Do.Go(Route.EnterCode)) }, Modifier.fillMaxWidth(), Kind.PLAIN, Icons.Keyboard) }) {
        if (account.linking.isNotEmpty()) {
            Heading("Por confirmar")
            Rows(account.linking) { link ->
                Item(world.nameOf(link.person), "Falta confirmar un número", leading = { Avatar(world.nameOf(link.person), world.colors[link.person] ?: 0) }, opens = true, textColor = palette.warn) {
                    act(Do.Go(Route.Confirm(link.person)))
                }
            }
        }
        if (full) return@Detail Note("Llegaste al máximo de ${Limits.LINKS} amigos.", Look.WARN)
        if (many) return@Detail Note("Tienes ${Limits.INVITES} invitaciones sin usar, que es el máximo. Anula alguna en Amigos para crear otra.", Look.WARN)
        Txt("Sirve una sola vez. Después cada quien confirma un número, y nada queda activo hasta entonces.", Modifier.padding(horizontal = 4.dp), color = palette.ink2)
        Segments(listOf(By.LINK to "Enlace", By.CODE to "Código", By.QR to "QR"), by, { by = it })
        val invite = world.invite.value
        when {
            world.invite.loading -> Loading("Creando la invitación")
            invite == null -> {
                Problem(world.invite.problem)
                Btn("Reintentar", { act(Do.MakeInvite(again = true)) }, Modifier.fillMaxWidth())
            }
            else -> {
                val timed = when (by) { By.LINK -> invite.link; By.CODE -> invite.code; By.QR -> invite.qr }
                val link = Links.invitation(world.web, timed.secret)
                val left = timed.expiresAt - world.now
                if (by == By.QR) LaunchedEffect(timed.secret) {
                    delay(maxOf(1_000, left))
                    act(Do.RenewQr)
                }
                if (left <= 0) {
                    Note(if (by == By.QR) "Renovando el código." else "Venció.", Look.WARN)
                    if (by != By.QR) Btn("Crear otra invitación", { act(Do.MakeInvite(again = true)) }, Modifier.fillMaxWidth())
                } else Ways(by, timed.secret, link, act)
                if (left > 0) Txt("Vence en ${span(left)}. Cuando la acepte, aparecerá aquí.", Modifier.fillMaxWidth(), Type.small, palette.ink2, TextAlign.Center)
            }
        }
    }
}

@Composable
private fun ColumnScope.Ways(by: By, secret: String, link: String, act: Act) = when (by) {
    By.LINK -> {
        Card { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Txt("Envíaselo por un chat. Si no tiene la app, se abre en su navegador.", color = palette.ink2)
            Btn("Compartir enlace", { act(Do.Share("Vincúlate conmigo para ponernos alarmas: $link")) }, Modifier.fillMaxWidth(), icon = Icons.Share2)
            Btn("Copiar enlace", { act(Do.Copy(link)) }, Modifier.fillMaxWidth(), Kind.PLAIN, Icons.Copy)
        } }
    }
    By.CODE -> {
        Card { Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            // Letter by letter: read as a word it cannot be dictated.
            Txt(secret, Modifier.semantics { contentDescription = secret.toList().joinToString(" ") }, Type.code, align = TextAlign.Center)
            Txt("Díctaselo o escríbeselo. Lo pone en la app o en la web.", color = palette.ink2, align = TextAlign.Center)
            Btn("Copiar código", { act(Do.Copy(secret)) }, Modifier.fillMaxWidth(), Kind.PLAIN, Icons.Copy)
        } }
    }
    By.QR -> {
        QrCode(link, "Código QR con tu invitación", Modifier.align(Alignment.CenterHorizontally))
        Txt("Que lo lea con su cámara. Se renueva solo mientras esté en pantalla.", Modifier.fillMaxWidth(), color = palette.ink2, align = TextAlign.Center)
    }
}

@Composable
fun EnterCode(world: World, act: Act) {
    var text by rememberSaveable { mutableStateOf("") }
    val found = Links.read(text)
    fun look() { if (found != null) act(Do.Read(text)) }
    Detail("Escribir un código", act, bottom = {
        Problem(world.problem)
        Btn("Ver invitación", ::look, Modifier.fillMaxWidth(), enabled = found != null)
    }) {
        Field(
            "Código o enlace", text, { text = it.take(300) }, hint = "XXXX-XXXX", style = Type.lead,
            error = if (found == null && text.trim().length > 9) "Ese código no tiene la forma correcta. Son 8 letras y números, o el enlace completo." else null,
            options = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Done), actions = KeyboardActions { look() },
        )
        Btn("Leer un QR", { act(Do.Go(Route.Scan)) }, Modifier.fillMaxWidth(), Kind.PLAIN, Icons.ScanLine)
    }
}

/** Only looking: nothing is accepted yet. */
@Composable
fun InvitationScreen(world: World, secret: String, act: Act) {
    LaunchedEffect(secret, world.signedIn) { if (world.signedIn) act(Do.LookInvitation(secret)) }
    if (!world.signedIn) return Detail("Invitación", act, close = true) {
        Empty(Icons.UserPlus, "Te invitaron a vincularte", "Crea tu cuenta para ver quién te invita. Todavía no se acepta nada.") { Btn("Crear una cuenta", { act(Do.Go(Route.SignUp)) }) }
    }
    val seen = world.invitation?.takeIf { it.secret == secret }?.found
    val name = seen?.value
    var gives by rememberSaveable { mutableStateOf(true) }
    var settings by rememberSettings(world.newSettings())
    Detail("Invitación", act, close = true, bottom = {
        if (name != null) {
            Problem(world.problem)
            Btn("Aceptar", { act(Do.AcceptInvitation(secret, settings.takeIf { gives && canAllow(world) })) }, Modifier.fillMaxWidth(), busy = world.busy, enabled = settings.startMin != settings.endMin)
            Btn("Ahora no", { act(Do.Back) }, Modifier.fillMaxWidth(), Kind.PLAIN)
        }
    }) {
        when {
            seen == null || seen.loading -> Loading("Buscando la invitación")
            name == null -> {
                Problem(seen.problem)
                Btn("Reintentar", { act(Do.LookInvitation(secret)) }, Modifier.fillMaxWidth(), Kind.PLAIN)
            }
            else -> {
                // Still nobody of the list: the color comes with the link.
                Avatar(name, ME, 72.dp, Modifier.align(Alignment.CenterHorizontally))
                Txt("$name quiere vincularse contigo", Modifier.fillMaxWidth(), Type.heading, align = TextAlign.Center)
                Note("Acepta solo si tú también hablaste con esta persona. Puede haberse puesto cualquier nombre.", Look.WARN)
                Gives(world, name, gives, { gives = it }, settings, act) { settings = it }
            }
        }
    }
}

private fun canAllow(world: World) = world.screenLock && world.account.approvalsFrom == null

/** Linking and letting oneself be woken up are two different things. */
@Composable
private fun Gives(world: World, name: String, gives: Boolean, onGives: (Boolean) -> Unit, settings: Settings, act: Act, onChange: (Settings) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val from = world.account.approvalsFrom
    if (!world.screenLock) return Note("$name no podrá despertarte todavía: para dar permisos, este celular necesita un bloqueo de pantalla.", Look.WARN) { TextBtn("Activarlo", { act(Do.OpenLockSettings) }) }
    if (from != null) return Note("$name no podrá despertarte todavía: la clave de este celular es nueva y podrás dar permisos ${world.clock.moment(from)}.", Look.WARN)
    Card { SwitchItem("Dejar que $name me despierte", gives, onGives, if (gives) "Te pediremos tu huella o PIN" else "Podrás darle permiso después", Icons.AlarmClock) }
    if (!gives) return
    if (open) AllowEditor(world, settings, onChange) else Card {
        Item("Horario y límites", "De ${world.clock.range(settings.startMin, settings.endMin)}, hasta ${settings.nowPerDay} avisos y ${settings.alarmsPerDay} alarmas al día", icon = Icons.Settings, opens = true) { open = true }
    }
}

/** Both compare a number by phone or in person, so that nobody else can take the invitation. */
@Composable
fun ConfirmScreen(world: World, person: String, act: Act) {
    val link = world.account.linking.firstOrNull { it.person == person }
    val friend = world.friend(person)
    val name = world.nameOf(person)
    var number by rememberSaveable { mutableStateOf<Int?>(null) }
    var gives by rememberSaveable { mutableStateOf(true) }
    var settings by rememberSettings(world.newSettings())
    if (friend != null) return Detail("Vincular", act, close = true) {
        Empty(Icons.CircleCheck, "Tú y $name ya tienen un vínculo", if (friend.iAllow != null) "$name ya puede despertarte." else "$name todavía no puede despertarte: falta tu permiso.") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (friend.iAllow == null) Btn("Dar permiso", { act(Do.Go(Route.Allow(person))) }, Modifier.fillMaxWidth())
                Btn("Ver ficha", { act(Do.Go(Route.Person(person))) }, Modifier.fillMaxWidth(), if (friend.iAllow == null) Kind.PLAIN else Kind.MAIN)
            }
        }
    }
    if (link == null) return Detail("Vincular", act, close = true) {
        Empty(Icons.CircleX, "La vinculación se anuló", "El número elegido no era, o alguien la canceló. Hace falta otra invitación.") { Btn("Volver a Amigos", { act(Do.Go(Route.Friends)) }) }
    }
    if (link.state == LinkState.UNKNOWN) return Detail("Vincular", act, close = true, bottom = { Btn("Quitar el vínculo", { act(Do.Unlink(person)); act(Do.Back) }, Modifier.fillMaxWidth(), Kind.DANGER) }) {
        Empty(Icons.CircleX, "Hay que actualizar la app", "Esta versión no entiende cómo está este vínculo. Mientras tanto, $name no puede despertarte.")
    }
    if (link.state != LinkState.CONFIRM_HERE) return Detail("Vincular", act, close = true, bottom = { Btn("No conozco a esta persona", { act(Do.Unlink(person)); act(Do.Back) }, Modifier.fillMaxWidth(), Kind.DANGER) }) {
        Txt("Dile este número a $name", Modifier.fillMaxWidth(), Type.heading, align = TextAlign.Center)
        Card { Txt("${link.match ?: "…"}", Modifier.fillMaxWidth().padding(vertical = 28.dp), Type.hourHuge, align = TextAlign.Center) }
        Txt("Llámale o escríbele. $name tiene que elegirlo entre tres. Si se equivoca, se anula y hay que empezar otra vez.", Modifier.padding(horizontal = 4.dp), color = palette.ink2)
        Loading("Esperando a que $name lo confirme")
    }
    val chosen = number
    Detail("Vincular", act, close = true, bottom = {
        Problem(world.problem)
        if (chosen != null) Btn(
            "Confirmar el $chosen", { act(Do.Confirm(person, chosen, settings.takeIf { gives && canAllow(world) })) }, Modifier.fillMaxWidth(), busy = world.busy, enabled = settings.startMin != settings.endMin,
        )
        Btn("No conozco a esta persona", { act(Do.Unlink(person)); act(Do.Back) }, Modifier.fillMaxWidth(), Kind.DANGER)
    }) {
        Txt("¿Qué número te dice $name?", Modifier.fillMaxWidth(), Type.heading, align = TextAlign.Center)
        Txt("Pregúntale por llamada o en persona qué número ve. Si no es quien esperas, recházalo.", Modifier.fillMaxWidth(), color = palette.ink2, align = TextAlign.Center)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for (option in link.matchOptions.orEmpty()) {
                val on = option == chosen
                val shape = RoundedCornerShape(20.dp)
                Box(
                    Modifier.weight(1f).height(92.dp).clip(shape).background(if (on) palette.accentSoft else palette.card).border(if (on) 2.dp else 1.dp, if (on) palette.accent else palette.line, shape)
                        .selectable(on, role = Role.RadioButton) { number = option },
                    contentAlignment = Alignment.Center,
                ) { Txt("$option", style = Type.hourBig, color = if (on) palette.accentText else palette.ink, lines = 1) }
            }
        }
        if (chosen != null) Gives(world, name, gives, { gives = it }, settings, act) { settings = it }
    }
}

/** In a box so that it can be changed in the tests, where there is no camera. */
typealias Reader = @Composable (Modifier, (String) -> Unit) -> Unit

@Composable
fun ScanScreen(world: World, act: Act, reader: Reader = { modifier, onRead -> Camera(modifier, onRead) }) = Detail("Leer un QR", act) {
    Txt("Apunta al código que te muestran. La imagen no sale de este celular.", Modifier.padding(horizontal = 4.dp), color = palette.ink2)
    Problem(world.problem)
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(palette.well)) { reader(Modifier.fillMaxWidth()) { act(Do.Read(it)) } }
    Btn("Escribir el código", { act(Do.Go(Route.EnterCode)) }, Modifier.fillMaxWidth(), Kind.PLAIN, Icons.Keyboard)
}
