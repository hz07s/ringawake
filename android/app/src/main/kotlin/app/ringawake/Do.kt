package app.ringawake

import app.ringawake.core.Insistence
import app.ringawake.core.Style
import app.ringawake.logic.Form
import app.ringawake.logic.Group
import app.ringawake.logic.Taste
import app.ringawake.ring.Screen
import app.ringawake.sync.RepeatChanges
import app.ringawake.sync.Settings
import kotlinx.serialization.Serializable

/** Where one is. Only identifiers: what is shown comes from `World`. */
@Serializable
sealed interface Route {
    @Serializable data object Alarms : Route
    @Serializable data object Friends : Route
    @Serializable data object Activity : Route
    @Serializable data object Settings : Route

    @Serializable data object Welcome : Route
    @Serializable data object Checkup : Route
    @Serializable data object Guide : Route

    /** What it shows is `World.form`. */
    @Serializable data object Alarm : Route
    @Serializable data class Sound(val of: Of) : Route {
        /** The alarm being made, the new ones of one's own, or those of friends on this phone. */
        enum class Of { FORM, MINE, FRIENDS }
    }
    @Serializable data object Nap : Route

    @Serializable data class Incoming(val alarm: String) : Route
    @Serializable data class Wake(val people: List<String>) : Route
    @Serializable data class Track(val alarm: String) : Route
    @Serializable data class TrackGroup(val group: String) : Route

    @Serializable data object SignUp : Route
    @Serializable data object SignIn : Route
    @Serializable data class Person(val person: String) : Route
    @Serializable data class Allow(val person: String) : Route
    @Serializable data class EditGroup(val group: String?) : Route
    @Serializable data object Invite : Route
    @Serializable data object EnterCode : Route
    @Serializable data object Scan : Route
    @Serializable data class Invitation(val secret: String) : Route
    @Serializable data class Confirm(val person: String) : Route

    @Serializable data object Sessions : Route
    @Serializable data object Elsewhere : Route
    @Serializable data object Blocked : Route
    @Serializable data object Privacy : Route
    @Serializable data object Licenses : Route

    val isTab get() = this == Alarms || this == Friends || this == Activity || this == Settings
}

/** Everything that can be asked for from a screen. The screens do nothing else. */
sealed interface Do {
    // Moving around.
    data class Go(val to: Route) : Do
    data object Back : Do

    /** Forgets the message at the bottom, and the last problem. */
    data class Heard(val id: Long) : Do
    data object ClearProblem : Do

    // This phone.
    data class SetTaste(val taste: Taste) : Do
    data object AskNotifications : Do
    data class OpenSettings(val screen: Screen) : Do
    data object OpenLockSettings : Do
    data object CheckAgain : Do

    /** Rings for real in 10 seconds. */
    data object TryRinging : Do
    data class Sample(val style: Style?) : Do
    data object PickTone : Do

    // What rings now.
    data object StopRinging : Do
    data object ImAwake : Do

    // One's own alarms.
    data class NewAlarm(val friends: List<String> = emptyList(), val me: Boolean = friends.isEmpty()) : Do
    data class EditOwn(val id: String) : Do
    data class EditSent(val alarm: String) : Do
    data class Change(val form: Form) : Do
    data object SaveForm : Do
    data class Enable(val id: String, val on: Boolean) : Do
    data class Skip(val id: String) : Do
    data class Unskip(val id: String) : Do
    data class Delete(val id: String) : Do
    data object UndoDelete : Do
    data class Nap(val minutes: Int) : Do
    data class EndNap(val id: String) : Do
    data class SetSound(val of: Route.Sound.Of, val style: Style, val insistence: Insistence) : Do

    /** Whether it can still be read. */
    data class TryTone(val tone: String?) : Do

    // Those that friends set for me.
    data class Accept(val alarm: String) : Do
    data class Decline(val alarm: String) : Do
    data class SkipFriend(val alarm: String) : Do
    data class UnskipFriend(val alarm: String) : Do

    // Waking others up.
    data class LookAt(val people: List<String>) : Do
    data class WakeNow(val people: List<String>, val text: String) : Do
    data class Cancel(val alarms: List<String>) : Do
    data class Call(val person: String) : Do

    /** The question about their number is closed. */
    data object EndCall : Do
    data class SetPhone(val person: String, val number: String?) : Do
    data class PickPhone(val person: String) : Do

    // Account.
    data class SignUp(val name: String) : Do
    data object StartSignIn : Do
    data class Rename(val name: String) : Do
    data object SignOut : Do
    data object DeleteAccount : Do
    data object UnderstoodClosed : Do
    data object Refresh : Do
    data object LoadDevices : Do
    data class CloseDevice(val device: String) : Do

    /** Whatever was read, pasted or written: the app finds out what it is. */
    data class Read(val text: String) : Do
    data object ApproveLogin : Do
    data object ForgetLogin : Do
    data class SetRepeatChanges(val value: RepeatChanges) : Do
    data class SetNowTotal(val most: Int) : Do

    // Linking.
    data class MakeInvite(val again: Boolean = false) : Do
    data object RenewQr : Do
    data class CancelInvite(val invite: String) : Do
    data class Share(val text: String) : Do
    data class Copy(val text: String) : Do
    data class LookInvitation(val secret: String) : Do
    data class AcceptInvitation(val secret: String, val allow: Settings?) : Do
    data class Confirm(val person: String, val number: Int, val allow: Settings?) : Do

    // What each friend may do.
    data class Allow(val person: String, val settings: Settings) : Do
    data class Renew(val person: String) : Do
    data class Trust(val person: String) : Do
    data class Resume(val person: String) : Do
    data object ResumeAll : Do

    // Restricting: at once and without a network. `until` null: until it is removed.
    data class Pause(val person: String, val until: Long?) : Do
    data class PauseAll(val until: Long?) : Do
    data object CutAll : Do
    data class Revoke(val person: String) : Do
    data class Unlink(val person: String) : Do
    data class Block(val person: String) : Do
    data class Unblock(val person: String) : Do

    // Only on this phone.
    data class Nickname(val person: String, val name: String?) : Do
    data class SaveGroup(val group: Group) : Do
    data class RemoveGroup(val id: String) : Do
    data class ReadNotice(val notice: String) : Do
}

typealias Act = (Do) -> Unit
