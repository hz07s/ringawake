package app.ringawake

import app.ringawake.core.Alarm
import app.ringawake.core.AlarmEngine
import app.ringawake.core.Insistence
import app.ringawake.core.Kind
import app.ringawake.core.LocalTimes
import app.ringawake.core.MINUTE
import app.ringawake.core.Mode
import app.ringawake.core.Outcome
import app.ringawake.core.OwnAlarm
import app.ringawake.core.Phase
import app.ringawake.core.Reason
import app.ringawake.core.Repeat
import app.ringawake.core.Row
import app.ringawake.core.SECOND
import app.ringawake.core.Scene
import app.ringawake.core.Trace
import app.ringawake.logic.Book
import app.ringawake.logic.Clock
import app.ringawake.logic.Form
import app.ringawake.logic.Group
import app.ringawake.logic.Looking
import app.ringawake.logic.Remote
import app.ringawake.logic.Taste
import app.ringawake.logic.Waking
import app.ringawake.logic.World
import app.ringawake.ring.Check
import app.ringawake.ring.DeviceGuide
import app.ringawake.ring.Health
import app.ringawake.ring.Screen
import app.ringawake.sync.AlarmState
import app.ringawake.sync.Card
import app.ringawake.sync.Device
import app.ringawake.sync.Friend
import app.ringawake.sync.IncomingAlarm
import app.ringawake.sync.Invite
import app.ringawake.sync.Link
import app.ringawake.sync.LinkState
import app.ringawake.sync.LoginSeen
import app.ringawake.sync.Me
import app.ringawake.sync.Notice
import app.ringawake.sync.NoticeKind
import app.ringawake.sync.Outgoing
import app.ringawake.sync.OutgoingRepeat
import app.ringawake.sync.Settings
import app.ringawake.sync.Stage
import app.ringawake.sync.State
import app.ringawake.sync.Terms
import app.ringawake.sync.Timed
import java.time.LocalDateTime
import java.time.ZoneId

/** The same people and hours as in the approved design. Tuesday, December 29, 2026, 22:48 in Arequipa. */
object Samples {
    val ZONE: ZoneId = ZoneId.of("America/Lima")
    fun at(text: String): Long = LocalTimes.instant(LocalDateTime.parse(text), ZONE)
    val NOW = at("2026-12-29T22:48")
    val CLOCK = Clock(NOW, ZONE)

    /** Within the schedule of everybody. */
    val DAY = Clock(NOW - 6 * 3_600_000L, ZONE)

    fun terms(ask: Boolean = false, wakeNow: Boolean = true, text: Boolean = true) =
        Terms(if (ask) app.ringawake.sync.Mode.ASK else app.ringawake.sync.Mode.ALLOW, wakeNow, 300, 1320, 3, 3, text)

    fun friend(person: String, name: String, since: Long, terms: Terms? = terms(), allow: Settings? = Settings(), suspended: Boolean = false) =
        Friend(person, name, since, terms, allow, null, 0, suspended)

    val ANA = friend("ana", "Ana", 1)
    val BETO = friend("beto", "Beto", 2, allow = null)
    val DIEGO = friend("diego", "Diego", 3)
    val LUCIA = friend("lucia", "Lucía", 4, terms = terms(ask = true))

    fun sent(id: String, to: String, state: AlarmState, time: String? = null, date: String = "2026-12-30", group: String? = null, days: List<Int>? = null, text: Boolean = false) = Outgoing(
        alarm = id, group = group, to = to, kind = if (time == null) "now" else "at", rev = 1, date = time?.let { date }, localTime = time, at = time?.let { at("${date}T$it") } ?: (NOW - MINUTE), hasText = text, text = "Tu exposición es a las 8".takeIf { text },
        state = state, repeat = days?.let { OutgoingRepeat(it, at("2027-01-28T00:00")) },
    )

    val NETWORKS = OwnAlarm("redes", "06:30", setOf(1, 2, 3, 4, 5))
    private val OWNS = listOf(NETWORKS, OwnAlarm("domingo", "09:30", setOf(7), enabled = false))

