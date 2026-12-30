package app.ringawake.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.ringawake.logic.LETTERS
import app.ringawake.logic.Look
import app.ringawake.logic.WEEKDAYS
import app.ringawake.logic.cut
import app.ringawake.logic.initial
import app.ringawake.logic.points

/** The smallest thing that a finger hits without looking. */
val TOUCH = 48.dp

@Composable
fun Txt(
    text: String, modifier: Modifier = Modifier, style: TextStyle = Type.body, color: Color = palette.ink, align: TextAlign? = null, lines: Int = Int.MAX_VALUE,
) = Text(
    text, modifier, color = color, textAlign = align,
    // Centered, no word stays alone in the last line.
    style = if (align == TextAlign.Center && lines > 1) style.copy(lineBreak = LineBreak.Heading) else style,
    maxLines = lines, overflow = TextOverflow.Ellipsis)

/** Decoration: whatever it means is also written beside it. */
@Composable
fun Glyph(icon: ImageVector, modifier: Modifier = Modifier, size: Dp = 20.dp, color: Color = palette.ink2) = Icon(icon, null, modifier.size(size), color)

/** Whether the letter is so big that what goes side by side has to go one below the other. */
val bigLetter: Boolean @Composable get() = LocalDensity.current.fontScale > 1.4f

// --- Surfaces ---------------------------------------------------------------------------------------------

private val CARD = RoundedCornerShape(20.dp)

@Composable
fun Card(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, label: String? = null, content: @Composable ColumnScope.() -> Unit) {
    val colors = palette
    Column(
        modifier.fillMaxWidth()
            .then(if (colors.dark) Modifier else Modifier.shadow(2.dp, CARD, ambientColor = Color(0x331B2438), spotColor = Color(0x331B2438)))
            .clip(CARD).background(colors.card)
            .then(if (onClick == null) Modifier else Modifier.clickable(onClickLabel = label, role = Role.Button, onClick = onClick)),
        content = content,
    )
}

/** Rows of one card, with a line between them. */
@Composable
fun <T> Rows(items: List<T>, modifier: Modifier = Modifier, row: @Composable (T) -> Unit) {
    if (items.isEmpty()) return
    Card(modifier) {
        items.forEachIndexed { i, item ->
            if (i > 0) Divider()
            row(item)
        }
    }
}

@Composable
fun Divider() = Box(Modifier.fillMaxWidth().height(1.dp).background(palette.line))

/** One line of a card. With [onClick] all of it can be pressed. */
@Composable
fun Item(
    title: String,
    text: String? = null,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    textColor: Color = palette.ink2,
    titleColor: Color = palette.ink,
    /** An arrow: it opens something. */
    opens: Boolean = false,
    /** [trailing] is a small drawing, that fits beside the text with any letter. */
    tiny: Boolean = false,
    onClickLabel: String? = null,
    onClick: (() -> Unit)? = null,
) {
    val below = trailing != null && bigLetter && !tiny
    Row(
        modifier.fillMaxWidth()
            .then(if (onClick == null) Modifier.semantics(mergeDescendants = trailing == null) {} else Modifier.clickable(onClickLabel = onClickLabel, role = Role.Button, onClick = onClick))
            .heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) leading() else if (icon != null) Glyph(icon)
        Column(Modifier.weight(1f)) {
            Txt(title, style = Type.strong, color = titleColor)
            if (text != null) Txt(text, style = Type.small, color = textColor)
            if (below) Box(Modifier.padding(top = 6.dp)) { trailing() }
        }
        if (!below) trailing?.invoke()
        if (opens) Glyph(Icons.ChevronRight, size = 18.dp, color = palette.ink3)
    }
}

