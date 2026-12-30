package app.ringawake.logic

import app.ringawake.core.AlarmEngine
import app.ringawake.core.MINUTE
import app.ringawake.core.Mode
import app.ringawake.core.Row
import app.ringawake.core.Scene

/** What the alarm screen says: little, and only what can be told on a locked phone. */
data class Face(
    val mode: Mode,
    val title: String,
    /** Under the title: what comes next. */
    val foot: String? = null,
    /** Whoever wakes one up, with their color. A null name is not known yet. */
    val people: List<Pair<String?, Int>> = emptyList(),
    /** What a friend wrote. Never while the phone is locked. */
    val text: String? = null,
    /** Minutes of "Posponer", which only exists for one's own (D21). */
    val snooze: Int? = null,
    /** Who can be silenced until tomorrow (D14). */
    val senders: List<String> = emptyList(),
    val mute: String? = null,
) {
    /** Something sounds or is about to sound again. */
    val rings get() = mode == Mode.RINGING || mode == Mode.PAUSED
}

/**
 * [nameOf] and [aboutOf] answer null before the first unlock: then it is only "a friend". [locked]: the message waits, because
 * whoever passes by could read it.
 */
fun faceOf(scene: Scene, clock: Clock, locked: Boolean, nameOf: (String) -> String?, aboutOf: (String) -> String?, colorOf: (String) -> Int): Face {
    val theirs = scene.rows.filter { it.alarm.sender != null }
    val senders = theirs.mapNotNull { it.alarm.sender }.distinct()
    val left = scene.until?.let { it - clock.now }?.coerceAtLeast(0)
    val texts = theirs.mapNotNull { aboutOf(it.alarm.id) }.distinct()
    val after = scene.mode == Mode.WAITING || scene.mode == Mode.CHECKING
    return Face(
        mode = scene.mode,
        title = when (scene.mode) {
            Mode.CHECKING -> "¿Ya despertaste?"
            Mode.WAITING -> "Alarma apagada"
            else -> if (senders.isEmpty()) ownTitle(scene.rows, aboutOf) else wants(senders.map(nameOf))
        },
        foot = when (scene.mode) {
            Mode.CHECKING -> left?.let { "Si no respondes en ${countdown(it)}, volverá a sonar" }
            Mode.WAITING -> left?.let { "Si no confirmas, te preguntaremos en ${countdown(it)}" }
            Mode.PAUSED -> left?.let { "Volverá a sonar en ${countdown(it)}" }
            Mode.HELD -> left?.let { "Estás en una llamada. Sonará en ${countdown(it)} aunque siga" }
            Mode.SNOOZED -> scene.until?.let { "Pospuesta hasta las ${clock.time(it)}" }
            else -> null
        },
        people = if (after) emptyList() else senders.map { nameOf(it) to colorOf(it) },
        text = when {
            texts.isEmpty() || scene.mode == Mode.CHECKING -> null
            locked -> "Hay un mensaje. Lo verás al desbloquear"
            else -> texts.joinToString("\n") { "«$it»" }
        },
        snooze = if (scene.canSnooze) (scene.rows.minOf { it.alarm.insistence.snoozeMs } / MINUTE).toInt().coerceAtLeast(1) else null,
        senders = senders,
        mute = when {
            senders.isEmpty() -> null
            senders.size > 1 -> "Silenciar a los ${senders.size} hasta mañana"
            else -> "Silenciar a ${nameOf(senders[0]) ?: "esta persona"} hasta mañana"
        },
    )
}

private fun ownTitle(rows: List<Row>, aboutOf: (String) -> String?): String =
    rows.firstNotNullOfOrNull { aboutOf(it.alarm.id) } ?: when {
        rows.any { it.alarm.id.startsWith(TEST) } -> "Prueba"
        rows.any { it.alarm.group == AlarmEngine.NAP } -> "Siesta"
        else -> "Alarma"
    }

private fun wants(names: List<String?>): String {
    val known = names.filterNotNull()
    return when {
        names.size == 1 -> "${known.firstOrNull() ?: "Alguien de tus amigos"} quiere despertarte"
        known.isEmpty() -> "${names.size} amigos quieren despertarte"
        known.size == names.size && names.size == 2 -> "${list(known)} quieren despertarte"
        else -> "${known[0]} y ${names.size - 1} más quieren despertarte"
    }
}
