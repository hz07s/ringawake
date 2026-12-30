package app.ringawake.logic

import app.ringawake.ring.Check
import app.ringawake.ring.Health
import app.ringawake.ring.Screen

/** The steps of the short start. The ones that are already right are not shown. */
enum class Start(val check: String? = null) {
    HELLO,
    NOTIFICATIONS("Notificaciones"),
    EXACT("Alarmas exactas"),
    SCREEN("Pantalla completa"),
    BATTERY("Batería"),

    /** What each brand adds and Android does not let be read. */
    BRAND,
    TRY,
    END,
}

fun World.checkOf(step: Start): Check? = step.check?.let { name -> checks?.firstOrNull { it.name == name } }

/** The next step with something to do. */
fun World.after(step: Start): Start = Start.entries.first {
    it > step && when {
        it == Start.BRAND -> guide.strict
        it.check != null -> checkOf(it).let { check -> check != null && check.health != Health.OK }
        else -> true
    }
}

/** What to fix first: what stops an alarm goes before what could stop it. */
fun World.worst(): Check? = checks.orEmpty().let { all -> all.firstOrNull { it.health == Health.BROKEN } ?: all.firstOrNull { it.health == Health.WARNING } }

fun World.toFix(): Int = checks.orEmpty().count { it.health == Health.BROKEN || it.health == Health.WARNING }

fun lookOf(health: Health): Look = when (health) {
    Health.OK -> Look.OK
    Health.WARNING -> Look.WARN
    Health.BROKEN -> Look.BAD
    Health.UNKNOWN -> Look.PLAIN
}

/** Never "good" for what could not be read. */
fun healthText(health: Health): String = when (health) {
    Health.OK -> "Bien"
    Health.WARNING -> "Conviene cambiarlo"
    Health.BROKEN -> "Hay que cambiarlo"
    Health.UNKNOWN -> "Sin comprobar"
}

/** Where it is changed, if what has to be done is a permission that is asked for here. */
fun World.asksHere(check: Check): Boolean = check.screen == Screen.NOTIFICATIONS && asksNotifications