@Composable
fun Heading(text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Row(modifier.fillMaxWidth().heightIn(min = 24.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Txt(text, Modifier.weight(1f).semantics { heading() }, Type.label, palette.ink2)
        if (action != null) Box(Modifier.tight()) { action() }
    }
}

/** What is pressed has 48 dp, but only its text takes room: the rest goes over the gaps that are already around it. */
private fun Modifier.tight() = layout { measurable, constraints ->
    val inside = measurable.measure(constraints)
    val spare = if (inside.height >= TOUCH.roundToPx()) SPARE.roundToPx() else 0
    layout(inside.width, inside.height - 2 * spare) { inside.place(0, -spare) }
}

private val SPARE = 11.dp

// --- Buttons ----------------------------------------------------------------------------------------------

enum class Kind { MAIN, PLAIN, SOFT, DANGER }

/** [busy]: it is working and does not take another press. It is said, not only drawn. */
@Composable
fun Btn(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier, kind: Kind = Kind.MAIN, icon: ImageVector? = null, enabled: Boolean = true, busy: Boolean = false,
    small: Boolean = false,
) {
    val colors = palette
    val shape = RoundedCornerShape(if (small) 13.dp else 16.dp)
    val (background, content) = when (kind) {
        Kind.MAIN -> colors.accent to colors.onAccent
        Kind.SOFT -> colors.accentSoft to colors.accentText
        Kind.PLAIN -> colors.raised to colors.ink
        Kind.DANGER -> colors.raised to colors.bad
    }
    val on = enabled && !busy
    Row(
        modifier.then(if (enabled) Modifier else Modifier.alpha(.5f)).clip(shape).background(background)
            .then(if (kind == Kind.PLAIN || kind == Kind.DANGER) Modifier.border(BorderStroke(1.dp, colors.edge), shape) else Modifier)
            .clickable(enabled = on, role = Role.Button, onClick = onClick)
            .semantics { if (busy) stateDescription = "En curso" }
            .heightIn(min = if (small) TOUCH else 54.dp).padding(horizontal = if (small) 14.dp else 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = content, strokeWidth = 2.dp) else if (icon != null) Glyph(icon, size = if (small) 18.dp else 20.dp, color = content)
        Txt(text, style = if (small) Type.buttonSmall else Type.button, color = content, align = TextAlign.Center)
    }
}

@Composable
fun TextBtn(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = palette.accentText, enabled: Boolean = true) {
    Box(
        modifier.clip(RoundedCornerShape(12.dp)).clickable(enabled = enabled, role = Role.Button, onClick = onClick).defaultMinSize(TOUCH, TOUCH).padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) { Txt(text, style = Type.label, color = if (enabled) color else palette.ink3, align = TextAlign.Center) }
}

@Composable
fun IconBtn(icon: ImageVector, description: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = palette.ink, enabled: Boolean = true) {
    Box(
        modifier.size(TOUCH).clip(RoundedCornerShape(14.dp)).alpha(if (enabled) 1f else .4f)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { Glyph(icon, size = 22.dp, color = color) }
}

/** Two buttons side by side, or one below the other when the letter is big. The main one is always the last. [wide]: the first takes what is left. */
@Composable
fun Sides(first: @Composable (Modifier) -> Unit, second: @Composable (Modifier) -> Unit) = Sides(false, first, second)

@Composable
fun Sides(wide: Boolean, first: @Composable (Modifier) -> Unit, second: @Composable (Modifier) -> Unit) {
    if (bigLetter) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        first(Modifier.fillMaxWidth())
        second(Modifier.fillMaxWidth())
    } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        first(Modifier.weight(1f))
        second(if (wide) Modifier else Modifier.weight(1f))
    }
}

// --- Choosing ---------------------------------------------------------------------------------------------

/** Only the drawing: whoever holds it is the one that is pressed. */
@Composable
private fun Knob(on: Boolean) {
    val colors = palette
    Box(Modifier.size(50.dp, 30.dp).clip(CircleShape).background(if (on) colors.accent else colors.field), contentAlignment = Alignment.CenterStart) {
        Box(Modifier.padding(3.dp).offset(x = if (on) 20.dp else 0.dp).size(24.dp).clip(CircleShape).background(if (on) colors.onAccent else Color.White))
    }
}

/** Alone, beside something that opens on its own. [description] says what it turns on. */
@Composable
fun Switch(on: Boolean, description: String, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.sizeIn(minWidth = 56.dp, minHeight = TOUCH).toggleable(on, role = Role.Switch, onValueChange = onChange).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { Knob(on) }
}

