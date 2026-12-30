package app.ringawake.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.ringawake.Act
import app.ringawake.Do
import app.ringawake.Route
import app.ringawake.logic.Look
import app.ringawake.logic.Said
import kotlinx.coroutines.delay

/** On a tablet the lines do not get endless. */
private val WIDEST = 600.dp

/** A main tab: big title and, at the right, its action. The bar of below belongs to whoever shows it. */
@Composable
fun Tab(title: String, action: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) = Body(title, content) {
    Row(
        Modifier.widthIn(max = WIDEST).fillMaxWidth().heightIn(min = 60.dp).padding(start = 20.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Txt(title, Modifier.weight(1f).semantics { heading() }, Type.title)
        action?.invoke()
    }
}

/** A screen that opens over another one. [close]: an X, for what is being made and could be lost. */
@Composable
fun Detail(
    title: String, act: Act, close: Boolean = false, onBack: () -> Unit = { act(Do.Back) }, action: (@Composable () -> Unit)? = null, bottom: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) = Body(title, content, bottom) {
    Row(
        Modifier.widthIn(max = WIDEST).fillMaxWidth().heightIn(min = 60.dp).padding(start = 6.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBtn(if (close) Icons.X else Icons.ChevronLeft, if (close) "Cerrar" else "Atrás", onBack)
        Txt(title, Modifier.weight(1f).semantics { heading() }, Type.titleSmall)
        action?.invoke()
    }
}

@Composable
private fun Body(title: String, content: @Composable ColumnScope.() -> Unit, bottom: (@Composable ColumnScope.() -> Unit)? = null, bar: @Composable () -> Unit) {
    Column(
        // The title of the pane is what TalkBack says on arriving.
        Modifier.fillMaxSize().semantics { paneTitle = title }.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        bar()
        Column(
            Modifier.weight(1f).widthIn(max = WIDEST).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(top = 4.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp), content = content,
        )
        if (bottom != null) Column(
            Modifier.widthIn(max = WIDEST).fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)).padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp), content = bottom,
        )
    }
}

private val TABS = listOf(
    Triple(Route.Alarms, "Alarmas", Icons.AlarmClock), Triple(Route.Friends, "Amigos", Icons.Users), null, Triple(Route.Activity, "Actividad", Icons.History),
    Triple(Route.Settings, "Ajustes", Icons.Settings),
)

@Composable
fun NavBar(at: Route, act: Act, waiting: Int = 0) {
    val colors = palette
    Column(Modifier.fillMaxWidth().background(colors.card), horizontalAlignment = Alignment.CenterHorizontally) {
        Divider()
        Row(
            Modifier.widthIn(max = WIDEST).fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                .heightIn(min = 72.dp).padding(horizontal = 6.dp, vertical = 6.dp).selectableGroup(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (tab in TABS) {
                if (tab == null) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Box(
                            Modifier.size(56.dp, 52.dp).clip(RoundedCornerShape(17.dp)).background(colors.accent)
                                .clickable(role = Role.Button) { act(Do.NewAlarm()) }.semantics { contentDescription = "Nueva alarma" },
                            contentAlignment = Alignment.Center,
                        ) { Glyph(Icons.Plus, size = 24.dp, color = colors.onAccent) }
                    }
                } else {
                    val (route, name, icon) = tab
                    val on = route == at
                    val pending = route == Route.Friends && waiting > 0
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).selectable(on, role = Role.Tab) { act(Do.Go(route)) }.heightIn(min = 56.dp).padding(vertical = 4.dp)
                            .semantics { if (pending) contentDescription = "$name, $waiting por revisar" },
                        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box {
                            Glyph(icon, size = 22.dp, color = if (on) colors.accentText else colors.ink2)
                            if (pending) Box(Modifier.align(Alignment.TopEnd).size(8.dp).clip(RoundedCornerShape(4.dp)).background(colors.bad))
                        }
                        Txt(name, style = navStyle(), color = if (on) colors.accentText else colors.ink2, align = TextAlign.Center, lines = 1)
                    }
                }
            }
        }
    }
}

/** Five names share the width: they grow only as far as they fit, as the system does with its own bars. */
@Composable
private fun navStyle(): TextStyle {
    val scale = LocalDensity.current.fontScale
    return if (scale <= NAV_MOST) Type.nav else Type.nav.copy(fontSize = Type.nav.fontSize * (NAV_MOST / scale), lineHeight = Type.nav.lineHeight * (NAV_MOST / scale))
}

private const val NAV_MOST = 1.25f

/** What was just done, over everything. It leaves by itself, later for whoever needs more time. */
@Composable
fun Message(said: Said, act: Act, modifier: Modifier = Modifier) {
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(said.id) {
        val usual = if (said.undo) 7_000L else 4_000L
        delay(accessibility?.calculateRecommendedTimeoutMillis(usual, containsText = true, containsControls = said.undo) ?: usual)
        act(Do.Heard(said.id))
    }
    val dark = palette.dark
    val ink = if (dark) Color(0xFF0E1420) else Color.White
    Row(
        modifier.widthIn(max = WIDEST).fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(16.dp)).background(if (dark) Color(0xFFF0F3F9) else Color(0xFF161B26))
            .heightIn(min = 54.dp).padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Txt(said.text, Modifier.weight(1f).padding(vertical = 8.dp), color = ink)
        if (said.undo) TextBtn("Deshacer", { act(Do.UndoDelete) }, color = if (dark) Color(0xFF00655D) else Color(0xFF7FE0D5))
    }
}

/** A question that stops everything. For what cannot be undone, or needs one more choice. */
@Composable
fun Ask(
    title: String, onClose: () -> Unit, text: String? = null, yes: String? = null, no: String = "Cancelar", danger: Boolean = false, enabled: Boolean = true, onYes: () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit = {},
) {
    Dialog(onClose) {
        Column(
            Modifier.widthIn(max = 420.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(palette.card).semantics { paneTitle = title }
                .verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Txt(title, Modifier.semantics { heading() }, Type.heading)
            if (text != null) Txt(text, color = palette.ink2)
            content()
            if (yes != null) Sides({ Btn(no, onClose, it, Kind.PLAIN) }) { Btn(yes, { onClose(); onYes() }, it, if (danger) Kind.DANGER else Kind.MAIN, enabled = enabled) }
            else Btn(no, onClose, Modifier.fillMaxWidth(), Kind.PLAIN)
        }
    }
}

/** What happened with the last thing that was tried, where one is looking. */
@Composable
fun Problem(text: String?, modifier: Modifier = Modifier) {
    if (text != null) Note(text, Look.BAD, modifier, loud = true)
}

@Composable
fun FactRow(icon: ImageVector, text: String) = Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Glyph(icon, Modifier.padding(top = 1.dp), 18.dp, palette.accentText)
    Txt(text, Modifier.weight(1f), color = palette.ink2)
}
