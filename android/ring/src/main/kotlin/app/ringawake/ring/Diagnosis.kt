package app.ringawake.ring

import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.NotificationManager
import android.app.admin.DevicePolicyManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.Process
import app.ringawake.core.Phase

enum class Health {
    OK,

    /** It rings, but something may fail. */
    WARNING,

    /** As it is, it does not ring or cannot be seen. */
    BROKEN,

    /** The system does not let it be known: it has to be looked at by hand. Never shown as good. */
    UNKNOWN,
}

data class Check(val name: String, val health: Health, val detail: String, val screen: Screen? = null)

/** "Can it ring?": everything that can stop an alarm and can be known beforehand. */
object Diagnosis {
    /** The permissions without which nothing would ring or be seen. What changes from one moment to the next does not count. */
    fun permitted(context: Context): Boolean =
        RingController.of(context).clock.allowed() &&
            context.getSystemService(NotificationManager::class.java).areNotificationsEnabled() &&
            !context.getSystemService(ActivityManager::class.java).isBackgroundRestricted

    fun run(context: Context): List<Check> {
        val ring = RingController.of(context)
        val state = ring.state
        val notifications = context.getSystemService(NotificationManager::class.java)
        val power = context.getSystemService(PowerManager::class.java)
        val activity = context.getSystemService(ActivityManager::class.java)
        return buildList {
            add(
                if (ring.clock.allowed()) Check("Alarmas exactas", Health.OK, "El sistema entregará cada alarma a su hora.")
                else Check("Alarmas exactas", Health.BROKEN, "Sin este permiso el sistema puede entregarlas tarde.", Screen.EXACT_ALARM),
            )
            val blocked = notifications.getNotificationChannel(Notices.ALARM)?.let { it.importance < NotificationManager.IMPORTANCE_HIGH } == true
            add(
                when {
                    !notifications.areNotificationsEnabled() -> Check("Notificaciones", Health.BROKEN, "Están apagadas: sonaría sin nada para apagarla.", Screen.NOTIFICATIONS)
                    blocked -> Check("Notificaciones", Health.BROKEN, "«Alarmas sonando» no es urgente o está apagada: no aparecería la pantalla de alarma.", Screen.NOTIFICATIONS)
                    else -> Check("Notificaciones", Health.OK, "Encendidas.")
                },
            )
            add(
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE || notifications.canUseFullScreenIntent()) {
                    Check("Pantalla completa", Health.OK, "Puede encender la pantalla para mostrar «Apagar».")
                } else {
                    Check("Pantalla completa", Health.BROKEN, "Sonaría sin encender la pantalla.", Screen.FULL_SCREEN)
                },
            )
            add(
                when {
                    activity.isBackgroundRestricted -> Check("Batería", Health.BROKEN, "La app está restringida en segundo plano.", Screen.APP)
                    bucket(context) >= UsageStatsManager.STANDBY_BUCKET_RESTRICTED -> Check("Batería", Health.WARNING, "El sistema la puso entre las apps restringidas.", Screen.APP)
                    !power.isIgnoringBatteryOptimizations(context.packageName) -> Check("Batería", Health.WARNING, "El ahorro de batería puede cerrarla. Elige «Sin restricciones».", Screen.BATTERY)
                    else -> Check("Batería", Health.OK, "Sin restricciones.")
                },
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                add(
                    if (context.packageManager.isAutoRevokeWhitelisted) Check("Pausa por falta de uso", Health.OK, "Desactivada.")
                    else Check("Pausa por falta de uso", Health.WARNING, "Tras meses sin abrirla, el sistema le quitaría los permisos.", Screen.APP),
                )
            }
            add(
                when {
                    state.totalSilence -> Check("No molestar", Health.BROKEN, "En «Silencio total» no suena ninguna alarma.", Screen.DO_NOT_DISTURB)
                    state.alarmsMuted -> Check("No molestar", Health.BROKEN, "Tiene las alarmas bloqueadas.", Screen.DO_NOT_DISTURB)
                    else -> Check("No molestar", Health.OK, "Ahora mismo deja sonar las alarmas (${state.doNotDisturb()}).")
                },
            )
            add(
                if (state.alarmVolume > 0) Check("Volumen de alarma", Health.OK, "${state.alarmVolume} de ${state.alarmVolumeMax}. Al sonar, la app usa el suyo y luego devuelve este.")
                else Check("Volumen de alarma", Health.WARNING, "Está en cero. La app lo sube mientras suena, pero conviene probarlo.", Screen.SOUND),
            )
            // Also a nap, and what is being snoozed.
            val tones = ring.owns().filter { it.enabled }.map { it.style.tone } + ring.rows().filter { it.phase != Phase.CLOSED }.map { it.alarm.style.tone } + ring.friendRings()?.first?.tone
            if (tones.distinct().any { !Tone.works(context, it) }) {
                add(Check("Tono", Health.WARNING, "Una alarma usa un tono del celular que ya no se puede leer. Sonaría «Clásico»: elige otro."))
            }
            val xiaomi = DeviceGuide.isXiaomi(Build.MANUFACTURER)
            add(
                when (ring.boots.startedAlone()) {
                    true -> Check("Arranque tras reiniciar", Health.OK, "Arrancó sola tras el último reinicio.")
                    false -> Check("Arranque tras reiniciar", Health.BROKEN, "El celular se reinició y el sistema no la dejó arrancar.", if (xiaomi) Screen.AUTOSTART else Screen.APP)
                    null -> Check("Arranque tras reiniciar", Health.UNKNOWN, "Reinicia el celular y espera 10 minutos para comprobarlo.")
                },
            )
            // Old phones that encrypt everything with the PIN: Android itself does not start until it is typed.
            if (context.getSystemService(DevicePolicyManager::class.java).storageEncryptionStatus == DevicePolicyManager.ENCRYPTION_STATUS_ACTIVE) {
                add(Check("PIN al encender", Health.WARNING, "Este celular pide el PIN antes de arrancar Android. Si se reinicia de noche, ninguna alarma suena hasta que lo pongas."))
            }
            if (xiaomi) {
                add(xiaomi(context, "Xiaomi: inicio automático", 10008, Screen.AUTOSTART))
                add(xiaomi(context, "Xiaomi: mostrar en pantalla de bloqueo", 10020, Screen.XIAOMI_PERMISSIONS))
                add(xiaomi(context, "Xiaomi: abrir ventanas en segundo plano", 10021, Screen.XIAOMI_PERMISSIONS))
            }
        }
    }

    private fun bucket(context: Context) =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) context.getSystemService(UsageStatsManager::class.java).appStandbyBucket else 0

    /** Numbers known from other apps, not documented by Xiaomi: a good answer is only a hint, and no answer is unknown. */
    private fun xiaomi(context: Context, name: String, op: Int, screen: Screen): Check {
        val mode = try {
            AppOpsManager::class.java.getMethod("checkOpNoThrow", Int::class.java, Int::class.java, String::class.java)
                .invoke(context.getSystemService(AppOpsManager::class.java), op, Process.myUid(), context.packageName) as Int
        } catch (_: Exception) {
            null
        }
        return when (mode) {
            AppOpsManager.MODE_ALLOWED -> Check(name, Health.OK, "El celular dice que está permitido.", screen)
            null -> Check(name, Health.UNKNOWN, "No se puede leer. Revísalo a mano.", screen)
            else -> Check(name, Health.BROKEN, "El celular dice que no está permitido.", screen)
        }
    }
}
