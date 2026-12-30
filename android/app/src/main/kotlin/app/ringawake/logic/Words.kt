package app.ringawake.logic

import app.ringawake.core.FOREVER
import app.ringawake.core.SECOND
import app.ringawake.core.MINUTE
import app.ringawake.sync.AlarmState
import app.ringawake.sync.Answer
import app.ringawake.sync.Friend
import app.ringawake.sync.Lasts
import app.ringawake.sync.Mode
import app.ringawake.sync.NoticeKind
import app.ringawake.sync.Outgoing
import app.ringawake.sync.Settings

// The texts that say what happened. Those of the states are those of docs/decisiones.md, word for word. They never say more than what
// the phone confirmed, and nothing about what comes after "La apagó" (D29).

const val SOMEONE = "Alguien que ya no está en tu lista"
const val STALE_NOTE = "Si deja de estar disponible, puede tardar unas horas en verse aquí."

fun stateText(state: AlarmState, repeats: Boolean): String = when (state) {
    AlarmState.SENT -> "Enviando"
    AlarmState.AWAITING_APPROVAL -> "Esperando que la acepte"
    AlarmState.STORED -> if (repeats) "Programada" else "Lista en su celular"
    AlarmState.RINGING -> "Sonando"
    AlarmState.PAUSED_BETWEEN_ROUNDS -> "Nadie la apagó todavía. Volverá a sonar"
    AlarmState.STOPPED -> "La apagó. Aún no ha confirmado que despertó"
    AlarmState.AWAKE -> "Confirmó que despertó"
    AlarmState.NO_ANSWER -> "Sonó y nadie la apagó. Llámale"
    AlarmState.LATE -> "No ha llegado. Llámale"
    AlarmState.NOT_DELIVERED -> "No llegó. Ya no sonará"
    AlarmState.UNCONFIRMED -> "Debió sonar, pero su celular no lo confirma. Llámale"
    AlarmState.NOT_RUNG -> "No sonó. Llámale"
    AlarmState.CANCEL_PENDING -> "Cancelación pendiente: aún puede sonar"
    AlarmState.CANCELLED -> "Cancelada"
    AlarmState.UNAVAILABLE -> "No disponible ahora"
    AlarmState.UNKNOWN -> "Actualiza la app para ver su estado"
}

fun stateText(alarm: Outgoing) = stateText(alarm.state, alarm.repeat != null)

/** Under the state. */
fun detailText(alarm: Outgoing, clock: Clock): String {
    val repeats = alarm.repeat != null
    return when (alarm.state) {
        AlarmState.SENT -> if (alarm.isNow) "Esperando respuesta de su celular." else "Su celular todavía no confirma que la guardó."
        AlarmState.STORED -> when {
            alarm.isNow -> "Su celular ya la recibió. Puede tardar unos segundos en sonar."
            repeats -> "Ya la aceptó. Aquí no se ve el resultado de cada día."
            else -> "Está guardada en su celular y no necesita internet para sonar."
        }
        AlarmState.AWAITING_APPROVAL -> if (repeats) "Las que se repiten siempre hay que aceptarlas. Hasta entonces no suena." else "Si no la acepta, no sonará."
        AlarmState.RINGING -> "Si no la apaga, su celular vuelve a sonar solo."
        AlarmState.PAUSED_BETWEEN_ROUNDS -> "Su celular hace una pausa entre una ronda y otra."
        AlarmState.STOPPED -> "Apagarla no confirma que se levantó."
        AlarmState.AWAKE -> "Lo confirmó en su celular."
        AlarmState.NO_ANSWER -> "Terminaron todas las rondas."
        AlarmState.LATE -> "Su celular no contesta. Todavía puede sonar hasta las ${clock.time(alarm.at + Limits.START_WINDOW)}."
        AlarmState.NOT_DELIVERED -> "Su celular no la recibió a tiempo. Puede estar apagado o sin internet."
        AlarmState.UNCONFIRMED -> "Puede haberse apagado o quedado sin internet."
        AlarmState.NOT_RUNG -> "La tenía guardada, pero no pudo sonar."
        AlarmState.CANCEL_PENDING -> "Su celular aún no confirma que la quitó."
        AlarmState.CANCELLED -> "Su celular confirmó que ya no sonará."
        AlarmState.UNAVAILABLE -> if (repeats) "Por ahora no cuentes con que suene." else "No cuentes con que suene."
        AlarmState.UNKNOWN -> "El servidor dice algo que esta versión no entiende. No cuentes con que haya sonado."
    }
}