    fun pending(own: OwnAlarm, at: Long) = Row(Alarm(own.id, at, local = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(at), ZONE).toString(), repeat = Repeat(own.weekdays, "2026-12-01"), insistence = own.insistence))

    fun closed(id: String, at: Long, outcome: Outcome, sender: String? = null, reason: Reason? = null, delay: Long? = 2 * SECOND) = Row(
        Alarm(id, at, sender = sender, reported = sender != null), Phase.CLOSED, null, round = if (delay == null) 0 else 1, outcome = outcome, trace = Trace(soundedAt = delay?.let { at + it }, reason = reason),
    )

    private val PAST = listOf(
        closed("a1", at("2026-12-29T06:40"), Outcome.AWAKE, "ana"), closed("redes@1", at("2026-12-29T06:30"), Outcome.STOPPED),
        closed("a2", at("2026-12-28T23:10"), Outcome.REFUSED, "diego", Reason.OUTSIDE_SCHEDULE, null), closed("domingo@1", at("2026-12-27T09:30"), Outcome.NOT_RUNG, null, Reason.DEVICE_OFF, null),
    )

    val INCOMING = IncomingAlarm("i1", "ana", "Ana", false, false, at("2026-12-30T07:00"), null, null, "Tu exposición es a las 8")
    val WEEKLY = IncomingAlarm("i2", "diego", "Diego", false, false, at("2027-01-02T08:00"), setOf(6), null, null)
    val PROPOSED = IncomingAlarm("i3", "lucia", "Lucía", true, false, at("2026-12-31T05:15"), setOf(4), null, "Gimnasio")

    val OK = listOf(
        Check("Alarmas exactas", Health.OK, "El sistema entregará cada alarma a su hora."), Check("Notificaciones", Health.OK, "Encendidas."),
        Check("Pantalla completa", Health.OK, "Puede encender la pantalla para mostrar «Apagar»."), Check("Batería", Health.OK, "Sin restricciones."),
        Check("Arranque tras reiniciar", Health.UNKNOWN, "Reinicia el celular y espera 10 minutos para comprobarlo."),
    )
    val BROKEN = OK.map {
        when (it.name) {
            "Notificaciones" -> it.copy(health = Health.BROKEN, detail = "Están apagadas: sonaría sin nada para apagarla.", screen = Screen.NOTIFICATIONS)
            "Batería" -> it.copy(health = Health.WARNING, detail = "El ahorro de batería puede cerrarla. Elige «Sin restricciones».", screen = Screen.BATTERY)
            else -> it
        }
    }

    /** Without an account: only the alarm clock. */
    val ALONE = World(
        clock = CLOCK, taste = Taste(welcomed = true), web = "https://ringawake.example", owns = OWNS, ownNames = mapOf("redes" to "Clase de Redes", "domingo" to "Domingo sin apuro"),
        rows = listOf(pending(NETWORKS, at("2026-12-30T06:30"))) + PAST.filter { it.alarm.sender == null }, checks = OK, guide = DeviceGuide.of("Xiaomi", "RingAwake"),
    )

    val EMPTY = ALONE.copy(owns = emptyList(), rows = emptyList(), ownNames = emptyMap())

    val STATE = State(
        stage = Stage.OPEN, me = Me("yo", "Carlos", "America/Lima", "d1", "d1", null, 6), ringsHere = true, friends = listOf(ANA, BETO, DIEGO, LUCIA), incoming = listOf(PROPOSED, INCOMING, WEEKLY),
        outgoing = listOf(
            sent("s1", "beto", AlarmState.STORED, "07:30", text = true), sent("g1", "beto", AlarmState.STORED, "08:00", group = "g"), sent("g2", "diego", AlarmState.AWAITING_APPROVAL, "08:00", group = "g"),
            sent("s2", "lucia", AlarmState.STORED, "05:45", days = listOf(1, 3)),
        ),
        syncedAt = NOW,
    )

    val FULL = ALONE.copy(
        account = STATE, rows = ALONE.rows + PAST.filter { it.alarm.sender != null }, book = Book(groups = listOf(Group("g", "Exposición de Redes", listOf("beto", "diego", "lucia"))), phones = mapOf("beto" to "987 654 321")),
        cards = mapOf("ana" to Card(true, 3), "beto" to Card(true, 2), "diego" to Card(false, 3)),
    )

    fun World.account(change: State.() -> State) = copy(account = account.change())
    fun World.waking(state: AlarmState) = account { copy(outgoing = listOf(sent("w", "beto", state, text = true))) }

    fun scene(mode: Mode, sender: String? = "ana", until: Long? = null, insistence: Insistence = if (sender == null) Insistence.OWN else Insistence()) = Scene(
        mode, listOf(Row(Alarm(if (sender == null) "redes" else "i1", NOW, sender = sender, reported = sender != null, insistence = insistence, kind = Kind.SCHEDULED), Phase.RINGING, until)),
    )

    val NAP = Row(Alarm("nap:1", NOW + 20 * MINUTE, group = AlarmEngine.NAP, insistence = Insistence.OWN))

    private val INVITE = Invite("v1", NOW + 86_400_000, Timed("f_" + "A".repeat(22), NOW + 540_000), Timed("7K3M-Q2ZX", NOW + 3_540_000), Timed("f_" + "B".repeat(22), NOW + 86_000_000))
    fun link(state: LinkState) = Link("ines", "Inés", state, 9, if (state == LinkState.WAITING_OTHER) 47 else null, if (state == LinkState.CONFIRM_HERE) listOf(12, 47, 83) else null)
    fun World.linking(state: LinkState) = account { copy(linking = listOf(link(state))) }

    val FORM = Form(time = "06:30", friends = listOf("beto"), name = "Clase de Redes", text = "Tu exposición es a las 8")

    /** Each screen in each of its states: what the photographs show and what the tests of accessibility walk through. */
    val SCREENS: Map<String, Pair<Route, World>> = linkedMapOf(
        "alarmas" to (Route.Alarms to FULL),
        "alarmas-sin-cuenta" to (Route.Alarms to ALONE),
        "alarmas-vacia" to (Route.Alarms to EMPTY),
        "alarmas-cargando" to (Route.Alarms to EMPTY.copy(owns = null)),
        "alarmas-sin-red" to (Route.Alarms to FULL.copy(online = false, checks = BROKEN)),
        "alarmas-sonando" to (Route.Alarms to FULL.copy(scene = scene(Mode.RINGING))),
        "nueva" to (Route.Alarm to FULL.copy(form = FORM)),
        "nueva-12h" to (Route.Alarm to ALONE.copy(form = Form(time = "18:05", weekdays = setOf(1, 2, 3)), clock = CLOCK.copy(hours24 = false))),
        "nueva-rechazada" to (Route.Alarm to FULL.copy(form = FORM.copy(me = false, friends = listOf("beto", "lucia"), refused = mapOf("beto" to "Hay otra tuya a menos de 10 minutos.")))),
        "editar" to (Route.Alarm to ALONE.copy(form = Form(own = "redes", time = "06:30", weekdays = setOf(1, 2, 3, 4, 5), name = "Clase de Redes"))),
        "sonido" to (Route.Sound(Route.Sound.Of.MINE) to ALONE),
        "sonido-amigos" to (Route.Sound(Route.Sound.Of.FRIENDS) to FULL),
        "siesta" to (Route.Nap to ALONE),
        "inicio" to (Route.Welcome to ALONE.copy(checks = BROKEN)),
        "puede-sonar" to (Route.Checkup to ALONE.copy(checks = BROKEN)),
        "puede-sonar-bien" to (Route.Checkup to ALONE),
        "guia" to (Route.Guide to ALONE),
        "amigos" to (Route.Friends to FULL),
        "amigos-de-dia" to (Route.Friends to FULL.copy(clock = DAY)),
        "amigos-sin-cuenta" to (Route.Friends to ALONE),
        "amigos-sin-nadie" to (Route.Friends to FULL.account { copy(friends = emptyList(), incoming = emptyList(), outgoing = emptyList()) }.copy(book = Book())),
        "amigos-celular-nuevo" to (Route.Friends to FULL.account { copy(friends = listOf(ANA.copy(suspended = true), BETO), linking = listOf(link(LinkState.CONFIRM_HERE)), notices = listOf(Notice("n", NoticeKind.GRANT_EXPIRING, "ana", null, NOW))) }),
        "amigos-sin-servidor" to (Route.Friends to ALONE.copy(hasServer = false)),
        "ficha" to (Route.Person("ana") to FULL),
        "ficha-sin-permiso" to (Route.Person("beto") to FULL),
        "permiso" to (Route.Allow("ana") to FULL),
        "permiso-sin-bloqueo" to (Route.Allow("beto") to FULL.copy(screenLock = false)),
        "grupo" to (Route.EditGroup("g") to FULL),
        "crear-cuenta" to (Route.SignUp to ALONE),
        "invitar" to (Route.Invite to FULL.copy(invite = Remote(INVITE))),
        "codigo" to (Route.EnterCode to FULL),
        "invitacion" to (Route.Invitation("f_x") to FULL.copy(invitation = Looking("f_x", Remote("Inés")))),
        "confirmar-elegir" to (Route.Confirm("ines") to FULL.linking(LinkState.CONFIRM_HERE)),
        "confirmar-decir" to (Route.Confirm("ines") to FULL.linking(LinkState.WAITING_OTHER)),
        "confirmar-listo" to (Route.Confirm("beto") to FULL),
        "despertar-de-dia" to (Route.Wake(listOf("beto")) to FULL.copy(clock = DAY)),
        "despertar" to (Route.Wake(listOf("beto")) to FULL),
        "despertar-varios" to (Route.Wake(listOf("beto", "diego", "lucia")) to FULL.copy(waking = Waking(mapOf("diego" to "Ahora está fuera de su horario.")))),
        "despertar-sin-red" to (Route.Wake(listOf("beto")) to FULL.copy(online = false, waking = Waking(problem = "No se pudo conectar y no se envió nada. Revisa tu internet e inténtalo otra vez."))),
        "seguimiento-sonando" to (Route.Track("w") to FULL.waking(AlarmState.RINGING)),
        "seguimiento-no-llega" to (Route.Track("w") to FULL.waking(AlarmState.LATE)),
        "seguimiento-apagada" to (Route.Track("w") to FULL.waking(AlarmState.STOPPED)),
        "seguimiento-despierto" to (Route.Track("w") to FULL.waking(AlarmState.AWAKE)),
        "seguimiento-guardada" to (Route.Track("s1") to FULL),
        "seguimiento-repetida" to (Route.Track("s2") to FULL),
        "seguimiento-varios" to (Route.TrackGroup("g") to FULL),
        "entrante" to (Route.Incoming("i1") to FULL),
        "entrante-repetida" to (Route.Incoming("i2") to FULL),
        "entrante-propuesta" to (Route.Incoming("i3") to FULL),
        "actividad" to (Route.Activity to FULL),
        "actividad-vacia" to (Route.Activity to EMPTY),
        "ajustes" to (Route.Settings to FULL),
        "sesiones" to (Route.Sessions to FULL.copy(devices = Remote(listOf(Device("d1", "android", "Redmi Note 13", NOW - 864_000_000, true, true), Device("d2", "web", "Chrome en Windows", NOW - 86_400_000, false, false))))),
        "otro-aparato" to (Route.Elsewhere to FULL),
        "otro-aparato-aprobar" to (Route.Elsewhere to FULL.copy(approving = Looking("d_x", Remote(LoginSeen("web", "Chrome en Windows", NOW + 200_000))))),
        "bloqueados" to (Route.Blocked to FULL),
        "privacidad" to (Route.Privacy to FULL),
        "no-existe" to (Route.Track("x") to FULL),
    )
}
