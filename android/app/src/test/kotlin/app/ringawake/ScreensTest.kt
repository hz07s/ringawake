package app.ringawake

import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.ringawake.Samples.ALONE
import app.ringawake.Samples.FULL
import app.ringawake.Samples.linking
import app.ringawake.core.Mode
import app.ringawake.logic.Accent
import app.ringawake.logic.Form
import app.ringawake.logic.WEEKDAYS
import app.ringawake.logic.World
import app.ringawake.logic.faceOf
import app.ringawake.screens.AlarmScreen
import app.ringawake.screens.Root
import app.ringawake.sync.LinkState
import app.ringawake.ui.AppTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The screens with a world made by hand: what they show, what they ask for, and whether everybody can use them. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreensTest {
    @get:Rule val compose = createComposeRule()

    private val done = mutableListOf<Do>()
    private var stack by mutableStateOf(listOf<Route>(Route.Alarms))
    private var world by mutableStateOf(ALONE)
    private var dark by mutableStateOf(false)
    private var scale by mutableStateOf(1f)

    /** Without the camera, that does not exist here. */
    private fun start(route: Route, first: World) {
        show(route, first)
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(scale)) {
                AppTheme(world.taste.accent, dark) { key(stack, scale) { Root(stack, world, { done += it }, { _, _ -> }) } }
            }
        }
    }

    private fun show(route: Route, next: World) {
        stack = if (route.isTab) listOf(route) else listOf(Route.Alarms, route)
        world = next
    }

    private fun press(text: String) = compose.onNode(hasText(text) and hasClickAction()).performScrollToIfNeeded().performClick()
    private fun androidx.compose.ui.test.SemanticsNodeInteraction.performScrollToIfNeeded() = apply { runCatching { performScrollTo() } }

    // --- Main paths ---------------------------------------------------------------------------------------------------

    @Test fun `an own alarm is skipped, turned off and opened`() {
        start(Route.Alarms, ALONE)
        press("Saltar solo mañana")
        compose.onNodeWithContentDescription("Alarma de las 06:30").performClick()
        press("Editar")
        assertEquals(listOf(Do.Skip("redes"), Do.Enable("redes", false), Do.EditOwn("redes")), done)
    }

    @Test fun `with a day already skipped there is no other to skip`() {
        val days = Samples.NETWORKS.copy(skip = "2026-12-30")
        start(Route.Alarms, ALONE.copy(owns = listOf(days), rows = listOf(Samples.pending(days, Samples.at("2026-12-31T06:30")))))
        compose.onNodeWithText("Volver a activar").assertExists()
        compose.onAllNodesWithText("Saltar solo", substring = true).assertCountEquals(0)
    }

    @Test fun `without an address of Google it is said that friends do not arrive at the moment`() {
        start(Route.Settings, FULL.copy(reachable = false))
        compose.onNodeWithText("todavía no puede recibir avisos al momento", substring = true).assertExists()
        show(Route.Settings, FULL)
        compose.onAllNodesWithText("avisos al momento:", substring = true).assertCountEquals(0)
    }

    @Test fun `turning off from the list is one press and asks nothing`() {
        start(Route.Alarms, FULL.copy(scene = Samples.scene(Mode.RINGING)))
        press("Apagar")
        assertEquals(listOf<Do>(Do.StopRinging), done)
    }

    @Test fun `the hour can be changed with TalkBack`() {
        start(Route.Alarm, ALONE.copy(form = Form(time = "06:30")))
        compose.onNodeWithContentDescription("Hora").performSemanticsAction(SemanticsActions.SetProgress) { it(9f) }
        assertEquals("09:30", (done.last() as Do.Change).form.time)
    }

    @Test fun `what cannot be is said and is not saved`() {
        start(Route.Alarm, FULL.copy(form = Samples.FORM.copy(date = "2026-12-28")))
        compose.onNodeWithText("ya pasaron", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Guardar para los dos").assertIsNotEnabled()
    }

    @Test fun `out of their schedule nobody is ready, but it can be tried`() {
        start(Route.Friends, FULL)
        compose.onAllNodesWithText("Fuera de su horario, 05:00 a 22:00", substring = true)[0].assertIsDisplayed()
        compose.onAllNodesWithText("Listo", substring = true).assertCountEquals(0)
        compose.onAllNodes(hasText("Despertar") and hasClickAction())[0].assertIsEnabled()
        show(Route.Wake(listOf("beto")), FULL)
        compose.onAllNodesWithText("Listo", substring = true).assertCountEquals(0)
        show(Route.Wake(listOf("beto")), FULL.copy(clock = Samples.DAY))
        compose.onNodeWithText("Listo").assertExists()
        compose.onAllNodesWithText("Fuera de su horario", substring = true).assertCountEquals(0)
    }

    @Test fun `the colors are kept where they can be read before unlocking`() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        Prefs(context).colors = mapOf("p_1" to 3, "p_2" to 0)
        assertEquals(mapOf("p_1" to 3, "p_2" to 0), Prefs(context).colors)
    }

    @Test fun `waking somebody up sends what was written`() {
        start(Route.Wake(listOf("beto")), FULL)
        compose.onNodeWithContentDescription("Mensaje").performScrollTo().performTextInput("Ya es hora")
        compose.onNode(hasText("Despertar a Beto") and hasClickAction()).performClick()
        assertEquals(Do.WakeNow(listOf("beto"), "Ya es hora"), done.last())
    }

    @Test fun `cancelling asks first and says that it may still ring`() {
        start(Route.Track("s1"), FULL)
        press("Cancelar")
        compose.onNodeWithText("Hasta que su celular lo confirme, todavía puede sonar.").assertIsDisplayed()
        press("Sí, cancelar")
        assertEquals(Do.Cancel(listOf("s1")), done.last())
    }

    @Test fun `offline it is said of when what is seen is`() {
        start(Route.Track("s1"), FULL.copy(online = false))
        compose.onNodeWithText("Esto es lo último que se supo", substring = true).assertExists()
    }

    @Test fun `a proposal is accepted or declined, and declining asks`() {
        start(Route.Incoming("i3"), FULL)
        press("Aceptar")
        assertEquals(Do.Accept("i3"), done.last())
        press("Rechazar")
        compose.onNodeWithText("¿Rechazar esta alarma?").assertIsDisplayed()
    }

    @Test fun `the number is chosen before confirming`() {
        start(Route.Confirm("ines"), FULL.linking(LinkState.CONFIRM_HERE))
        compose.onNodeWithText("Confirmar el 47").assertDoesNotExist()
        press("47")
        press("Confirmar el 47")
        val confirm = done.last() as Do.Confirm
        assertEquals(47, confirm.number)
        assertEquals(300, confirm.allow!!.startMin)
    }

    @Test fun `without a screen lock no permission can be given`() {
        start(Route.Allow("beto"), FULL.copy(screenLock = false))
        compose.onNode(hasText("Dar permiso") and hasClickAction()).assertIsNotEnabled()
    }

    @Test fun `the start asks for one permission at a time and can be skipped`() {
        start(Route.Welcome, ALONE.copy(checks = Samples.BROKEN, asksNotifications = true))
        press("Empezar")
        press("Permitir")
        assertEquals(Do.AskNotifications, done.last())
        press("Ahora no")
        compose.onNodeWithText("Sin restricciones de batería").assertExists()
    }

    @Test fun `cutting everything is two presses away`() {
        start(Route.Friends, FULL)
        press("Pausar a todos")
        press("Cortar todo")
        assertEquals(Do.CutAll, done.last())
    }

    // --- Alarm screen ---------------------------------------------------------------------------------------------------------

    private var mode by mutableStateOf(Mode.RINGING)
    private var sender by mutableStateOf<String?>("ana")

    private fun ring() = compose.setContent {
        DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(scale)) {
            AppTheme(dark = true) {
                val face = faceOf(Samples.scene(mode, sender, Samples.NOW + 300_000), Samples.CLOCK, true, { "Ana" }, { null }, { Samples.FULL.colors.getValue("ana") })
                AlarmScreen(face, Samples.CLOCK, { done += Do.StopRinging }, { done += Do.ImAwake }, { done += Do.Back }, {}, {})
            }
        }
    }

    @Test fun `turning it off is one press, and only one's own can be snoozed`() {
        ring()
        compose.onNodeWithText("Posponer", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Apagar").performClick()
        assertEquals(listOf<Do>(Do.StopRinging), done)
        sender = null
        compose.onNodeWithText("Posponer 10 min").assertIsDisplayed()
        mode = Mode.WAITING
        compose.onNodeWithText("Ya desperté").performClick()
        assertEquals(Do.ImAwake, done.last())
    }

    @Test fun `what only vibrates in a call is turned off with the same button`() {
        mode = Mode.HELD
        ring()
        compose.onNodeWithText("Posponer", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Apagar").performClick()
        assertEquals(listOf<Do>(Do.StopRinging), done)
    }

    @Test fun `if their phone could not be looked at, it is said and one can go on`() {
        start(Route.Wake(listOf("ana")), FULL.copy(cards = mapOf("ana" to null)))
        compose.onNodeWithText("No se pudo consultar su celular. Puedes intentarlo igual.").assertExists()
        compose.onAllNodesWithText("Consultando", substring = true).assertCountEquals(0)
        compose.onNode(hasText("Despertar a", substring = true) and hasClickAction()).assertIsEnabled()
    }

    @Test fun `a tone that can no longer be read is said where it is chosen`() {
        val world = FULL.copy(friendRings = FULL.friendRings.first.copy(tone = "content://gone") to FULL.friendRings.second)
        start(Route.Sound(Route.Sound.Of.FRIENDS), world.copy(lostTone = "content://gone"))
        compose.onNodeWithText("Ya no se puede leer: sonaría «Clásico». Elige otro.").assertExists()
        assertEquals(Do.TryTone("content://gone"), done.first())
        show(Route.Sound(Route.Sound.Of.FRIENDS), world)
        compose.onNodeWithText("Si falta, suena «Clásico»").assertExists()
    }

    @Test fun `an account that could not be read is not told as closed from another place`() {
        for (route in listOf(Route.Alarms, Route.Friends)) {
            if (route == Route.Alarms) start(route, ALONE.copy(account = app.ringawake.sync.State(app.ringawake.sync.Stage.UNREADABLE))) else show(route, world)
            compose.onNodeWithText("No se pudo leer tu cuenta", substring = true).assertExists()
            compose.onAllNodesWithText("otro aparato", substring = true).assertCountEquals(0)
        }
        press("Entendido")
        assertEquals(Do.UnderstoodClosed, done.last())
    }

    @Test fun `with the biggest letter the buttons of the alarm are still there`() {
        scale = 2f
        ring()
        for (each in listOf(Mode.RINGING, Mode.HELD, Mode.PAUSED, Mode.CHECKING, Mode.WAITING)) {
            mode = each
            compose.onNode(hasText("Apagar") or hasText("despert", substring = true) and hasClickAction()).assertIsDisplayed()
            compose.onRoot().captureRoboImage("capturas/200-alarma-${each.name.lowercase()}.png")
        }
    }

    @Test fun `photographs of the alarm`() {
        ring()
        for ((who, name) in listOf("ana" to "amigo", null to "propia")) for (each in listOf(Mode.RINGING, Mode.HELD, Mode.PAUSED, Mode.CHECKING, Mode.WAITING, Mode.SNOOZED)) {
            sender = who
            mode = each
            compose.waitForIdle()
            compose.onRoot().captureRoboImage("capturas/alarma-$name-${each.name.lowercase()}.png")
        }
    }

    // --- Everybody ------------------------------------------------------------------------------------------------------------------

    /** Everything that can be pressed says what it is, and a finger hits it. */
    @Test fun `each screen can be used with TalkBack and with one finger`() {
        start(Route.Alarms, FULL)
        val wrong = mutableListOf<String>()
        for (letter in listOf(1f, 2f)) for ((name, screen) in Samples.SCREENS) {
            scale = letter
            show(screen.first, screen.second)
            compose.waitForIdle()
            val density = Density(compose.density.density)
            for (node in compose.onAllNodes(hasClickAction() or SemanticsMatcher.keyIsDefined(SemanticsProperties.ToggleableState)).fetchSemanticsNodes()) {
                val label = labelOf(node)
                if (label.isBlank()) wrong += "$name: something without a name at ${node.boundsInRoot}"
                val (width, height) = with(density) { node.size.width.toDp().value to node.size.height.toDp().value }
                // Seven days share the width of a narrow phone: 45 dp each, and 48 of height.
                if (height < 47.5f || width < if (label in WEEKDAYS) 45f else 47.5f) wrong += "$name ($letter): «$label» is $width x $height"
            }
            if (compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).fetchSemanticsNodes().isEmpty()) wrong += "$name: without a heading"
        }
        assertTrue(wrong.distinct().joinToString("\n"), wrong.isEmpty())
    }

    private fun labelOf(node: SemanticsNode): String =
        (node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + node.children.map(::labelOf)).joinToString(" ").trim()

    @Test fun `photographs in light and dark, and with the letter at 200`() {
        start(Route.Alarms, FULL)
        for ((name, screen) in Samples.SCREENS) for ((folder, night, letter) in listOf(Triple("claro", false, 1f), Triple("oscuro", true, 1f), Triple("200", false, 2f))) {
            dark = night
            scale = letter
            show(screen.first, screen.second)
            compose.waitForIdle()
            compose.onRoot().captureRoboImage("capturas/$folder-$name.png")
        }
    }

    /** All that is under the fold, at once. */
    @Config(qualifiers = "w360dp-h2200dp-xhdpi")
    @Test fun `photographs of what does not fit`() {
        start(Route.Alarms, FULL)
        for ((name, screen) in Samples.SCREENS) for (night in listOf(false, true)) {
            dark = night
            show(screen.first, screen.second)
            compose.waitForIdle()
            compose.onRoot().captureRoboImage("capturas/largo/$name-${if (night) "oscuro" else "claro"}.png")
        }
    }

    /** The narrowest phones, and those with the size of the screen enlarged in the settings. */
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    @Test fun `photographs of a narrow phone`() {
        start(Route.Alarms, FULL)
        for ((name, screen) in Samples.SCREENS) {
            show(screen.first, screen.second)
            compose.waitForIdle()
            compose.onRoot().captureRoboImage("capturas/angosto/$name.png")
        }
    }

    @Test fun `photographs of each color`() {
        start(Route.Alarms, FULL)
        for (accent in Accent.entries) for (night in listOf(false, true)) {
            dark = night
            show(Route.Alarms, FULL.copy(taste = FULL.taste.copy(accent = accent)))
            compose.waitForIdle()
            compose.onRoot().captureRoboImage("capturas/color-${accent.name.lowercase()}-${if (night) "oscuro" else "claro"}.png")
        }
    }
}