fun stepText(step: Step, progress: Progress): String = when (step) {
    Step.SENT -> if (progress == Progress.CURRENT) "Enviando" else "Enviada"
    Step.STORED -> "Lista en su celular"
    Step.RINGING -> "Sonando"
    Step.STOPPED -> "La apagó"
    Step.AWAKE -> "Confirmó que despertó"
}

fun expectText(found: Expectation, range: String, clock: Clock): String = when (found) {
    Expectation.Rings -> "Dentro de su horario ($range): sonará sin que tenga que aceptarla."
    Expectation.Outside -> "Fuera de su horario ($range): tendrá que aceptarla."
    Expectation.Asks -> "Tendrá que aceptarla antes."
    Expectation.Repeats -> "Al repetirse, tendrá que aceptarla. Termina sola a los 30 días."
    Expectation.NoPermission -> "No te ha dado permiso."
    is Expectation.DayFull -> "Ya tiene ${found.limit} tuyas el mismo día, que es su límite."
    is Expectation.TooMany -> "Ya tiene ${found.limit} tuyas pendientes, que es el máximo."
    is Expectation.TooClose -> "Ya tiene una tuya a las ${clock.time(found.time)}. Deja al menos 10 minutos."
    Expectation.NoText -> "No recibe mensajes: le llegará sin texto."
}

fun lookOf(found: Expectation): Look = when (found) {
    Expectation.Rings -> Look.OK
    Expectation.Outside, Expectation.Asks, Expectation.Repeats -> Look.WARN
    Expectation.NoText -> Look.PLAIN
    else -> Look.BAD
}

/** Why it was not created. `reason` null: it is not told, and it does not say more than this. */
fun reasonText(reason: String?, now: Boolean): String = when (reason) {
    "outside_schedule" -> if (now) "Ahora está fuera de su horario." else "Esa hora está fuera de su horario."
    "limit_reached" -> if (now) "Ya usaste los intentos de hoy." else "Llegaste al límite de alarmas para esta persona."
    "too_soon" -> if (now) "Espera 5 minutos desde que terminó la anterior." else "Espera unos minutos y vuelve a intentarlo."
    "too_close" -> if (now) "Hay otra muy cerca." else "Hay otra tuya a menos de 10 minutos."
    "in_past" -> if (now) "Esa hora ya pasó." else "Esa hora ya pasó en su celular."
    else -> "No disponible ahora"
}

/** What to say when something with the server did not end well. Null: it did, or there is nothing to say. */
fun problemText(answer: Answer<*>, clock: Clock): String? = when (answer) {
    is Answer.Done -> null
    is Answer.Refused -> refusalText(answer.code, answer.retryAfterSeconds, clock)
    is Answer.Offline ->
        if (answer.maybeSent) "Se cortó la conexión y no sabemos si llegó. Repetirlo no lo hace dos veces."
        else "No se pudo conectar y no se envió nada. Revisa tu internet e inténtalo otra vez."
    Answer.SignedOut -> "Tu sesión se cerró."
    Answer.NotApproved -> "No se confirmó con huella o PIN, así que no cambió nada."
    Answer.NeedsScreenLock -> "Este celular no tiene bloqueo de pantalla. Actívalo en los ajustes del celular: sin él no se pueden dar permisos."
    is Answer.KeyNotReady -> answer.worksFrom?.let { "La clave de este celular es nueva. Por seguridad, podrás dar permisos ${clock.moment(it)}." }
        ?: "La clave de este celular cambió. Vuelve a intentarlo."
}

