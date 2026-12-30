package app.ringawake

import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import app.ringawake.logic.colorsOf
import app.ringawake.logic.ownColor
import app.ringawake.ring.KeeperJob
import app.ringawake.ring.RingController
import app.ringawake.ring.RingHost
import app.ringawake.sync.android.Fcm
import app.ringawake.sync.android.PushReceiver
import app.ringawake.sync.android.Sync
import app.ringawake.sync.android.SyncConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The system also starts the process only to ring or to receive a message, even before the first unlock: here there is nothing that
 * needs a screen or what is encrypted.
 */
class App : Application(), RingHost {
    lateinit var prefs: Prefs
        private set

    /** Null in a build without a server: only one's own alarms. */
    var sync: Sync? = null
        private set
    var hasPush = false
        private set
    lateinit var notify: Notify
        private set

    /** Whether some screen of the app is being looked at. */
    var seen = false
        private set

    private val colors = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        notify = Notify(this)
        registerActivityLifecycleCallbacks(Watcher())
        if (BuildConfig.SERVER.isEmpty()) {
            KeeperJob.schedule(this)
            return
        }
        val push = receiver()
        hasPush = push != null
        sync = Sync.start(this, SyncConfig(BuildConfig.SERVER, push)) { notify.tell(it, seen) }.also { sync ->
            colors.launch { sync.account.state.map { colorsOf(it) }.distinctUntilChanged().collect { if (it.isNotEmpty()) prefs.colors = it } }
        }
    }

    /** The values of Firebase belong to each build (`app.properties`), never to the repository. */
    private fun receiver(): PushReceiver? = debugPush() ?: with(BuildConfig.FCM.split("|")) { if (size == 4 && all { it.isNotEmpty() }) Fcm(this@App, get(0), get(1), get(2), get(3)) else null }

    // --- For `ring`, at once and without a network --------------------------------------------------------

    override fun callerName(sender: String?): String? = sender?.let { prefs.book.names[it] ?: sync?.nameOf(it) }
    override fun about(alarmId: String): String? = sync?.textOf(alarmId)
    override fun aloud(alarmId: String): String? = sync?.aloud(alarmId)
    override fun toTell() {
        sync?.toTell()
    }

    override fun alarmScreen() = AlarmActivity::class.java
    override fun openApp(): PendingIntent = open(null)

    /** [to]: the screen on which it opens. */
    fun open(to: Route?): PendingIntent = PendingIntent.getActivity(
        this, to?.hashCode() ?: 0, Intent(this, MainActivity::class.java).apply { if (to != null) putExtra(MainActivity.TO, encode(to)) }, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** What an alarm is for, also one's own. */
    fun aboutHere(alarmId: String): String? = RingController.of(this).nameOf(alarmId.substringBefore('@')) ?: about(alarmId)

    /** The same one that this person has in the rest of the app. Before the first unlock the list is closed: then, the one of the last time. */
    fun colorOf(person: String): Int = sync?.account?.state?.value?.let { colorsOf(it)[person] } ?: prefs.colors[person] ?: ownColor(person)

    private inner class Watcher : ActivityLifecycleCallbacks {
        private var started = 0
        override fun onActivityStarted(activity: Activity) { if (activity is MainActivity) seen = ++started > 0 }
        override fun onActivityStopped(activity: Activity) { if (activity is MainActivity) seen = --started > 0 }
        override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }
}
