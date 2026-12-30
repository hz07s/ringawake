package app.ringawake.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.ringawake.Act
import app.ringawake.Do
import app.ringawake.Route
import app.ringawake.logic.World
import app.ringawake.sync.LinkState
import app.ringawake.ui.Ask
import app.ringawake.ui.Btn
import app.ringawake.ui.Field
import app.ringawake.ui.Icons
import app.ringawake.ui.Kind
import app.ringawake.ui.Message
import app.ringawake.ui.NavBar
import app.ringawake.ui.palette

/** The whole app: only what [world] says, and nothing is done here but asking for it with [act]. */
@Composable
fun Root(stack: List<Route>, world: World, act: Act, reader: Reader = { modifier, onRead -> Camera(modifier, onRead) }) {
    val route = stack.last()
    val holder = rememberSaveableStateHolder()
    // What was being written in a screen that was closed does not come back when it is opened again.
    val alive = remember { mutableSetOf<String>() }
    LaunchedEffect(stack) {
        val keys = stack.mapTo(HashSet()) { it.toString() }
        (alive - keys).forEach { holder.removeState(it) }
        alive.retainAll(keys)
        alive.addAll(keys)
    }
    Column(Modifier.fillMaxSize().background(palette.bg)) {
        Box(Modifier.weight(1f)) {
            holder.SaveableStateProvider(route.toString()) { Show(route, world, act, reader) }
            val said = world.said
            if (said != null) Message(
                said, act, Modifier.align(Alignment.BottomCenter).then(if (route.isTab) Modifier else Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)).padding(bottom = 72.dp)).padding(bottom = 10.dp),
            )
        }
        if (route.isTab) NavBar(route, act, waiting(world))
    }
    val calling = world.calling
    if (calling != null) Number(world, calling, act)
}

/** What waits for an answer about friends. */
private fun waiting(world: World) = world.account.friends.count { it.suspended } + world.account.linking.count { it.state == LinkState.CONFIRM_HERE }

@Composable
fun Show(route: Route, world: World, act: Act, reader: Reader = { modifier, onRead -> Camera(modifier, onRead) }) = when (route) {
    Route.Alarms -> AlarmsTab(world, act)
    Route.Friends -> FriendsTab(world, act)
    Route.Activity -> ActivityTab(world, act)
    Route.Settings -> SettingsTab(world, act)
    Route.Welcome -> Welcome(world, act)
    Route.Checkup -> Checkup(world, act)
    Route.Guide -> GuideScreen(world, act)
    Route.Alarm -> FormScreen(world, act)
    is Route.Sound -> SoundScreen(world, route.of, act)
    Route.Nap -> NapScreen(world, act)
    is Route.Incoming -> IncomingScreen(world, route.alarm, act)
    is Route.Wake -> WakeScreen(world, route.people, act)
    is Route.Track -> TrackScreen(world, route.alarm, act)
    is Route.TrackGroup -> TrackGroupScreen(world, route.group, act)
    Route.SignUp -> SignUp(world, act)
    Route.SignIn -> SignIn(world, act)
    is Route.Person -> PersonScreen(world, route.person, act)
    is Route.Allow -> AllowScreen(world, route.person, act)
    is Route.EditGroup -> GroupScreen(world, route.group, act)
    Route.Invite -> InviteScreen(world, act)
    Route.EnterCode -> EnterCode(world, act)
    Route.Scan -> ScanScreen(world, act, reader)
    is Route.Invitation -> InvitationScreen(world, route.secret, act)
    is Route.Confirm -> ConfirmScreen(world, route.person, act)
    Route.Sessions -> SessionsScreen(world, act)
    Route.Elsewhere -> ElsewhereScreen(world, act)
    Route.Blocked -> BlockedScreen(world, act)
    Route.Privacy -> PrivacyScreen(act)
    Route.Licenses -> LicensesScreen(act)
}

/** Only the first time: the number stays on this phone (D17). */
@Composable
private fun Number(world: World, person: String, act: Act) {
    var text by rememberSaveable(person) { mutableStateOf("") }
    val name = world.nameOf(person)
    Ask("Llamar a $name", { act(Do.EndCall) }, "RingAwake no tiene su número. Escríbelo o elígelo una vez y quedará guardado solo en este celular.", yes = "Llamar", enabled = text.any(Char::isDigit), onYes = {
        act(Do.SetPhone(person, text))
        act(Do.Call(person))
    }) {
        Field("Teléfono", text, { text = it.take(24) }, options = KeyboardOptions(keyboardType = KeyboardType.Phone))
        Btn("Elegir de mis contactos", { act(Do.PickPhone(person)) }, Modifier.fillMaxWidth(), Kind.PLAIN, Icons.Contact)
    }
}
