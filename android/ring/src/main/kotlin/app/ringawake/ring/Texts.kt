package app.ringawake.ring

import app.ringawake.core.Reason
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

object Texts {
    private val HOUR = DateTimeFormatter.ofPattern("HH:mm")

    fun hour(at: Long, zone: ZoneId = ZoneId.systemDefault()): String = HOUR.format(Instant.ofEpochMilli(at).atZone(zone))

    fun title(names: List<String?>): String {
        val known = names.filterNotNull().distinct()
        return when {
            names.size <= 1 -> known.firstOrNull()?.let { "Alarma de $it" } ?: "Alarma de un amigo"
            known.isEmpty() -> "${names.size} alarmas de tus amigos"
            known.size == 1 && null !in names -> "${names.size} alarmas de ${known[0]}"
            else -> "Alarma de ${known[0]} y ${names.size - 1} más"
        }
    }

    /** To be read aloud: «Ana quiere despertarte. Son las 6:40. Dice: …». */
    fun aloud(name: String, text: String, at: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val time = Instant.ofEpochMilli(at).atZone(zone)
        return "$name quiere despertarte. ${if (time.hour == 1) "Es la" else "Son las"} ${DateTimeFormatter.ofPattern("H:mm").format(time)}. Dice: $text"
    }

    /** For the owner of the phone. Whoever created the alarm is never told the reason. */
    fun reason(reason: Reason?): String = when (reason) {
        Reason.DEVICE_OFF -> "El celular estaba apagado."
        Reason.REBOOT_UNTOLD -> "El celular se reinició y el sistema no dejó arrancar a la app. Revisa «Inicio automático»."
        Reason.NOT_SCHEDULED -> "El sistema no aceptó la alarma. Revisa el permiso de alarmas."
        Reason.NOT_DELIVERED -> "El sistema no la entregó a su hora. Suele pasar si se cerró la app a la fuerza o por el ahorro de batería."
        Reason.CLOCK_CHANGED -> "Alguien cambió la hora del celular."
        Reason.ZONE_CHANGED -> "Cambiaste de zona horaria y esa hora ya había pasado."
        Reason.EXPIRED -> "El aviso llegó demasiado tarde."
        Reason.IN_CALL -> "Estabas en una llamada."
        Reason.TOTAL_SILENCE -> "No molestar estaba en «Silencio total»."
        Reason.ALARMS_SILENCED -> "El canal de alarma estaba silenciado. Revisa si No molestar bloquea las alarmas."
        Reason.VOLUME_ZERO -> "El volumen de alarma estaba en cero y el sistema no dejó subirlo."
        Reason.AUDIO_BLOCKED -> "El sistema no dejó sonar a la app en segundo plano."
        Reason.PLAYER_FAILED -> "El reproductor de sonido falló."
        Reason.SERVICE_BLOCKED -> "El sistema no dejó arrancar el servicio que suena."
        Reason.MUTED -> "Tenías en pausa a esa persona o a todas."
        Reason.NO_PERMISSION -> "Esa persona no tenía permiso."
        Reason.PERMISSION_ENDED -> "El permiso de esa persona había terminado."
        Reason.OUTSIDE_SCHEDULE -> "Estaba fuera del horario que le permites."
        null -> "Motivo desconocido."
    }
}
