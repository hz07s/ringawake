package app.ringawake.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.ringawake.R
import app.ringawake.logic.Accent
import app.ringawake.logic.Look
import app.ringawake.logic.Theme

/** The same colors as web/src/theme.css, each one with enough contrast on its background. */
@Immutable
data class Palette(
    val dark: Boolean,
    val bg: Color, val card: Color, val raised: Color, val well: Color, val input: Color,
    val ink: Color, val ink2: Color, val ink3: Color,
    val line: Color, val edge: Color,
    /** Border of what can be pressed or written: 3:1 against its background. */
    val field: Color,
    val ok: Color, val okSoft: Color, val warn: Color, val warnSoft: Color, val bad: Color, val badSoft: Color,
    val accent: Color, val onAccent: Color, val accentSoft: Color, val accentText: Color,
) {
    fun of(look: Look): Color = when (look) {
        Look.PLAIN -> ink2
        Look.ACCENT -> accentText
        Look.OK -> ok
        Look.WARN -> warn
        Look.BAD -> bad
    }

    fun soft(look: Look): Color = when (look) {
        Look.PLAIN -> well
        Look.ACCENT -> accentSoft
        Look.OK -> okSoft
        Look.WARN -> warnSoft
        Look.BAD -> badSoft
    }

    companion object {
        /** Background of each person, under white letters. */
        val PEOPLE = listOf(Color(0xFF2F5FC4), Color(0xFF1C7A63), Color(0xFFA8483C), Color(0xFF7A5A18), Color(0xFF7048A8), Color(0xFF505C70))

        /** Accent, what goes on it, its soft background and its text. */
        private fun colorsOf(accent: Accent, dark: Boolean): List<Color> = when (accent) {
            Accent.TEAL -> if (dark) listOf(0xFF4FD0C2, 0xFF00201D, 0xFF123632, 0xFF7FE0D5) else listOf(0xFF00786F, 0xFFFFFFFF, 0xFFD9F1EE, 0xFF00655D)
            Accent.BLUE -> if (dark) listOf(0xFF7AA2FF, 0xFF061233, 0xFF1B2A4D, 0xFF9DBAFF) else listOf(0xFF1F5EFF, 0xFFFFFFFF, 0xFFE5ECFF, 0xFF174AD1)
            Accent.CORAL -> if (dark) listOf(0xFFFF8A70, 0xFF2C0A03, 0xFF40211A, 0xFFFFA995) else listOf(0xFFC93A20, 0xFFFFFFFF, 0xFFFDE6E1, 0xFFA82D16)
            Accent.NEUTRAL -> if (dark) listOf(0xFFF0F3F9, 0xFF0B0D12, 0xFF2A303C, 0xFFF0F3F9) else listOf(0xFF161B26, 0xFFFFFFFF, 0xFFE3E6EC, 0xFF161B26)
        }.map { Color(it) }

        fun accentOf(accent: Accent, dark: Boolean): Color = colorsOf(accent, dark)[0]

        fun of(accent: Accent, dark: Boolean): Palette {
            val (main, on, soft, text) = colorsOf(accent, dark)
            return if (dark) {
                Palette(
                    dark = true, bg = Color(0xFF0B0D12), card = Color(0xFF151921), raised = Color(0xFF262C38), well = Color(0xFF1C212B), input = Color(0xFF1C212B),
                    ink = Color(0xFFF0F3F9), ink2 = Color(0xFFB0B8C8), ink3 = Color(0xFF8F99AC), line = Color(0xFF232935), edge = Color(0xFF333B4A), field = Color(0xFF6B7588),
                    ok = Color(0xFF6FD49B), okSoft = Color(0xFF143324), warn = Color(0xFFF0BD68), warnSoft = Color(0xFF382A12), bad = Color(0xFFFF9D94), badSoft = Color(0xFF3D1C1A),
                    accent = main, onAccent = on, accentSoft = soft, accentText = text,
                )
            } else {
                Palette(
                    dark = false, bg = Color(0xFFF1F3F7), card = Color(0xFFFFFFFF), raised = Color(0xFFFFFFFF), well = Color(0xFFE6E9EF), input = Color(0xFFFFFFFF),
                    ink = Color(0xFF0E1420), ink2 = Color(0xFF4E586B), ink3 = Color(0xFF5F697C), line = Color(0xFFE3E7EE), edge = Color(0xFFD3D9E3), field = Color(0xFF858FA1),
                    ok = Color(0xFF13733F), okSoft = Color(0xFFDDF3E6), warn = Color(0xFF8A5200), warnSoft = Color(0xFFFDEED3), bad = Color(0xFFB3261E), badSoft = Color(0xFFFCE5E3),
                    accent = main, onAccent = on, accentSoft = soft, accentText = text,
                )
            }
        }
    }
}

