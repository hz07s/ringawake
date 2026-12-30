package app.ringawake.sync.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.UserManager
import android.util.Log
import app.ringawake.core.SECOND
import app.ringawake.ring.Diagnosis
import app.ringawake.ring.KeeperJob
import app.ringawake.ring.RingController
import app.ringawake.ring.Texts
import app.ringawake.sync.Account
import app.ringawake.sync.Answer
import app.ringawake.sync.Here
import app.ringawake.sync.News
import app.ringawake.sync.Push
import app.ringawake.sync.Stage
import app.ringawake.sync.Vault
import java.io.File
import java.util.TimeZone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class SyncConfig(
    /** `https://…`, without a path. */
    val server: String,
    /** How messages arrive. Null: they do not, and it depends on asking every few hours. */
    val push: PushReceiver?,
    /** How long the server may take to say if an alarm is allowed (D60). It has to be less than what Google gives to a message. */
    val doubtMs: Long = 8 * SECOND,
)

/**
 * Joins the account with the phone. The `Application` calls [start] in its `onCreate`: the system also starts the process only
 * for a message, even before the first unlock.
 */
class Sync private constructor(private val app: Context, private val config: SyncConfig, private val news: (News) -> Unit) {
    private val ring = RingController.of(app)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val unlocked get() = app.getSystemService(UserManager::class.java).isUserUnlocked

    // Neither goes into a backup: on another phone they would be a lie.
    private val addressFile = File(app.noBackupFilesDir, "push")
    private val vault = Vault(File(app.noBackupFilesDir, "account")) { unlocked }

    private val here = object : Here {
        override fun zone(): String = TimeZone.getDefault().id
        override fun label() = if (Build.MODEL.startsWith(Build.MANUFACTURER, ignoreCase = true)) Build.MODEL else "${Build.MANUFACTURER} ${Build.MODEL}"
        override fun ready() = Diagnosis.permitted(app)
        override fun push(): Push? = if (addressFile.exists()) addressFile.readLines().takeIf { it.size == 2 }?.let { (kind, id) -> Push(kind, id) } else null
    }

    val account = Account(
        ring.remote, vault, config.server, KeystoreApprover(app), here, doubtMs = config.doubtMs,
        doubted = { ms, known -> Log.i(TAG, "In doubt for $ms ms, answered: $known") }, news = { news(it) },
    )

    private fun begin() {
        // Reading the state for the first time opens the database.
        scope.launch { ring.changes.collect { account.refresh() } }
        if (!unlocked) app.registerReceiver(object : BroadcastReceiver() {
            // `BOOT_COMPLETED` can take minutes in a phone that is starting.
            override fun onReceive(context: Context, intent: Intent) {
                app.unregisterReceiver(this)
                scope.launch { account.refresh() }
            }
        }, IntentFilter(Intent.ACTION_USER_UNLOCKED))
        scope.launch {
            account.state.map { it.stage }.distinctUntilChanged().collect { stage ->
                when (stage) {
                    Stage.LOCKED -> Unit
                    Stage.OPEN -> {
                        config.push?.start(this@Sync)
                        SyncJob.everyFewHours(app)
                    }
                    Stage.NONE, Stage.CLOSED_ELSEWHERE, Stage.UNREADABLE -> {
                        config.push?.stop()
                        addressFile.delete()
                        SyncJob.cancel(app)
                    }
                }
            }
        }
    }

    // --- For `RingHost` ---------------------------------------------------------------------------------

    // At once: only what is on this phone.
    fun nameOf(person: String): String? = account.nameOf(person)
    fun textOf(alarm: String): String? = account.textOf(alarm)

    fun aloud(alarm: String): String? = account.aloud(alarm)?.let { (name, text) -> Texts.aloud(name, text, System.currentTimeMillis()) }

    /** Something waits to be told. If it cannot be now, the system tries when there is a network. */
    fun toTell() {
        // The queue is on disk, and after the first unlock [SyncReceiver] takes it.
        if (unlocked) scope.launch { retryUnless(account.tell()) }
    }

    /** While the app is on screen, for changes to be seen at once. Cancel it when it goes away. */
    suspend fun watch() {
        val networks = app.getSystemService(ConnectivityManager::class.java)
        val back = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = account.networkBack()
        }
        networks.registerDefaultNetworkCallback(back)
        try {
            account.watch()
        } finally {
            networks.unregisterNetworkCallback(back)
        }
    }

    /** When opening the app. */
    fun opened() {
        askForAddress()
        scope.launch { retryUnless(account.synchronize()) }
    }

    /** Google may not have given it the first time, for example without a network. Until there is one, no alarm arrives at the moment. */
    internal fun askForAddress() {
        if (unlocked && account.state.value.stage == Stage.OPEN && here.push() == null) config.push?.start(this)
    }

    private fun retryUnless(answer: Answer<Unit>) {
        if (answer is Answer.Refused) Log.w(TAG, "Refused: ${answer.code}")
        if (answer !is Answer.Done && answer != Answer.SignedOut) SyncJob.whenPossible(app)
    }

    // --- For whoever receives messages --------------------------------------------------------------------

    /** Inside the message: until it returns, the system lets the alarm start. */
    suspend fun received(data: Map<String, String>) {
        val done = withTimeoutOrNull(config.doubtMs + MARGIN) { account.receive(data) }
        // What could not be told or asked waits for a network. If everything was done, that job finds nothing to do.
        if (unlocked && (done !is Answer.Done || ring.remote.events().isNotEmpty())) SyncJob.whenPossible(app)
    }

    /** Google lost messages, or a new one says nothing by itself. */
    fun ask() = opened()

    /** The one of this phone, if it already has one. */
    fun address(): Push? = here.push()

    fun registered(push: Push) {
        if (!unlocked || here.push() == push) return
        addressFile.writeText("${push.kind}\n${push.id}")
        opened()
    }

    companion object {
        private const val TAG = "RingAwakeSync"

        /** To finish telling after having decided. Google cuts a message at some 10 seconds. */
        private const val MARGIN = 1_500L

        @Volatile private var instance: Sync? = null

        fun start(context: Context, config: SyncConfig, news: (News) -> Unit): Sync = synchronized(this) {
            instance ?: Sync(context.applicationContext, config, news).also {
                instance = it
                KeeperJob.schedule(context)
                it.begin()
            }
        }

        /** Null if the app did not start it: the laboratory, for example. */
        fun current(): Sync? = instance
    }
}
