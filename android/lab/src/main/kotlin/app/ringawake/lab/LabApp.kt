package app.ringawake.lab

import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Process
import android.os.UserManager
import android.util.Log
import app.ringawake.core.Alarm
import app.ringawake.core.FOREVER
import app.ringawake.core.Insistence
import app.ringawake.core.Kind
import app.ringawake.core.MINUTE
import app.ringawake.core.NightTrial
import app.ringawake.core.Order
import app.ringawake.core.Permission
import app.ringawake.core.PutResult
import app.ringawake.core.SECOND
import app.ringawake.core.Style
import app.ringawake.core.Wake
import app.ringawake.ring.RingController
import app.ringawake.ring.RingHost
import kotlin.random.Random

/** Nothing heavy here: the system also starts it only to ring, even before the first unlock. */
open class LabApp : Application(), RingHost {
    /** The final app reads it from storage that is closed before the first unlock; here it does the same without having one. */
    override fun callerName(sender: String?): String? =
        if (sender == Lab.FRIEND && getSystemService(UserManager::class.java).isUserUnlocked) "tu amigo de prueba" else null

    override fun openApp(): PendingIntent =
        PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
}

/** What the laboratory can ask for. The screen and adb use the same. */
class Lab(context: Context) {
    val ring = RingController.of(context)

    /** There is no server here: the orders are not sent, they only say that the friend was silenced or revoked. */
    fun allow() {
        ring.remote.orders().forEach { ring.remote.removeOrder(it.seq) }
        ring.allow(FRIEND, Permission())
    }

    /** The friend of the tests may ring from the start, unless it was removed here. */
    private fun ready() {
        if (ring.remote.permissions()[FRIEND] == null && !revoked()) allow()
    }

    private fun revoked() = ring.remote.orders().any { it.type == Order.Type.REVOKE }

    /** 0: not silenced. */
    fun mutedUntil(): Long = if (revoked()) FOREVER else ring.remote.permissions()[FRIEND]?.pausedUntil ?: 0

    fun ringIn(ms: Long, volume: Int, insistence: Insistence = Insistence()) {
        ready()
        val at = ring.state.now() + ms
        ring.put(Alarm(id = "try:$at", at = at, group = TRY, sender = FRIEND, insistence = insistence, style = Style(volume = volume)))
    }

    /** The same entrance that the message of a friend will use. */
    fun ringNow(volume: Int, id: String = "now:${ring.state.now()}", style: Style = Style(volume = volume)): PutResult {
        ready()
        return ring.put(Alarm(id = id, at = ring.state.now(), kind = Kind.NOW, group = TRY, sender = FRIEND, style = style), Wake.MESSAGE)
    }

    fun night(from: Long, to: Long, style: Style, count: Int = NightTrial.COUNT) {
        ready()
        stopNight()
        NightTrial.plan("$NIGHT${ring.state.now()}", from, to, style, count, Random.Default).forEach { ring.put(it, Wake.APP) }
    }

    fun stopNight() = nights().forEach { ring.cancelGroup(it) }

    private fun nights() = ring.rows().mapNotNull { it.alarm.group }.filter { it.startsWith(NIGHT) }.distinct()

    companion object {
        const val TRY = "try"
        const val FRIEND = "friend"
        const val NIGHT = "night:"
    }
}

/**
 *     adb shell am broadcast -n app.ringawake.lab/.AdbReceiver -a now|in|night|stop|awake|revoke|unmute|report|kill --ei seconds 10
 */
class AdbReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val lab = Lab(context)
        val seconds = intent.getIntExtra("seconds", 10)
        val volume = intent.getIntExtra("volume", 80)
        val result = goAsync()
        lab.ring.post {
            try {
                when (intent.action) {
                    "now" -> Log.i(TAG, "now: ${lab.ringNow(volume, intent.getStringExtra("id") ?: "now:${lab.ring.state.now()}")}")
                    // Short rounds, to see all of them in a minute.
                    "in" -> lab.ringIn(
                        seconds * SECOND, volume,
                        if (intent.getBooleanExtra("short", false)) Insistence(3, 10 * SECOND, 5 * SECOND, 2, 10 * SECOND, 10 * SECOND) else Insistence(),
                    )
                    "night" -> {
                        val from = lab.ring.state.now() + MINUTE
                        val style = if (intent.getBooleanExtra("quiet", false)) Style(sound = false) else Style(volume = 5, vibrate = false)
                        lab.night(from, from + seconds * SECOND, style, intent.getIntExtra("count", NightTrial.COUNT))
                    }
                    "stop" -> lab.ring.stop()
                    "awake" -> lab.ring.awake()
                    "revoke" -> lab.ring.revoke(Lab.FRIEND)
                    "unmute" -> lab.allow()
                    "report" -> Report.of(context, lab.ring).lines().forEach { Log.i(TAG, it) }
                    "kill" -> Process.killProcess(Process.myPid())
                }
            } finally {
                result.finish()
            }
        }
    }

    private companion object {
        const val TAG = "RingAwakeLab"
    }
}
