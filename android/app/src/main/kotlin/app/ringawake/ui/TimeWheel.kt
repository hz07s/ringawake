package app.ringawake.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.ringawake.logic.hhmm
import app.ringawake.logic.minutesOf
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop

private val ROW = 62.dp

/** Turns of the wheel in each direction: nobody reaches the end. */
private const val TURNS = 400

/**
 * Hour and minute that turn. With TalkBack each one is a slider, and there is always the keyboard for whoever finds it easier.
 * [time] is always «HH:MM» of 24 hours.
 */
@Composable
fun TimeWheel(time: String, hours24: Boolean, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    val minutes = minutesOf(time)
    // While one wheel turns, the other may have moved too.
    val current by rememberUpdatedState(minutes)
    var writing by rememberSaveable { mutableStateOf(false) }
    fun hour(value: Int) = onChange(hhmm(value * 60 + current % 60))
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(ROW * 3), contentAlignment = Alignment.Center) {
            Card(Modifier.height(ROW + 6.dp)) {}
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (hours24) Wheel("Hora", 24, minutes / 60, { "%02d".format(it) }) { hour(it) }
                else Wheel("Hora", 12, minutes / 60 % 12, { "${if (it == 0) 12 else it}" }) { hour(it + current / 60 / 12 * 12) }
                Txt(":", Modifier.clearAndSetSemantics {}.padding(horizontal = 4.dp), wheelStyle())
                Wheel("Minutos", 60, minutes % 60, { "%02d".format(it) }) { onChange(hhmm(current / 60 * 60 + it)) }
            }
        }
        if (!hours24) Segments(listOf(0 to "a. m.", 1 to "p. m."), minutes / 60 / 12, { half -> onChange(hhmm(minutes % (12 * 60) + half * 12 * 60)) }, Modifier.padding(top = 4.dp))
        TextBtn("Escribir la hora", { writing = true })
    }
    if (writing) WriteTime(time, { writing = false }, onChange)
}

/** Of a fixed size: it is already the biggest thing on the screen, and has to fit. */
@Composable
private fun wheelStyle() = with(LocalDensity.current) { Type.hourBig.copy(fontSize = 46.dp.toSp(), lineHeight = 52.dp.toSp()) }

@Composable
private fun Wheel(what: String, count: Int, value: Int, show: (Int) -> String, onChange: (Int) -> Unit) {
    val list = rememberLazyListState(TURNS / 2 * count + value)
    val haptic = LocalHapticFeedback.current
    val change by rememberUpdatedState(onChange)
    val half = with(LocalDensity.current) { ROW.toPx() / 2 }
    val middle by remember { derivedStateOf { list.firstVisibleItemIndex + if (list.firstVisibleItemScrollOffset > half) 1 else 0 } }
    LaunchedEffect(list) {
        snapshotFlow { middle }.distinctUntilChanged().drop(1).collect {
            haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
            if (list.isScrollInProgress) change(it % count)
        }
    }
    // Changed from outside, for example by writing it.
    LaunchedEffect(value) { if (!list.isScrollInProgress && middle % count != value) list.scrollToItem(middle - middle % count + value) }
    LazyColumn(
        Modifier.width(92.dp).height(ROW * 3).clearAndSetSemantics {
            contentDescription = what
            stateDescription = show(value)
            progressBarRangeInfo = ProgressBarRangeInfo(value.toFloat(), 0f..(count - 1f), count - 2)
            setProgress { change(it.roundToInt().coerceIn(0, count - 1)); true }
        },
        list, contentPadding = PaddingValues(vertical = ROW), flingBehavior = rememberSnapFlingBehavior(list), horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        items(TURNS * count) { i ->
            val chosen = i == middle
            Box(Modifier.fillMaxWidth().height(ROW), contentAlignment = Alignment.Center) {
                val style = wheelStyle()
                if (chosen) Txt(show(i % count), style = style, lines = 1)
                else Txt(show(i % count), style = with(LocalDensity.current) { style.copy(fontSize = 28.dp.toSp()) }, color = palette.ink3, lines = 1)
            }
        }
    }
}

@Composable
private fun WriteTime(time: String, onClose: () -> Unit, onChange: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val read = readTime(text)
    fun done() { if (read != null) { onChange(read); onClose() } }
    Ask("Escribir la hora", onClose, yes = "Listo", enabled = read != null, onYes = { read?.let(onChange) }) {
        Field(
            "Hora en formato de 24 horas", text, { text = it.filter { c -> c.isDigit() || c == ':' }.take(5) }, hint = time, style = Type.hour,
            note = "Por ejemplo, 630 o 18:45.", options = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done), actions = KeyboardActions { done() }, first = true,
        )
    }
}

/** «7», «730», «0730», «7:30». */
fun readTime(text: String): String? {
    val (hour, minute) = if (':' in text) text.substringBefore(':') to text.substringAfter(':') else if (text.length <= 2) text to "00" else text.dropLast(2) to text.takeLast(2)
    val h = hour.toIntOrNull()?.takeIf { it in 0..23 } ?: return null
    val m = minute.toIntOrNull()?.takeIf { it in 0..59 && minute.length == 2 } ?: return null
    return hhmm(h * 60 + m)
}
