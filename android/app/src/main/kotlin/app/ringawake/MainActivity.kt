package app.ringawake

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.provider.ContactsContract
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.IntentCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.ringawake.logic.SPANISH
import app.ringawake.ring.SettingsScreens
import app.ringawake.ring.ToneSample
import app.ringawake.screens.Root
import app.ringawake.ui.AppTheme
import app.ringawake.ui.isDark
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val model: Model by viewModels()

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { resumed() }
    private val pickTone = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val tone = result.data?.let { IntentCompat.getParcelableExtra(it, RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java) }
        model.picked(tone?.toString())
    }
    private val pickPhone = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        model.pickedPhone(result.data?.data?.takeIf { result.resultCode == Activity.RESULT_OK }?.let(::numberOf))
    }

    private lateinit var sample: ToneSample

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        applyOverrideConfiguration(inSpanish())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sample = ToneSample(this, lifecycle)
        lifecycleScope.launch { sample.playing.collect { if (!it) model.sampled(null) } }
        enableEdgeToEdge()
        if (savedInstanceState == null) follow(intent)
        lifecycleScope.launch { model.effects.collect(::play) }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { model.live() }
                launch { model.tick() }
            }
        }
        setContent {
            val world by model.world.collectAsState()
            val stack by model.stack.collectAsState()
            val dark = isDark(world.taste.theme)
            LaunchedEffect(dark) {
                val clear = Color.Transparent.toArgb()
                val bars = if (dark) SystemBarStyle.dark(clear) else SystemBarStyle.light(clear, clear)
                enableEdgeToEdge(bars, bars)
            }
            AppTheme(world.taste.accent, dark) {
                // The screens can have their own one, which goes first because it comes later.
                BackHandler(canGoBack(stack)) { model.back() }
                Root(stack, world, model::act)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumed()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        follow(intent)
    }

    /** From a notification or a link. The secret of an invitation goes after the `#`, which never reaches the server (D61). */
    private fun follow(intent: Intent) {
        // Any app can start this one: only the places of its own notifications.
        decode(intent.getStringExtra(TO))?.takeIf(::isOfNotice)?.let(model::go)
        if (intent.action == Intent.ACTION_VIEW) intent.dataString?.let(model::opened)
        // Turning the phone must not follow it again.
        setIntent(Intent(this, MainActivity::class.java))
    }

    private fun resumed() {
        val prefs = (application as App).prefs
        // Denied twice, the system no longer asks: then it is done in its settings.
        val asks = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            (!prefs.askedNotifications || shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))
        model.resumed(asks)
    }

    private fun play(effect: Effect) = when (effect) {
        Effect.AskNotifications -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS) else Unit
        is Effect.OpenSettings -> if (!SettingsScreens.open(this, effect.screen)) cannot() else Unit
        Effect.OpenLockSettings -> start(Intent(Settings.ACTION_SECURITY_SETTINGS))
        is Effect.Sample -> effect.style.let { style ->
            if (style == null) sample.stop() else if (sample.play(style)) model.sampled(style.tone) else model.unheard()
        }
        Effect.PickTone -> launchOr {
            pickTone.launch(
                Intent(RingtoneManager.ACTION_RINGTONE_PICKER).putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
                    .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false).putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, false),
            )
        }
        // The contact that is chosen, and no other: it needs no permission.
        Effect.PickPhone -> launchOr { pickPhone.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI)) }
        is Effect.Share -> start(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, effect.text), null))
        is Effect.Copy -> copy(effect.text)
        // It opens the phone with the number written: whoever calls is the person.
        is Effect.Dial -> start(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", effect.number, null)))
    }

    private fun start(intent: Intent) = launchOr { startActivity(intent) }

    private fun launchOr(open: () -> Unit) = try {
        open()
    } catch (_: ActivityNotFoundException) {
        cannot()
    }

    private fun cannot() = Toast.makeText(this, "Este celular no tiene una app para eso.", Toast.LENGTH_LONG).show()

    @SuppressLint("InlinedApi")
    private fun copy(text: String) {
        val clip = ClipData.newPlainText("RingAwake", text)
        // The keyboard and the preview do not show it.
        clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        // From Android 13 the system already says it.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) Toast.makeText(this, "Copiado", Toast.LENGTH_SHORT).show()
    }

    private fun numberOf(contact: Uri): String? = try {
        contentResolver.query(contact, arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    } catch (_: SecurityException) {
        null
    }

    companion object {
        const val TO = "to"
    }
}

/** With zero, the size of the letter stays that of the phone. */
internal fun inSpanish() = Configuration().apply {
    fontScale = 0f
    setLocale(SPANISH)
}
