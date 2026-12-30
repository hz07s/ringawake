package app.ringawake.lab

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.ringawake.core.HOUR
import app.ringawake.core.LocalTimes
import app.ringawake.core.MINUTE
import app.ringawake.core.Phase
import app.ringawake.core.Reliability
import app.ringawake.core.SECOND
import app.ringawake.core.Style
import app.ringawake.core.Wake
import app.ringawake.ring.Check
import app.ringawake.ring.DeviceGuide
import app.ringawake.ring.Diagnosis
import app.ringawake.ring.Health
import app.ringawake.ring.KeeperJob
import app.ringawake.ring.SettingsScreens
import app.ringawake.ring.Texts
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.delay

private data class Seen(val rows: List<app.ringawake.core.Row> = emptyList(), val checks: List<Check> = emptyList(), val mutedUntil: Long? = null)

class MainActivity : ComponentActivity() {
    private lateinit var lab: Lab
    private var seen by mutableStateOf(Seen())
    private val ask = registerForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lab = Lab(this)
        KeeperJob.schedule(this)
        lab.ring.post {
            lab.ring.boots.opened()
            lab.ring.tick(Wake.APP)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        SystemBarStyle.dark(Color.Transparent.toArgb()).let { enableEdgeToEdge(it, it) }
        setContent {
            MaterialTheme(darkColorScheme(primary = Color(0xFFFFC46B), onPrimary = Color(0xFF2A1B00), background = Color(0xFF0E1116), surface = Color(0xFF0E1116))) {
                LaunchedEffect(Unit) { while (true) { refresh(); delay(2_000) } }
                Surface(Modifier.fillMaxSize()) { LabScreen(seen, lab, ::refresh, ::share) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() = lab.ring.post {
        val new = Seen(lab.ring.rows(), Diagnosis.run(this), lab.mutedUntil().takeIf { it > lab.ring.state.now() })
        runOnUiThread { seen = new }
    }

    private fun share() = lab.ring.post {
        val text = Report.of(this, lab.ring)
        runOnUiThread {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Compartir informe"))
        }
    }
}

@Composable
private fun LabScreen(seen: Seen, lab: Lab, refresh: () -> Unit, share: () -> Unit) {
    fun act(block: () -> Unit) { lab.ring.post(block); refresh() }
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Laboratorio", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
        Text("Comprueba si una alarma suena de verdad en este celular.")
        Trials(seen, lab, ::act)
        Night(seen, lab, ::act)
        CanItRing(seen.checks)
        Steps()
        Results(seen, share)
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        content()
    }
}

@Composable
private fun Trials(seen: Seen, lab: Lab, act: (() -> Unit) -> Unit) = Section("Probar") {
    var volume by rememberSaveable { mutableIntStateOf(80) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Volumen: $volume % del máximo de alarma", Modifier.weight(1f))
        TextButton({ volume = (volume - 10).coerceAtLeast(10) }) { Text("Bajar") }
        TextButton({ volume = (volume + 10).coerceAtMost(100) }) { Text("Subir") }
    }
    if (seen.mutedUntil != null) {
        Text("Silenciaste a tu amigo de prueba hasta las ${Texts.hour(seen.mutedUntil)}: estas pruebas no sonarán.", color = BAD)
        OutlinedButton({ act { lab.allow() } }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Quitar el silencio") }
    }
    val wide = Modifier.fillMaxWidth().heightIn(min = 52.dp)
    Button({ act { lab.ringIn(10 * SECOND, volume) } }, wide) { Text("Sonar en 10 segundos") }
    Button({ act { lab.ringIn(2 * MINUTE, volume) } }, wide) { Text("Sonar en 2 minutos") }
    OutlinedButton({ act { lab.ringNow(volume) } }, wide) { Text("Sonar ahora, como si avisara un amigo") }
    val next = seen.rows.filter { it.alarm.group == Lab.TRY && it.phase == Phase.PENDING }.minByOrNull { it.alarm.at }
    if (next != null) {
        Text(
            if (next.trace.scheduledAt != null) "Programada para las ${Texts.hour(next.alarm.at)}. Bloquea el celular y espera." else "El sistema no aceptó la alarma. Mira «¿Puede sonar?».",
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun Night(seen: Seen, lab: Lab, act: (() -> Unit) -> Unit) = Section("Prueba nocturna") {
    val rows = Report.lastNight(seen.rows)
    val running = rows.any { it.phase != Phase.CLOSED }
    if (rows.isNotEmpty()) {
        Text(Report.summary(rows))
        when (Report.passed(rows)) {
            true -> Text("Aprobada", color = GOOD, style = MaterialTheme.typography.titleMedium)
            false -> Text("No aprobada: mira el informe", color = BAD, style = MaterialTheme.typography.titleMedium)
            null -> Unit
        }
    }
    if (running) {
        val last = rows.maxOf { it.alarm.at }
        Text("En marcha hasta las ${Texts.hour(last)}. Cierra la app desde Recientes y bloquea el celular.")
        OutlinedButton({ act { lab.stopNight() } }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Detener la prueba") }
        return@Section
    }
    Text("20 alarmas de 12 segundos, a horas desiguales y sin encender la pantalla. Empiezan en 15 minutos y dejan dos descansos largos, para que el celular se duerma del todo.")
    var quiet by rememberSaveable { mutableStateOf(true) }
    Column(Modifier.selectableGroup()) {
        Choice("Volumen mínimo (recomendada: prueba el sonido)", quiet) { quiet = true }
        Choice("Solo vibración (no prueba el sonido)", !quiet) { quiet = false }
    }
    var end by rememberSaveable { mutableIntStateOf(6 * 60 + 30) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Terminar a las %02d:%02d".format(end / 60, end % 60), Modifier.weight(1f))
        TextButton({ end = (end + 24 * 60 - 30) % (24 * 60) }) { Text("30 min antes") }
        TextButton({ end = (end + 30) % (24 * 60) }) { Text("30 min después") }
    }
    val zone = ZoneId.systemDefault()
    val now = System.currentTimeMillis()
    val from = now + 15 * MINUTE
    val to = LocalTimes.instant(LocalTimes.next(LocalTime.of(end / 60, end % 60), now, zone), zone)
    val fits = to - from >= HOURS_NEEDED
    if (!fits) Text("Hacen falta al menos 5 horas. Elige una hora más tarde.", color = BAD)
    Button(
        { act { lab.night(from, to, if (quiet) Style(volume = 5, rampMs = 0, vibrate = false) else Style(sound = false)) } },
        Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = fits,
    ) { Text("Empezar la prueba nocturna") }
}

@Composable
private fun Choice(text: String, selected: Boolean, choose: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected, role = Role.RadioButton, onClick = choose),
    verticalAlignment = Alignment.CenterVertically,
) {
    RadioButton(selected, null)
    Text(text, Modifier.padding(start = 12.dp))
}

@Composable
private fun CanItRing(checks: List<Check>) = Section("¿Puede sonar?") {
    val context = androidx.compose.ui.platform.LocalContext.current
    for (check in checks) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                val (mark, color) = when (check.health) {
                    Health.OK -> "Bien" to GOOD
                    Health.WARNING -> "Atención" to MaterialTheme.colorScheme.primary
                    Health.BROKEN -> "Mal" to BAD
                    Health.UNKNOWN -> "Por revisar" to MaterialTheme.colorScheme.primary
                }
                Text(check.name, style = MaterialTheme.typography.titleMedium)
                Text("$mark. ${check.detail}", color = color, style = MaterialTheme.typography.bodyMedium)
            }
            check.screen?.let { Open(context, it) }
        }
    }
}

@Composable
private fun Steps() = Section("Ajustes de tu celular") {
    val context = androidx.compose.ui.platform.LocalContext.current
    val guide = DeviceGuide.of(Build.MANUFACTURER, context.getString(R.string.app_name))
    Text(guide.brand, style = MaterialTheme.typography.titleMedium)
    guide.steps.forEachIndexed { i, step ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${i + 1}. ${step.text}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            step.screen?.let { Open(context, it) }
        }
    }
}

@Composable
private fun Open(context: Context, screen: app.ringawake.ring.Screen) = TextButton({ SettingsScreens.open(context, screen) }) { Text("Abrir") }

@Composable
private fun Results(seen: Seen, share: () -> Unit) = Section("Informe") {
    Button(share, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Compartir informe") }
    val recent = seen.rows.filter { it.trace.firedAt != null || it.outcome != null }.takeLast(8).reversed()
    if (recent.isEmpty()) Text("Aquí verás lo que pasó con cada prueba.")
    SelectionContainer {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (row in recent) {
                val delay = Reliability.delayOf(row)
                val what = when {
                    delay != null -> "sonó con ${Report.seconds(delay)} de retraso por ${row.trace.route}"
                    row.phase != Phase.CLOSED -> "en curso, aún sin sonido"
                    row.trace.reason != null -> "no sonó. ${Texts.reason(row.trace.reason)}"
                    else -> "no se oyó"
                }
                Text("${Texts.hour(row.alarm.at)}: $what", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

private val GOOD = Color(0xFF7BD88F)
private val BAD = Color(0xFFFF9B8E)
private const val HOURS_NEEDED = 4 * HOUR + 45 * MINUTE
