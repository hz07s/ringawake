package app.ringawake.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.ringawake.Act
import app.ringawake.Do
import app.ringawake.Route
import app.ringawake.core.Mode
import app.ringawake.logic.Look
import app.ringawake.logic.Start
import app.ringawake.logic.World
import app.ringawake.logic.after
import app.ringawake.logic.asksHere
import app.ringawake.logic.checkOf
import app.ringawake.logic.healthText
import app.ringawake.logic.lookOf
import app.ringawake.logic.toFix
import app.ringawake.logic.worst
import app.ringawake.logic.count
import app.ringawake.ring.Check
import app.ringawake.ring.Guide
import app.ringawake.ring.Health
import app.ringawake.ring.Screen
import app.ringawake.ui.Btn
import app.ringawake.ui.Card
import app.ringawake.ui.Detail
import app.ringawake.ui.FactRow
import app.ringawake.ui.Glyph
import app.ringawake.ui.Heading
import app.ringawake.ui.Icons
import app.ringawake.ui.Item
import app.ringawake.ui.Kind
import app.ringawake.ui.Loading
import app.ringawake.ui.Note
import app.ringawake.ui.Pill
import app.ringawake.ui.Rows
import app.ringawake.ui.Txt
import app.ringawake.ui.Type
import app.ringawake.ui.palette

/** Short, one permission at a time and saying what each one is for. Everything can be skipped, and no account is needed. */
@Composable
fun Welcome(world: World, act: Act) {
    var step by rememberSaveable { mutableStateOf(Start.HELLO) }
    var before by rememberSaveable { mutableStateOf(emptyList<Start>()) }
    fun next() { before = before + step; step = world.after(step) }
    fun leave() = act(Do.SetTaste(world.taste.copy(welcomed = true)))
    BackHandler(before.isNotEmpty()) { step = before.last(); before = before.dropLast(1) }
    val check = world.checkOf(step)
    val done = check?.health == Health.OK
    when (step) {
        Start.HELLO -> Page(
            Icons.AlarmClock, "Despierta a tiempo", "Alarmas propias que suenan aunque el celular esté en silencio, y amigos a los que autorizas para despertarte.",
            { Btn("Empezar", ::next, Modifier.fillMaxWidth(), enabled = world.checks != null, busy = world.checks == null) },
        ) {
            FactRow(Icons.WifiOff, "Tus alarmas funcionan sin internet y sin cuenta.")
            FactRow(Icons.ShieldCheck, "Nadie puede despertarte sin tu permiso, y lo quitas cuando quieras.")
            FactRow(Icons.Smartphone, "Ahora vamos a dejar listo este celular. Son un par de ajustes.")
        }
        Start.NOTIFICATIONS -> Permission(
            Icons.Bell, "Permitir notificaciones", "Con ellas aparece el botón «Apagar» cuando suena una alarma. No se usan para publicidad.", done,
            // Said no twice: the system does not ask again, and it has to be done in its settings.
            { act(if (world.asksNotifications) Do.AskNotifications else Do.OpenSettings(Screen.NOTIFICATIONS)) }, ::next, if (world.asksNotifications) "Permitir" else "Abrir el ajuste",
        )
        Start.EXACT -> Permission(
            Icons.Clock, "Permitir alarmas exactas", "Sin este permiso, Android no deja que una alarma suene a su hora.", done, { act(Do.OpenSettings(Screen.EXACT_ALARM)) }, ::next,
        )
        Start.SCREEN -> Permission(
            Icons.Smartphone, "Mostrar la alarma en la pantalla", "Enciende la pantalla y muestra «Apagar» aunque el celular esté bloqueado.", done, { act(Do.OpenSettings(Screen.FULL_SCREEN)) }, ::next,
        )
        Start.BATTERY -> Permission(
            Icons.BatteryCharging, "Sin restricciones de batería", "El ahorro de batería puede cerrar la app de noche. Busca RingAwake en la lista y elige «Sin restricciones» o «No optimizar».",
            done, { act(Do.OpenSettings(Screen.BATTERY)) }, ::next,
        )
        Start.BRAND -> Page(
            Icons.Settings, "Un paso más en tu ${world.guide.brand}", "Esta marca cierra las apps que no conoce. Android no nos deja comprobar todos estos ajustes, así que revísalos uno por uno.",
            { Btn("Ya los revisé", ::next, Modifier.fillMaxWidth()); Btn("Hacerlo después", ::next, Modifier.fillMaxWidth(), Kind.PLAIN) },
        ) { Steps(world.guide, act) }
        Start.TRY -> Page(
            Icons.Timer, "Pruébala", "Toca el botón, bloquea el celular y espera. Debe sonar y encender la pantalla.",
            { Btn("Continuar", ::next, Modifier.fillMaxWidth()) },
        ) { TryIt(world, act) }
        Start.END -> Page(
            if (world.toFix() > 0) Icons.AlarmClock else Icons.CircleCheck, if (world.toFix() > 0) "Ya puedes empezar" else "Todo listo para empezar",
            "Puedes usarla solo como despertador, o crear una cuenta para despertar a tus amigos y que te despierten.",
            {
                if (world.hasServer) Btn("Crear una cuenta", { leave(); act(Do.Go(Route.SignUp)) }, Modifier.fillMaxWidth())
                Btn(if (world.hasServer) "Usarla sin cuenta" else "Empezar", ::leave, Modifier.fillMaxWidth(), if (world.hasServer) Kind.PLAIN else Kind.MAIN)
            },
        ) {
            if (world.toFix() > 0) Note("Quedó pendiente: ${count(world.toFix(), "ajuste", "ajustes")}. Está en Ajustes, «¿Puede sonar?».", Look.WARN)
        }
    }
}

