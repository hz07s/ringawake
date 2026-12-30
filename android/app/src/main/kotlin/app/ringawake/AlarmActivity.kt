package app.ringawake

import android.app.KeyguardManager
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import app.ringawake.core.Mode
import app.ringawake.logic.Clock
import app.ringawake.logic.faceOf
import app.ringawake.ring.RingController
import app.ringawake.screens.AlarmScreen
import app.ringawake.ui.AppTheme
import kotlinx.coroutines.delay

/**
 * Over the lock screen, in the place of the one of `ring` ([App.alarmScreen]). It starts also before the first unlock, so nothing
 * here may read what is encrypted. The sound does not depend on it.
 */
class AlarmActivity : ComponentActivity() {
    private lateinit var ring: RingController

    /** When the big button became «Ya desperté». */
    private var turnedAt = 0L

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        applyOverrideConfiguration(inSpanish())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ring = RingController.of(this)
        val app = application as App
        val keyguard = getSystemService(KeyguardManager::class.java)
        val hours24 = app.prefs.taste.value.hours24
        SystemBarStyle.dark(Color.Transparent.toArgb()).let { enableEdgeToEdge(it, it) }
        setContent {
            val scene by ring.scene.collectAsState()
            var now by remember { mutableLongStateOf(ring.state.now()) }
            var locked by remember { mutableStateOf(keyguard.isKeyguardLocked) }
            LaunchedEffect(Unit) {
                while (true) {
                    now = ring.state.now()
                    locked = keyguard.isKeyguardLocked
                    delay(500)
                }
            }
            LaunchedEffect(scene.mode) {
                if (scene.mode == Mode.WAITING) turnedAt = SystemClock.elapsedRealtime()
                // In the pause and after turning it off, the screen may go dark as usual.
                val on = scene.mode == Mode.RINGING || scene.mode == Mode.HELD || scene.mode == Mode.CHECKING
                if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                if (scene.mode == Mode.IDLE) finish()
            }
            val clock = Clock(now, ring.state.zone(), hours24)
            AppTheme(dark = true) {
                AlarmScreen(
                    faceOf(scene, clock, locked, app::callerName, app::aboutHere, app::colorOf), clock,
                    onStop = { ring.stop() }, onAwake = ::awake, onSnooze = { ring.snooze() }, onMute = ::mute, onClose = ::finish,
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        ring.seen()
    }

    /** Pressing «Apagar» twice in a hurry must not say that one is awake: the other button has just appeared in its place. */
    private fun awake() {
        if (SystemClock.elapsedRealtime() - turnedAt > DOUBLE_PRESS) ring.awake()
    }

    private fun mute() {
        val rows = ring.scene.value.rows
        rows.mapNotNull { it.alarm.sender }.distinct().forEach(ring::muteUntilTomorrow)
        if (rows.all { it.alarm.sender != null }) finish()
    }

    /** The volume keys silence this round, as in a call. It is not turning it off: it will ring again. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean = when (keyCode) {
        // While it only vibrates they are those of the call.
        KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE -> if (ring.scene.value.mode == Mode.HELD) super.onKeyDown(keyCode, event) else {
            if (event.repeatCount == 0 && ring.scene.value.mode == Mode.RINGING) ring.silenceRound()
            true
        }
        else -> super.onKeyDown(keyCode, event)
    }

    private companion object {
        const val DOUBLE_PRESS = 700L
    }
}