@Composable
fun SwitchItem(title: String, on: Boolean, onChange: (Boolean) -> Unit, text: String? = null, icon: ImageVector? = null, enabled: Boolean = true) {
    Item(
        title, text, Modifier.toggleable(on, enabled = enabled, role = Role.Switch, onValueChange = onChange).alpha(if (enabled) 1f else .5f),
        icon = icon, tiny = true, trailing = { Knob(on) },
    )
}

/** One of several, in a card. */
@Composable
fun <T> Options(options: List<Triple<T, String, String?>>, chosen: T, onChoose: (T) -> Unit, modifier: Modifier = Modifier) {
    val colors = palette
    Column(modifier.selectableGroup()) {
        Rows(options) { (value, title, text) ->
            val on = value == chosen
            Item(
                title, text, Modifier.selectable(on, role = Role.RadioButton, onClick = { onChoose(value) }),
                leading = {
                    Box(Modifier.size(22.dp).border(if (on) 7.dp else 2.dp, if (on) colors.accent else colors.field, CircleShape))
                },
            )
        }
    }
}

@Composable
fun <T> Segments(options: List<Pair<T, String>>, chosen: T, onChoose: (T) -> Unit, modifier: Modifier = Modifier) {
    val colors = palette
    val frame = modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(colors.well).padding(3.dp).selectableGroup()

    @Composable
    fun Parts(each: Modifier) {
        for ((value, text) in options) {
            val on = value == chosen
            Box(
                each.heightIn(min = TOUCH).clip(RoundedCornerShape(13.dp)).background(if (on) colors.raised else Color.Transparent)
                    .selectable(on, role = Role.Tab, onClick = { onChoose(value) }).padding(horizontal = 6.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) { Txt(text, style = Type.strong, color = if (on) colors.ink else colors.ink2, align = TextAlign.Center) }
        }
    }
    if (bigLetter) Column(frame) { Parts(Modifier.fillMaxWidth()) } else Row(frame) { Parts(Modifier.weight(1f)) }
}

/** Several of them. */
@Composable
fun <T> Checks(options: List<Triple<T, String, @Composable () -> Unit>>, chosen: Collection<T>, onChange: (T, Boolean) -> Unit) {
    val colors = palette
    Rows(options) { (value, title, leading) ->
        val on = value in chosen
        Item(title, null, Modifier.toggleable(on, role = Role.Checkbox) { onChange(value, it) }, leading = leading, tiny = true, trailing = {
            Box(Modifier.size(24.dp).clip(RoundedCornerShape(8.dp)).background(if (on) colors.accent else Color.Transparent).then(if (on) Modifier else Modifier.border(2.dp, colors.field, RoundedCornerShape(8.dp))), contentAlignment = Alignment.Center) {
                if (on) Glyph(Icons.Check, size = 16.dp, color = colors.onAccent)
            }
        })
    }
}

@Composable
fun Stepper(what: String, value: Int, range: IntRange, onChange: (Int) -> Unit, text: String? = null, shown: String = "$value") {
    val colors = palette
    val words: @Composable (Modifier) -> Unit = {
        Column(it) {
            Txt(what, style = Type.strong)
            if (text != null) Txt(text, style = Type.small, color = colors.ink2)
        }
    }
    val big = bigLetter
    if (big) words(Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp))
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (!big) words(Modifier.weight(1f))
        val back = Modifier.clip(RoundedCornerShape(13.dp)).background(colors.well)
        IconBtn(Icons.Minus, "$what: menos", { onChange(value - 1) }, back, enabled = value > range.first)
        Txt(shown, Modifier.defaultMinSize(minWidth = 40.dp).padding(horizontal = 6.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = "$what: $shown" }, Type.button, align = TextAlign.Center)
        IconBtn(Icons.Plus, "$what: más", { onChange(value + 1) }, back, enabled = value < range.last)
    }
}

