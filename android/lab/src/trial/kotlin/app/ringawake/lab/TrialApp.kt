package app.ringawake.lab

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.lifecycle.LifecycleOwner
import app.ringawake.core.Insistence
import app.ringawake.core.Limits
import app.ringawake.core.OwnAlarm
import app.ringawake.core.SECOND
import app.ringawake.core.Style
import app.ringawake.ring.ToneSample
import app.ringawake.sync.Account
import app.ringawake.sync.Answer
import app.ringawake.sync.News
import app.ringawake.sync.Settings
import app.ringawake.sync.android.FakePush
import app.ringawake.sync.android.Sync
import app.ringawake.sync.android.SyncConfig
import java.time.LocalTime
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The laboratory with an account, to see `sync` in the emulator before there is an app. Made-up people only. */
class TrialApp : LabApp() {
    lateinit var sync: Sync
        private set
    var screen: LifecycleOwner? = null
        private set
    val news = CopyOnWriteArrayList<News>()

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) { screen = activity as? LifecycleOwner }
            override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        sync = Sync.start(this, SyncConfig("http://10.0.2.2:8897", FakePush("http://10.0.2.2:8898"))) { news += it }
    }

    override fun callerName(sender: String?): String? = sender?.let(sync::nameOf) ?: super.callerName(sender)
    override fun about(alarmId: String): String? = sync.textOf(alarmId)
    override fun aloud(alarmId: String): String? = sync.aloud(alarmId)
    override fun toTell() = sync.toTell()
}

/**
 *     adb shell am broadcast -n app.ringawake.lab/.TrialReceiver -a own --es time 07:00
 *
 * The answer is the `data` of the broadcast, not a log. What may ask for the finger answers at once, and `answer` gives how it ended.
 */
class TrialReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as TrialApp
        val account = app.sync.account
        val ring = Lab(app).ring
        val result = goAsync()
        fun text(key: String) = intent.getStringExtra(key)
        fun friend() = account.state.value.friends.first().person
        CoroutineScope(Dispatchers.IO).launch {
            val said = try {
                when (intent.action) {
                    "own" -> {
                        val seconds = intent.getIntExtra("snooze", 600)
                        val days = text("days")?.split(",")?.map(String::toInt)?.toSet().orEmpty()
                        // `in`: seconds from now. The hour of an own alarm has no seconds, so it is the next whole minute after them.
                        val time = text("time") ?: LocalTime.now().plusSeconds(intent.getIntExtra("in", 0) + 59L).let { "%02d:%02d".format(it.hour, it.minute) }
                        ring.save(OwnAlarm(OWN, time, days, insistence = Insistence.OWN.copy(snoozeMs = seconds * SECOND), style = Style(tone = text("tone"))), text("name"))
                        time
                    }
                    "nap" -> ring.nap(intent.getIntExtra("seconds", 10) * SECOND).toString()
                    "snooze" -> { ring.snooze(); "" }
                    "skip" -> { ring.skipNext(OWN); "" }
                    "delete" -> { ring.delete(OWN); "" }
                    "create" -> account.create("Beto").toString()
                    "sync" -> account.synchronize().toString()
                    "revoke" -> { ring.revoke(friend()); "" }
                    "unlink" -> { ring.unlink(friend()); account.synchronize().toString() }
                    "limit" -> { ring.limit(friend(), Limits(ask = false, wakeNow = false, startMin = 360, endMin = 480)); "" }
                    "accept", "widen", "aloud" -> { launch { answer = "waiting"; answer = asked(account, intent.action!!, text("secret"), ::friend) }; "asking" }
                    "answer" -> answer
                    "sample" -> withContext(Dispatchers.Main) { ToneSample(app, app.screen!!.lifecycle).play(Style(tone = text("tone"))).toString() }
                    "rows" -> ring.rows().joinToString(" ; ") { "${it.alarm.id.take(8)} ${it.phase} ${it.outcome ?: ""} ${it.trace.reason ?: ""} sender=${it.alarm.sender != null}" }
                    "owns" -> ring.owns().joinToString(" ; ") { "${it.time} ${it.weekdays} on=${it.enabled} skip=${it.skip} name=${ring.nameOf(it.id)}" }
                    "state" -> account.state.value.run {
                        "$stage friends=${friends.size} allow=${friends.count { it.iAllow != null }} incoming=${incoming.size} text=${incoming.count { it.text != null }}" +
                            " here=$ringsHere waiting=$restrictionsWaiting synced=${syncedAt != null} news=${app.news.size}"
                    }
                    else -> "unknown"
                }
            } catch (error: Exception) {
                "FAILED ${error.javaClass.simpleName} ${error.message}"
            }
            result.resultData = said
            result.finish()
        }
    }

    private suspend fun asked(account: Account, action: String, secret: String?, friend: () -> String): String {
        val always = Settings(startMin = 0, endMin = 24 * 60)
        val answer: Answer<Any> = when (action) {
            "accept" -> account.acceptInvite(secret!!, always)
            "aloud" -> account.allow(friend(), always.copy(speakText = true))
            else -> account.allow(friend(), always.copy(nowPerDay = 5))
        }
        return if (answer is Answer.Done) "done ${(answer.value as? app.ringawake.sync.Link)?.match ?: ""}" else answer.toString()
    }

    private companion object {
        const val OWN = "own"
        @Volatile var answer = ""
    }
}
