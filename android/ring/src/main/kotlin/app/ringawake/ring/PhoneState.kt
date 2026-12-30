package app.ringawake.ring

import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import android.os.BatteryManager
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.os.UserManager
import android.provider.Settings
import app.ringawake.core.Environment
import java.time.ZoneId

/** What can be read of the phone at this moment. */
class PhoneState internal constructor(private val context: Context) : Environment {
    internal val audio: AudioManager = context.getSystemService(AudioManager::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)

    override fun now() = System.currentTimeMillis()
    override fun bootedAt() = System.currentTimeMillis() - SystemClock.elapsedRealtime()
    override fun boots() = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)
    override fun elapsed() = SystemClock.elapsedRealtime()
    override fun zone(): ZoneId = ZoneId.systemDefault()

    /** Also those of WhatsApp and the like, and a phone call that has not been answered yet. */
    override fun inCall() = audio.mode.let { it == AudioManager.MODE_IN_CALL || it == AudioManager.MODE_IN_COMMUNICATION || it == AudioManager.MODE_RINGTONE }

    val totalSilence get() = notifications.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_NONE

    /** Do not disturb with the alarms blocked mutes their channel. */
    val alarmsMuted get() = audio.isStreamMute(AudioManager.STREAM_ALARM)
    val alarmVolume get() = audio.getStreamVolume(AudioManager.STREAM_ALARM)
    val alarmVolumeMax get() = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)

    fun doNotDisturb(): String = when (notifications.currentInterruptionFilter) {
        NotificationManager.INTERRUPTION_FILTER_NONE -> "silencio total"
        NotificationManager.INTERRUPTION_FILTER_ALARMS -> "solo alarmas"
        NotificationManager.INTERRUPTION_FILTER_PRIORITY -> "prioridad"
        else -> "apagado"
    }

    fun ringer(): String = when (audio.ringerMode) {
        AudioManager.RINGER_MODE_SILENT -> "silencio"
        AudioManager.RINGER_MODE_VIBRATE -> "vibración"
        else -> "sonido"
    }

    /** For the report: it proves in what state each alarm found the phone. */
    override fun conditions(): String {
        val battery = context.getSystemService(BatteryManager::class.java)
        val locked = context.getSystemService(KeyguardManager::class.java).isKeyguardLocked
        val unlockedOnce = context.getSystemService(UserManager::class.java).isUserUnlocked
        val age = SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()
        return listOfNotNull(
            if (locked) "bloqueado" else "desbloqueado",
            "sin desbloquear desde el reinicio".takeIf { !unlockedOnce },
            if (power.isInteractive) "pantalla encendida" else "pantalla apagada",
            "batería ${battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)} %" + if (battery.isCharging) " cargando" else "",
            "timbre en ${ringer()}",
            "No molestar ${doNotDisturb()}",
            "app cerrada".takeIf { age < 3_000 },
        ).joinToString(", ")
    }
}
