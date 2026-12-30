package app.ringawake.ring

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.ServiceCompat
import app.ringawake.core.AlarmEngine
import app.ringawake.core.Audibility
import app.ringawake.core.MINUTE
import app.ringawake.core.Mode
import app.ringawake.core.Reason
import app.ringawake.core.SECOND
import app.ringawake.core.Scene
import app.ringawake.core.Verdict
import app.ringawake.core.Wake

/**
 * Makes the phone match the scene decided by the engine. It decides nothing, except for one thing: no round lasts longer
 * than it should, even if everything else fails.
 */
class RingService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var ring: RingController
    private lateinit var player: RingPlayer
    private lateinit var speaker: Speaker
    private lateinit var awake: PowerManager.WakeLock
    private var startId = 0
    private var done = false

    /** What is on now, so that the same scene twice does not start over. */
    private var shown: Any? = null
    private var ringingSince = 0L
    private var watchedAt = 0L
    private var verdict: Verdict = Verdict.Unknown

    /** Silenced by hand before knowing what comes next. */
    private var hushed = false

    override fun onCreate() {
        super.onCreate()
        ring = RingController.of(this)
        player = RingPlayer(this, ring.state, ring.volume)
        speaker = Speaker(this, player::goUnder)
        awake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ringawake:ring")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        this.startId = startId
        val scene = ring.scene.value
        try {
            ServiceCompat.startForeground(this, Notices.RINGING, ring.notices.ringing(scene), ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
        } catch (error: IllegalStateException) {
            // The system restarted it by itself and does not let it ring from here. The alarm clock does have permission.
            Log.w(RingController.TAG, "Not allowed in the foreground: ${error.javaClass.simpleName}")
            ring.clock.watch(ring.state.now() + SECOND)
            stopSelf()
            return START_NOT_STICKY
        }
        done = false
        current = this
        if (!awake.isHeld) awake.acquire(LONGEST)
        // Restarted after dying: nobody has looked at what was going on yet.
        if (intent == null) ring.post { ring.tick(Wake.WATCHDOG) } else apply(scene)
        return START_STICKY
    }

    fun show(scene: Scene) {
        main.post { if (!done) apply(scene) else if (scene.mode in ACTIVE) ring.startService() }
    }

    /** From any thread. The scene that explains it arrives later. */
    fun silence() {
        if (Looper.myLooper() == Looper.getMainLooper()) hush() else main.postAtFrontOfQueue(::hush)
    }

    private fun hush() {
        hushed = true
        main.removeCallbacks(beat)
        quiet()
    }

    private fun quiet() {
        // The voice belongs to another app, which may take its time.
        player.stop()
        speaker.stop()
    }

    private fun apply(scene: Scene) {
        // Old news: another one is on its way.
        if (scene != ring.scene.value) return
        if ((scene.mode == Mode.RINGING || scene.mode == Mode.HELD) && ring.quiet) return
        val key = listOf(scene.mode, scene.rows.map { Triple(it.alarm.id, it.alarm.rev, it.round) }, scene.until)
        if (key == shown && !hushed) return
        shown = key
        hushed = false
        // Only its own: a newer scene, or the order to go quiet, may already be waiting its turn.
        main.removeCallbacks(beat)
        main.removeCallbacks(deadline)
        if (scene.mode !in ACTIVE) return finish()

        ring.notices.update(scene)
        // In case the alarm of the system that ends this phase is late.
        main.postDelayed(deadline, (scene.until!! - ring.state.now()).coerceIn(0, 10 * MINUTE) + 300)
        when (scene.mode) {
            Mode.RINGING -> {
                ringingSince = SystemClock.elapsedRealtime()
                verdict = Verdict.Unknown
                speaker.stop()
                // After waiting for a call. If it had already sounded, a call is another one.
                val waited = scene.rows.any { row -> row.trace.soundedAt == null && row.trace.firedAt?.let { ring.state.now() - it >= AlarmEngine.HOLD } == true }
                player.start(scene.style, waited)
                main.post(beat)
                if (scene.style.sound) speaker.say(scene.style.rampMs.coerceIn(SPEAK_AFTER), { ring.aloud(scene) }, player::level)
            }
            Mode.HELD -> {
                quiet()
                ring.volume.restore()
                player.hold()
                main.post(beat)
            }
            else -> {
                quiet()
                ring.volume.restore()
                if (scene.mode == Mode.CHECKING) player.ask(scene.style)
                main.post(beat)
            }
        }
    }

    private val deadline = Runnable { ring.post { ring.tick(Wake.WATCHDOG) } }

    private val beat = object : Runnable {
        override fun run() {
            val scene = ring.scene.value
            val now = SystemClock.elapsedRealtime()
            if (now - watchedAt >= WATCH_EVERY) {
                watchedAt = now
                ring.clock.watch(ring.state.now() + WATCH_AFTER)
            }
            val call = player.look()
            if (scene.mode == Mode.HELD && !call) ring.post { ring.tick(Wake.WATCHDOG) }
            if (scene.mode == Mode.RINGING) {
                val longest = scene.rows.maxOf { it.alarm.insistence.roundMs }
                if (now - ringingSince > longest + 5 * SECOND) {
                    quiet()
                    ring.post { ring.tick(Wake.WATCHDOG) }
                    return
                }
                tell(Audibility.judge(player.step()))
            }
            main.postDelayed(this, BEAT)
        }
    }

    private fun tell(new: Verdict) {
        // Once heard, a loop that starts over or a slow second takes nothing back.
        if (new == Verdict.Unknown || new == verdict) return
        verdict = new
        when (new) {
            Verdict.Audible -> ring.heard(player.route())
            is Verdict.Inaudible -> {
                Log.w(RingController.TAG, "Not audible: ${new.reason}")
                ring.unheard(new.reason)
            }
            Verdict.Unknown -> Unit
        }
    }

    private fun finish() {
        done = true
        shown = null
        hushed = false
        if (current === this) current = null
        quiet()
        ring.volume.restore()
        ring.clock.unwatch()
        watchedAt = 0
        if (awake.isHeld) awake.release()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        // With the number: if another start is on its way, the service stays for it.
        stopSelf(startId)
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        if (current === this) current = null
        quiet()
        if (awake.isHeld) awake.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    internal companion object {
        @Volatile var current: RingService? = null
            private set

        val ACTIVE = setOf(Mode.RINGING, Mode.HELD, Mode.CHECKING, Mode.PAUSED)
        const val BEAT = 500L

        /** If the process dies, the sound comes back at most this much later. */
        const val WATCH_AFTER = 15 * SECOND
        const val WATCH_EVERY = 5 * SECOND
        const val LONGEST = 30 * MINUTE

        /** The sound wakes up first, and then it is understood. */
        val SPEAK_AFTER = 4 * SECOND..15 * SECOND

        fun start(context: Context) {
            context.startForegroundService(Intent(context, RingService::class.java))
        }
    }
}