/** Seven in a row leave less than 48 dp to each one on a narrow phone: they share all the width, without gaps between them. */
@Composable
fun Days(chosen: Set<Int>, onChange: (Set<Int>) -> Unit, modifier: Modifier = Modifier) {
    val colors = palette
    Card(modifier) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp)) {
            for (day in 1..7) {
                val on = day in chosen
                Box(
                    Modifier.weight(1f).heightIn(min = TOUCH).toggleable(on, role = Role.Checkbox) { onChange(if (on) chosen - day else chosen + day) }
                        .clearAndSetSemantics { contentDescription = WEEKDAYS[day - 1] },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(38.dp).clip(CircleShape).background(if (on) colors.accent else colors.well), contentAlignment = Alignment.Center) {
                        Txt(LETTERS[day - 1], style = Type.strong, color = if (on) colors.onAccent else colors.ink2, lines = 1)
                    }
                }
            }
        }
    }
}

/** A person that can be chosen. With [Role.RadioButton], only one of them at a time. */
@Composable
fun Chip(text: String, on: Boolean, onClick: () -> Unit, leading: (@Composable () -> Unit)? = null, modifier: Modifier = Modifier, role: Role = Role.Checkbox) {
    val colors = palette
    Row(
        modifier.clip(CircleShape).background(if (on) colors.accentSoft else colors.raised).border(if (on) 1.5.dp else 1.dp, if (on) colors.accent else colors.edge, CircleShape)
            .then(if (role == Role.RadioButton) Modifier.selectable(on, role = role, onClick = onClick) else Modifier.toggleable(on, role = role) { onClick() }).heightIn(min = TOUCH).padding(start = if (leading == null) 16.dp else 8.dp, end = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.invoke()
        Txt(text, style = Type.strong, color = if (on) colors.accentText else colors.ink)
    }
}

// --- Writing ----------------------------------------------------------------------------------------------

/** [most]: as many characters as people count. */
@Composable
fun Field(
    label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, hint: String = "", most: Int = 0, error: String? = null, note: String? = null,
    lines: Int = 1, options: KeyboardOptions = KeyboardOptions.Default, actions: KeyboardActions = KeyboardActions.Default, style: TextStyle = Type.body,
    /** It is the only thing in its window: one can write at once. */
    first: Boolean = false,
) {
    val colors = palette
    val focus = remember { FocusRequester() }
    if (first) LaunchedEffect(Unit) { focus.requestFocus() }
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(16.dp)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Txt(label, Modifier.padding(horizontal = 4.dp).clearAndSetSemantics {}, Type.label, colors.ink2)
        BasicTextField(
            value, { onChange(if (most > 0) it.cut(most) else it) },
            Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { focused = it.isFocused }.semantics { contentDescription = label; if (error != null) error(error) },
            textStyle = style.copy(color = colors.ink), singleLine = lines == 1, minLines = lines, maxLines = if (lines == 1) 1 else 6, keyboardOptions = options, keyboardActions = actions,
            cursorBrush = SolidColor(colors.accent),
            decorationBox = { inner ->
                Box(
                    Modifier.clip(shape).background(colors.input)
                        .border(if (focused) 2.dp else 1.dp, if (error != null) colors.bad else if (focused) colors.accent else colors.field, shape)
                        .heightIn(min = 54.dp).padding(horizontal = 16.dp, vertical = 14.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (value.isEmpty() && hint.isNotEmpty()) Txt(hint, Modifier.clearAndSetSemantics {}, style, colors.ink3)
                    inner()
                }
            },
        )
        val below = error ?: note
        // The counter only when it starts to matter.
        val left = if (most > 0 && value.points() >= most * 3 / 4) "${value.points()} de $most" else null
        if (below != null || left != null) Row(Modifier.padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Txt(below.orEmpty(), Modifier.weight(1f), Type.small, if (error != null) colors.bad else colors.ink2)
            if (left != null) Txt(left, style = Type.small, color = colors.ink3)
        }
    }
}

// --- Saying -----------------------------------------------------------------------------------------------

@Composable
fun Pill(text: String, look: Look, modifier: Modifier = Modifier, icon: ImageVector? = null) {
    val colors = palette
    Row(
        modifier.clip(RoundedCornerShape(9.dp)).background(colors.soft(look)).padding(horizontal = 9.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Glyph(icon, size = 14.dp, color = colors.of(look))
        Txt(text, style = Type.pill, color = colors.of(look))
    }
}

/** Something to know, in its place. [loud]: TalkBack says it as soon as it appears. */
@Composable
fun Note(text: String, look: Look = Look.PLAIN, modifier: Modifier = Modifier, title: String? = null, loud: Boolean = false, action: (@Composable () -> Unit)? = null) {
    val colors = palette
    val icon = when (look) {
        Look.OK -> Icons.CircleCheck
        Look.WARN, Look.BAD -> Icons.TriangleAlert
        else -> Icons.Info
    }
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(colors.soft(look)).padding(start = 14.dp, top = 14.dp, end = 14.dp, bottom = if (action == null) 14.dp else 2.dp)) {
        Row(Modifier.semantics(mergeDescendants = true) { if (loud) liveRegion = LiveRegionMode.Polite }, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Glyph(icon, Modifier.padding(top = 1.dp), 18.dp, colors.of(look))
            Column(Modifier.weight(1f)) {
                if (title != null) Txt(title, style = Type.strong, color = colors.of(look))
                Txt(text, style = Type.small, color = if (look == Look.PLAIN) colors.ink2 else colors.ink)
            }
        }
        if (action != null) Row(Modifier.padding(start = 20.dp)) { action() }
    }
}

@Composable
fun Empty(icon: ImageVector, title: String, text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Card(modifier) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(52.dp).clip(RoundedCornerShape(16.dp)).background(palette.accentSoft), contentAlignment = Alignment.Center) { Glyph(icon, size = 24.dp, color = palette.accentText) }
            Spacer(Modifier.height(14.dp))
            Txt(title, Modifier.semantics { heading() }, Type.titleSmall, align = TextAlign.Center)
            Spacer(Modifier.height(4.dp))
            Txt(text, style = Type.body, color = palette.ink2, align = TextAlign.Center)
            if (action != null) {
                Spacer(Modifier.height(18.dp))
                action()
            }
        }
    }
}

