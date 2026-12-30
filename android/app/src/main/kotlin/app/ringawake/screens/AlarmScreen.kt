package app.ringawake.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.ringawake.core.Mode
import app.ringawake.logic.Clock
import app.ringawake.logic.Face
import app.ringawake.ui.Avatar
import app.ringawake.ui.Txt
import app.ringawake.ui.Type

// Always dark, whatever the theme: it is seen in the middle of the night.
private val BACK = Color(0xFF05070B)
private val INK = Color(0xFFF4F6FB)
private val DIM = Color(0xFFB4BCCB)
private val LINE = Color(0xFF586174)

/**
 * For whoever is half asleep: the hour, who it is and one enormous button in the same place always. «Apagar» is one press, never
 * a slide, and nothing is asked before.
 */
@Composable
fun AlarmScreen(face: Face, clock: Clock, onStop: () -> Unit, onAwake: () -> Unit, onSnooze: () -> Unit, onMute: () -> Unit, onClose: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().background(BACK).safeDrawingPadding().semantics { paneTitle = "Alarma" }) {
        val flat = maxHeight < 480.dp && maxWidth > maxHeight
        val tall = if (flat) 120.dp else (maxHeight * .27f).coerceIn(120.dp, 188.dp)
        if (flat) Row(Modifier.fillMaxSize().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            About(face, clock, Modifier.weight(1f).fillMaxHeight())
            Buttons(face, tall, Modifier.weight(1f), onStop, onAwake, onSnooze, onMute, onClose)
        } else Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).padding(top = 16.dp, bottom = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            About(face, clock, Modifier.weight(1f).fillMaxWidth())
            Buttons(face, tall, Modifier.widthIn(max = 480.dp).fillMaxWidth(), onStop, onAwake, onSnooze, onMute, onClose)
        }
    }
}

/** If it does not fit, this is what moves: the buttons stay. */
@Composable
private fun About(face: Face, clock: Clock, modifier: Modifier) = Column(
    modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    BoxWithConstraints(contentAlignment = Alignment.Center) {
        // As big as the width lets it be, so it does not depend on the size of the letter.
        val size = with(LocalDensity.current) { (maxWidth * .32f).coerceAtMost(132.dp).toSp() }
        val time = clock.time(clock.now)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(time.substringBefore(' '), color = INK, style = Type.hourHuge.copy(fontSize = size, lineHeight = size), maxLines = 1)
            if (' ' in time) Txt(time.substringAfter(' '), style = Type.heading, color = DIM)
        }
    }
    if (face.people.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy((-14).dp)) {
        for ((name, color) in face.people.take(3)) Avatar(name ?: "?", color, 64.dp, ring = BACK)
    }
    Column(
        Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Assertive }, verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Txt(face.title, Modifier.semantics { heading() }, Type.heading, INK, TextAlign.Center)
        if (face.text != null) Txt(face.text, style = Type.lead, color = INK, align = TextAlign.Center)
    }
    // Apart from what is announced: with its seconds, TalkBack would never stop talking.
    if (face.foot != null) Txt(face.foot, Modifier.widthIn(max = 320.dp), Type.lead, DIM, TextAlign.Center)
}

@Composable
private fun Buttons(face: Face, tall: Dp, modifier: Modifier, onStop: () -> Unit, onAwake: () -> Unit, onSnooze: () -> Unit, onMute: () -> Unit, onClose: () -> Unit) =
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (face.mode) {
            Mode.RINGING, Mode.HELD, Mode.PAUSED -> Big("Apagar", 46.dp, tall, onStop)
            Mode.CHECKING -> Big("Sí, ya desperté", 32.dp, tall, onAwake)
            Mode.WAITING -> Big("Ya desperté", 32.dp, tall, onAwake)
            Mode.SNOOZED -> Big("Quitar", 38.dp, tall, onStop)
            else -> Unit
        }
        if (face.snooze != null) Outlined("Posponer ${face.snooze} min", onSnooze)
        // Apart and thin, so that it is not touched instead of turning it off.
        if (face.mute != null) Outlined(face.mute, onMute)
        if (face.mode == Mode.WAITING && face.mute == null || face.mode == Mode.SNOOZED) Outlined("Cerrar", onClose)
    }

@Composable
private fun Big(text: String, letter: Dp, tall: Dp, onClick: () -> Unit) {
    val shape = RoundedCornerShape(36.dp)
    Box(
        // First for TalkBack: it is what one looks for with the eyes closed.
        Modifier.fillMaxWidth().semantics { traversalIndex = -1f }.clip(shape).background(Color.White).clickable(role = Role.Button, onClick = onClick).heightIn(min = tall).padding(16.dp),
        contentAlignment = Alignment.Center,
    ) {
        val size = with(LocalDensity.current) { letter.toSp() }
        Text(text, color = Color(0xFF0A0D14), style = Type.title.copy(fontSize = size, lineHeight = size * 1.15f), textAlign = TextAlign.Center)
    }
}

@Composable
private fun Outlined(text: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Box(
        Modifier.fillMaxWidth().clip(shape).border(BorderStroke(1.dp, LINE), shape).clickable(role = Role.Button, onClick = onClick).heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) { Txt(text, style = Type.button, color = INK, align = TextAlign.Center) }
}