@Composable
private fun Permission(icon: ImageVector, title: String, text: String, done: Boolean, ask: () -> Unit, next: () -> Unit, button: String = "Abrir el ajuste") = Page(
    icon, title, text,
    {
        if (done) Btn("Continuar", next, Modifier.fillMaxWidth()) else {
            Btn(button, ask, Modifier.fillMaxWidth())
            Btn("Ahora no", next, Modifier.fillMaxWidth(), Kind.PLAIN)
        }
    },
) { if (done) Note("Listo, ya está permitido.", Look.OK, loud = true) }

@Composable
private fun Page(icon: ImageVector, title: String, text: String, bottom: @Composable ColumnScope.() -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().safeDrawingPadding().semantics { paneTitle = title }, horizontalAlignment = Alignment.CenterHorizontally) {
        Column(
            Modifier.weight(1f).widthIn(max = 520.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, top = 48.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(Modifier.size(60.dp).clip(RoundedCornerShape(19.dp)).background(palette.accent), contentAlignment = Alignment.Center) { Glyph(icon, size = 28.dp, color = palette.onAccent) }
            Txt(title, Modifier.semantics { heading() }, Type.title)
            Txt(text, style = Type.lead, color = palette.ink2)
            content()
        }
        Column(Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = bottom)
    }
}

@Composable
private fun TryIt(world: World, act: Act) {
    val waiting = world.rows.any { it.alarm.group == app.ringawake.core.AlarmEngine.NAP && it.phase == app.ringawake.core.Phase.PENDING && it.alarm.at - world.now < 15_000 }
    if (world.scene.mode == Mode.RINGING) Btn("Apagar", { act(Do.StopRinging) }, Modifier.fillMaxWidth())
    else Btn(if (waiting) "Sonará en unos segundos" else "Probar en 10 segundos", { act(Do.TryRinging) }, Modifier.fillMaxWidth(), Kind.PLAIN, Icons.Timer, enabled = !waiting)
}

/** «¿Puede sonar?»: what this phone lets be known, without calling good what could not be read. */
@Composable
fun Checkup(world: World, act: Act) = Detail("¿Puede sonar?", act, bottom = { TryIt(world, act) }) {
    val checks = world.checks
    if (checks == null) {
        Loading("Revisando este celular")
        return@Detail
    }
    val worst = world.worst()
    val unknown = checks.count { it.health == Health.UNKNOWN }
    Card {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when {
                worst != null -> {
                    val n = world.toFix()
                    Pill(if (n == 1) "Falta 1 ajuste" else "Faltan $n ajustes", lookOf(worst.health), icon = Icons.TriangleAlert)
                    Txt(worst.name, Modifier.semantics { heading() }, Type.titleSmall)
                    Txt(worst.detail, color = palette.ink2)
                    if (worst.screen != null) Btn(if (world.asksHere(worst)) "Permitir" else "Abrir el ajuste", { act(fix(world, worst)) }, Modifier.fillMaxWidth())
                }
                unknown > 0 -> {
                    Pill("Falta comprobar $unknown", Look.PLAIN, icon = Icons.Info)
                    Txt("Lo que se puede leer está bien", Modifier.semantics { heading() }, Type.titleSmall)
                    Txt("Android no deja comprobar lo demás desde la app. Revísalo abajo.", color = palette.ink2)
                }
                else -> {
                    Pill("Sin problemas", Look.OK, icon = Icons.CircleCheck)
                    Txt("Este celular está bien ajustado", Modifier.semantics { heading() }, Type.titleSmall)
                    Txt("Pruébala con el celular bloqueado: es la única forma de comprobarlo.", color = palette.ink2)
                }
            }
        }
    }
    Rows(checks) { check ->
        val icon = when (check.health) {
            Health.OK -> Icons.CircleCheck
            Health.WARNING, Health.BROKEN -> Icons.TriangleAlert
            Health.UNKNOWN -> Icons.Info
        }
        Item(
            check.name, check.detail, leading = { Glyph(icon, Modifier.semantics { contentDescription = healthText(check.health) }, color = palette.of(lookOf(check.health))) },
            opens = check.screen != null && check.health != Health.OK, onClickLabel = "Abrir el ajuste",
            onClick = if (check.screen != null && check.health != Health.OK) ({ act(fix(world, check)) }) else null,
        )
    }
    Card { Item("Guía para ${world.guide.brand}", "Los ajustes propios de esta marca", icon = Icons.Smartphone, opens = true) { act(Do.Go(Route.Guide)) } }
}

private fun fix(world: World, check: Check): Do = if (world.asksHere(check)) Do.AskNotifications else Do.OpenSettings(check.screen ?: Screen.APP)

@Composable
fun GuideScreen(world: World, act: Act) = Detail(world.guide.brand, act) {
    Txt(
        if (world.guide.strict) "Esta marca cierra las apps que no conoce. Sin estos pasos, una alarma podría no sonar." else "Con esto, el ahorro de batería no cerrará la app.",
        Modifier.padding(horizontal = 4.dp), color = palette.ink2,
    )
    Heading("Paso a paso")
    Steps(world.guide, act)
    Note("Los nombres pueden cambiar un poco según la versión de tu celular.")
}

@Composable
private fun Steps(guide: Guide, act: Act) = Rows(guide.steps.withIndex().toList()) { (i, step) ->
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Txt("${i + 1}", style = Type.strong, color = palette.accentText)
            Txt(step.text, Modifier.weight(1f))
        }
        val screen = step.screen
        if (screen != null) Btn("Abrir el ajuste", { act(Do.OpenSettings(screen)) }, Modifier.fillMaxWidth(), Kind.PLAIN, small = true)
    }
}