private fun refusalText(code: String, retry: Long?, clock: Clock): String {
    val seconds = retry ?: 60
    val again = if (seconds < 90) "en ${maxOf(1, seconds)} segundos" else clock.moment(clock.now + seconds * SECOND + MINUTE)
    return when (code) {
        "bad_request" -> "Hay un dato que no es válido. Revísalo."
        "wrong_code_kind" -> "Ese código es de otro tipo. Los de invitación sirven para vincularse y los de sesión para abrir tu cuenta."
        "own_invite" -> "Esa invitación es tuya. Pásasela a quien quieras vincular."
        "wrong_match" -> "Ese no era. La vinculación se anuló por seguridad: crea otra invitación."
        "signup_closed" -> "Por ahora no se admiten cuentas nuevas."
        "phone_only" -> "Esto solo se puede hacer en el celular que suena."
        "approval_required", "approval_invalid" -> "La aprobación no sirvió. Inténtalo otra vez."
        "not_found" -> "Eso ya no existe."
        "invalid_code" -> "Ese código no existe, ya se usó o venció. Pide otro."
        "conflict" -> "Esto cambió mientras tanto. Ya ves la versión actual."
        "finished" -> "Esa alarma ya terminó."
        "already_linked" -> "Ya tienen un vínculo."
        "unavailable" -> "No disponible ahora"
        "outside_schedule" -> "Una alarma guardada no se puede mover fuera de su horario. Crea otra: tendrá que aceptarla."
        "too_soon" -> reasonText(code, now = true)
        "too_close", "in_past" -> reasonText(code, now = false)
        "limit_reached" -> "Llegaste al límite."
        "needs_acceptance" -> "Para cambiarla, cancélala y crea otra: ya la aceptó como está."
        "too_large" -> "Es demasiado largo."
        // Hours: it is the limit of the whole day, not of the last minute (D48).
        "rate_limited" -> if (seconds >= 3600) "Se alcanzó el límite diario. Podrás volver a intentarlo $again." else "Demasiadas peticiones seguidas. Vuelve a intentarlo $again."
        "too_many_attempts" -> "Demasiados códigos equivocados. Vuelve a intentarlo $again."
        "try_again" -> "El servidor está ocupado. Vuelve a intentarlo $again."
        "key_unavailable" -> "El celular no pudo usar su clave para confirmar, así que no cambió nada. Vuelve a intentarlo."
        "no_space" -> "No se pudo guardar en este celular. Revisa que tenga espacio libre e inténtalo otra vez."
        "internal" -> "El servidor falló. Inténtalo otra vez."
        else -> "El servidor respondió algo que esta versión no entiende. Puede que haya que actualizar la app."
    }
}

fun noticeText(kind: NoticeKind, name: String): String = when (kind) {
    NoticeKind.WILL_NOT_RING -> "La alarma para $name ya no está disponible"
    NoticeKind.NOT_STORED_YET -> "El celular de $name todavía no tiene la alarma"
    NoticeKind.STILL_WAITING -> "$name todavía no acepta la alarma"
    NoticeKind.REPEAT_ENDING -> "La alarma repetida para $name está por terminar. Si quieres seguir, crea otra"
    NoticeKind.GRANT_EXPIRING -> "El permiso de $name vence pronto. Renuévalo en su ficha"
    NoticeKind.PERSON_CHANGED_PHONE -> "$name entró en un celular nuevo. Confirma que es esa persona"
    NoticeKind.UNKNOWN -> "Hay un aviso sobre $name que esta versión no entiende. Actualiza la app"
}

/** Notices about somebody and not about an alarm. */
val NoticeKind.aboutFriend get() = this == NoticeKind.GRANT_EXPIRING || this == NoticeKind.PERSON_CHANGED_PHONE

/** What a friend may do here, in one line. */
fun allowText(friend: Friend, clock: Clock, allPausedUntil: Long): String {
    val allowed = friend.iAllow ?: return "Sin permiso"
    val paused = maxOf(friend.pausedUntil, allPausedUntil)
    return when {
        friend.suspended -> "Entró en un celular nuevo. Confirma que es esa persona"
        paused > clock.now -> if (paused >= FOREVER) "En pausa" else "En pausa ${clock.until(paused)}"
        friend.expiresAt?.let { it <= clock.now } == true -> "Su permiso venció"
        else -> {
            val what = when {
                allowed.mode == Mode.ASK -> "Tienes que aceptar cada alarma"
                allowed.wakeNow -> "Ahora y a una hora, ${clock.range(allowed.startMin, allowed.endMin)}"
                else -> "Solo a una hora, ${clock.range(allowed.startMin, allowed.endMin)}"
            }
            val ends = friend.expiresAt
            if (allowed.lasts == Lasts.UNTIL_UNUSED_90_DAYS || ends == null) what else "$what. Vence ${clock.moment(ends)}"
        }
    }
}

fun lastsText(lasts: Lasts) = when (lasts) {
    Lasts.UNTIL_UNUSED_90_DAYS -> "Tras 90 días sin usarse"
    Lasts.ONE_DAY -> "En 24 horas"
    Lasts.SEVEN_DAYS -> "En 7 días"
}

/** Whether `new` gives more than `old`. Only to say beforehand that the finger will be asked for: the server decides. */
fun widens(old: Settings?, new: Settings): Boolean {
    if (old == null) return true
    fun minutes(s: Settings) = (0 until 24 * 60).filterTo(HashSet()) { inSchedule(it, s.startMin, s.endMin) }
    return old.mode == Mode.ASK && new.mode == Mode.ALLOW || !old.wakeNow && new.wakeNow || new.nowPerDay > old.nowPerDay || new.alarmsPerDay > old.alarmsPerDay ||
        !old.allowText && new.allowText || !old.speakText && new.speakText || old.lasts != new.lasts || !minutes(old).containsAll(minutes(new))
}
