package app.ringawake.ring

import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ringawake.core.Mode
import app.ringawake.core.Scene
import kotlinx.coroutines.delay

/** Over the lock screen. The sound does not depend on it. */
class RingActivity : ComponentActivity() {
    private lateinit var ring: RingController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ring = RingController.of(this)
        SystemBarStyle.dark(Color.Transparent.toArgb()).let { enableEdgeToEdge(it, it) }
        setContent {
            val scene by ring.scene.collectAsState()
            LaunchedEffect(scene.mode) {
                // In the pause and after turning it off, the screen may go dark as usual.
                val on = scene.mode == Mode.RINGING || scene.mode == Mode.HELD || scene.mode == Mode.CHECKING
                if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                if (scene.mode == Mode.IDLE) finish()
            }
            MaterialTheme(darkColorScheme(primary = Color(0xFFFFC46B), onPrimary = Color(0xFF2A1B00), background = Color(0xFF0E1116))) {
                RingScreen(scene, ring.notices.title(scene), ring.notices::nameOf, ring.notices.about(scene), { ring.stop() }, { ring.awake() }, { ring.snooze() }, ::mute, ::finish)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        ring.seen()
    }

    private fun mute(sender: String) {
        ring.muteUntilTomorrow(sender)
        if (ring.scene.value.rows.all { it.alarm.sender == sender }) finish()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean = when (keyCode) {
        // While it only vibrates they are those of the call.
        KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE -> if (ring.scene.value.mode == Mode.HELD) super.onKeyDown(keyCode, event) else {
            if (event.repeatCount == 0 && ring.scene.value.mode == Mode.RINGING) ring.silenceRound()
            true
        }
        else -> super.onKeyDown(keyCode, event)
    }
}

@Composable
private fun RingScreen(
    scene: Scene, title: String, nameOf: (String?) -> String?, text: String?, stop: () -> Unit, awake: () -> Unit, snooze: () -> Unit, mute: (String) -> Unit, close: () -> Unit,
) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(500) } }
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(Texts.hour(now), color = Color.White, fontSize = 88.sp, lineHeight = 92.sp)
            Spacer(Modifier.height(12.dp))
            Text(if (scene.mode == Mode.CHECKING) "¿Ya despertaste?" else title, color = Color.White, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
            if (text != null) {
                Spacer(Modifier.height(12.dp))
                Text(text, color = Color.White, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
            }
            val seconds = scene.until?.let { ((it - now + 999) / 1000).coerceAtLeast(0) } ?: 0
            val about = when (scene.mode) {
                Mode.CHECKING -> "Si no respondes en $seconds s, volverá a sonar"
                Mode.PAUSED -> "Volverá a sonar en $seconds s"
                Mode.HELD -> "Estás en una llamada. Sonará en $seconds s aunque siga"
                Mode.SNOOZED -> "Pospuesta hasta las ${Texts.hour(scene.until!!)}"
                Mode.WAITING -> "La apagaste. Si no confirmas que despertaste, te preguntaremos a las ${Texts.hour(scene.until!!)}"
                else -> null
            }
            if (about != null) {
                Spacer(Modifier.height(12.dp))
                Text(about, color = Color(0xFFC3C8D2), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            }
        }
        if (scene.mode == Mode.RINGING || scene.mode == Mode.PAUSED || scene.mode == Mode.HELD) {
            BigButton("Apagar", stop)
            if (scene.canSnooze) {
                Spacer(Modifier.height(16.dp))
                OutlinedButton(snooze, Modifier.fillMaxWidth().heightIn(min = 64.dp), shape = SHAPE) {
                    Text("Posponer ${scene.rows.minOf { it.alarm.insistence.snoozeMs } / 60_000} min", color = Color.White, style = MaterialTheme.typography.titleMedium)
                }
            }
            Spacer(Modifier.height(16.dp))
            OutlinedButton(awake, Modifier.fillMaxWidth().heightIn(min = 64.dp), shape = SHAPE) {
                Text("Ya desperté", color = Color.White, style = MaterialTheme.typography.titleMedium)
            }
        } else if (scene.mode == Mode.CHECKING) {
            BigButton("Sí, ya desperté", awake)
        } else if (scene.mode == Mode.SNOOZED) {
            BigButton("Quitar", stop)
            TextButton(close, Modifier.heightIn(min = 56.dp)) { Text("Cerrar", color = Color(0xFFC3C8D2)) }
        } else if (scene.mode == Mode.WAITING) {
            BigButton("Ya desperté", awake)
            TextButton(close, Modifier.heightIn(min = 56.dp)) { Text("Cerrar", color = Color(0xFFC3C8D2)) }
        }
        // Small and apart, so that it is not touched instead of turning it off.
        for (sender in scene.rows.mapNotNull { it.alarm.sender }.distinct()) {
            Spacer(Modifier.height(8.dp))
            TextButton({ mute(sender) }, Modifier.heightIn(min = 56.dp)) {
                Text("Silenciar a ${nameOf(sender) ?: "esta persona"} hasta mañana", color = Color(0xFFC3C8D2), textAlign = TextAlign.Center)
            }
        }
    }
}

private val SHAPE = RoundedCornerShape(28.dp)

@Composable
private fun BigButton(text: String, action: () -> Unit) {
    Button(action, Modifier.fillMaxWidth().heightIn(min = 120.dp), shape = SHAPE, colors = ButtonDefaults.buttonColors()) {
        Text(text, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
    }
}