@Composable
fun Loading(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(vertical = 24.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(Modifier.size(22.dp), color = palette.accent, strokeWidth = 2.5.dp)
        Txt(text, color = palette.ink2)
    }
}

// --- People -----------------------------------------------------------------------------------------------

/** The name goes beside it, so it says nothing. */
@Composable
fun Avatar(name: String, color: Int, size: Dp = 42.dp, modifier: Modifier = Modifier, ring: Color? = null) {
    Box(
        modifier.size(size).then(if (ring == null) Modifier else Modifier.border(2.dp, ring, CircleShape).padding(2.dp)).clip(CircleShape).background(Palette.PEOPLE[color.mod(Palette.PEOPLE.size)])
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        // The circle does not grow with the letter, so its letter does not either.
        val font = with(LocalDensity.current) { (size * .42f).toSp() }
        Text(initial(name), color = Color.White, style = Type.strong.copy(fontSize = font, lineHeight = font), maxLines = 1)
    }
}

/** Up to three, one over another. */
@Composable
fun Avatars(people: List<Pair<String, Int>>, size: Dp = 30.dp, on: Color = palette.card) {
    Row(Modifier.clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(-(size / 3))) {
        for ((name, color) in people.take(3)) Avatar(name, color, size, ring = if (people.size > 1) on else null)
    }
}

@Composable
fun Gap(height: Dp = 12.dp) = Spacer(Modifier.height(height))

@Composable
fun RowScope.Push() = Spacer(Modifier.weight(1f))

@Composable
fun Space(width: Dp) = Spacer(Modifier.width(width))

/** A piece that opens something when pressed anywhere. */
@Composable
fun Modifier.pressable(onClick: () -> Unit, label: String? = null): Modifier = clickable(onClickLabel = label, role = Role.Button, onClick = onClick)