/** One variable file for every weight. */
@OptIn(ExperimentalTextApi::class)
val Geist = FontFamily(
    listOf(400, 500, 550, 600, 650).map { Font(R.font.geist, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it))) },
)

/** Sizes of the approved design. Everything grows with the letter of the phone. */
object Type {
    private fun style(size: Double, weight: Int, spacing: Double = 0.0, line: Double = 1.35) =
        TextStyle(fontFamily = Geist, fontWeight = FontWeight(weight), fontSize = size.sp, lineHeight = (size * line).sp, letterSpacing = spacing.em, fontFeatureSettings = "tnum")

    val body = style(15.0, 400, line = 1.4)
    val lead = style(17.0, 400, line = 1.4)
    val small = style(14.0, 400, line = 1.4)
    val strong = style(15.0, 550, line = 1.4)
    val label = style(14.0, 600, line = 1.4)
    val button = style(16.0, 600, line = 1.25)
    val buttonSmall = style(14.5, 600, line = 1.25)
    val pill = style(13.0, 550)
    val nav = style(12.0, 550, line = 1.25)
    val title = style(26.0, 650, -.03, 1.2)
    val titleSmall = style(18.0, 600, -.015, 1.25)
    val heading = style(22.0, 650, -.02, 1.25)
    val hourHuge = style(64.0, 550, -.045, 1.0)
    val hourBig = style(35.0, 550, -.04, 1.1)
    val hour = style(26.0, 550, -.04, 1.1)
    val code = style(34.0, 600, .02, 1.15)
}

val LocalPalette = staticCompositionLocalOf { Palette.of(Accent.TEAL, false) }
val palette: Palette @Composable get() = LocalPalette.current

@Composable
fun isDark(theme: Theme): Boolean = when (theme) {
    Theme.SYSTEM -> isSystemInDarkTheme()
    Theme.LIGHT -> false
    Theme.DARK -> true
}

@Composable
fun AppTheme(accent: Accent = Accent.TEAL, dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val colors = remember(accent, dark) { Palette.of(accent, dark) }
    MaterialTheme(colorScheme = remember(colors) { colors.material() }, typography = TYPOGRAPHY) {
        CompositionLocalProvider(LocalPalette provides colors, LocalContentColor provides colors.ink, content = content)
    }
}

/** For the few pieces that come from Material: the calendar, the ripple and the handles of the text. */
private fun Palette.material(): ColorScheme {
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = accent, onPrimary = onAccent, primaryContainer = accentSoft, onPrimaryContainer = accentText, secondary = accent, onSecondary = onAccent,
        secondaryContainer = accentSoft, onSecondaryContainer = accentText, background = bg, onBackground = ink, surface = card, onSurface = ink, surfaceVariant = well,
        onSurfaceVariant = ink2, surfaceContainer = card, surfaceContainerHigh = card, surfaceContainerHighest = well, surfaceContainerLow = card, surfaceContainerLowest = card,
        outline = field, outlineVariant = line, error = bad, errorContainer = badSoft, onErrorContainer = bad,
    )
}

private val TYPOGRAPHY = Typography().run {
    copy(
        headlineLarge = headlineLarge.copy(fontFamily = Geist), headlineMedium = headlineMedium.copy(fontFamily = Geist), titleLarge = titleLarge.copy(fontFamily = Geist),
        titleMedium = titleMedium.copy(fontFamily = Geist), titleSmall = titleSmall.copy(fontFamily = Geist), bodyLarge = Type.body, bodyMedium = Type.small,
        bodySmall = bodySmall.copy(fontFamily = Geist), labelLarge = Type.buttonSmall, labelMedium = labelMedium.copy(fontFamily = Geist), labelSmall = labelSmall.copy(fontFamily = Geist),
    )
}
