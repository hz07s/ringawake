package app.ringawake.sync

import app.ringawake.core.Kind
import app.ringawake.core.Order
import app.ringawake.core.Phase
import app.ringawake.core.Remote
import app.ringawake.core.SECOND
import java.security.SecureRandom
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

enum class Stage {
    /** The phone was turned on and nobody has unlocked it: it is not known yet whether there is an account. */
    LOCKED,
    NONE,
    OPEN,

    /** It was closed from another place, for example the web. Say it once, and then [Account.understood]. */
    CLOSED_ELSEWHERE,

    /** What this phone knew of the account cannot be read, so nothing of friends rings here. Say it, and then [Account.understood]. */
    UNREADABLE,
}

/** [UNKNOWN]: nothing was asked yet. */
enum class Connection { UNKNOWN, ONLINE, OFFLINE }

/** Everything that the interface shows about friends. One's own alarms are in `RingController`. */
data class State(
    val stage: Stage = Stage.LOCKED,
    val me: Me? = null,
    /** False: another phone of this account rings instead of this one. */
    val ringsHere: Boolean = false,
    val friends: List<Friend> = emptyList(),
    /** Half linked: somebody still has to choose a number. */
    val linking: List<Link> = emptyList(),
    val blocked: List<Blocked> = emptyList(),
    val invites: List<PendingInvite> = emptyList(),
    /** What friends set for this phone: what waits for an answer goes first. */
    val incoming: List<IncomingAlarm> = emptyList(),
    val outgoing: List<Outgoing> = emptyList(),
    val notices: List<Notice> = emptyList(),
    /** 0: nothing is paused. `FOREVER`: until it is removed. */
    val allPausedUntil: Long = 0,
    /** Some restriction made here is not known by the server yet. Here it already rules. */
    val restrictionsWaiting: Boolean = false,
    /** Until then nothing that allows more can be approved, because the key is new. */
    val approvalsFrom: Long? = null,
    /** Last time that the server gave everything. What it says of others can be older than it seems. */
    val syncedAt: Long? = null,
)

data class Friend(
    val person: String,
    val name: String,
    val since: Long,
    /** What they allow me. Null: they do not let me set alarms. */
    val theyAllow: Terms?,
    /** What I allow them, as this phone applies it now. Null: nothing. */
    val iAllow: Settings?,
    val expiresAt: Long?,
    /** 0: not paused. `FOREVER`: until it is removed. */
    val pausedUntil: Long,
    /** They signed in on another phone: ask whether it is them ([Account.trust]). */
    val suspended: Boolean,
)

data class IncomingAlarm(
    val id: String,
    val from: String?,
    val name: String?,
    /** It does not ring until it is accepted. */
    val asks: Boolean,
    val now: Boolean,
    /** With the clock of the phone. If it repeats, the next time. */
    val at: Long,
    val weekdays: Set<Int>?,
    /** The local day that is skipped. */
    val skip: String?,
    val text: String?,
)

/**
 * An alarm for others. Keep it and send the same one again if the answer did not come: the server recognizes it and does not
 * create another. For "wake now", only while the person is still looking at the screen.
 */
class Draft private constructor(internal val to: List<String>, internal val text: String?, internal val date: String?, internal val time: String?, internal val weekdays: List<Int>?) {
    internal val requestId = ByteArray(16).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }

    companion object {
        fun now(to: List<String>, text: String? = null) = Draft(to, text, null, null, null)

        /** `date` "2026-12-30" and `time` "07:00", of whoever receives it. With `weekdays` (1 = Monday), `date` is the first day that counts. */
        fun at(to: List<String>, date: String, time: String, text: String? = null, weekdays: Set<Int>? = null) =
            Draft(to, text, date, time, weekdays?.sorted())
    }
}

/**
 * The account of whoever uses this phone, for the interface. What restricts (pause, revoke, block, decline, skip) is not here but in
 * `RingController`: it works at once and without a network, and this class takes it to the server when it can.
 */
class Account(
    private val remote: Remote,
    private val vault: Vault,
    server: String,
    private val approver: Approver,
    private val here: Here,
    clock: () -> Long = System::currentTimeMillis,
    http: OkHttpClient = OkHttpClient(),
    doubtMs: Long = Syncer.DOUBT_MS,
    private val io: CoroutineContext = Dispatchers.IO,
    doubted: (ms: Long, known: Boolean) -> Unit = { _, _ -> },
    news: (News) -> Unit = {},
) {
    private val api = Api(server, http)
    private val _connection = MutableStateFlow(Connection.UNKNOWN)

    /** Whether the server answers. While [watch] works it changes by itself; the rest of the time it is how the last request ended. */
    val connection: StateFlow<Connection> = _connection.asStateFlow()
    private val syncer = Syncer(remote, vault, api, approver, here, clock, doubtMs, doubted, news) { _connection.value = if (it) Connection.ONLINE else Connection.OFFLINE }
    private val again = Channel<Unit>(Channel.CONFLATED)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** Call it when something changes in `RingController`. */
    fun refresh() {
        syncer.check()
        _state.value = currentState()
    }

    // --- Messages and network: called by the Android side -----------------------------------------------

    /** If it could not even be kept, asking again later brings it. */
    suspend fun receive(data: Map<String, String>): Answer<Unit> = inside { Answer.Done(syncer.receive(data)) }

    /** Asks for everything. When opening the app, when the network comes back, after a reboot and every 6 hours. */
    suspend fun synchronize(): Answer<Unit> = inside { syncer.synchronize().map { } }

    /** Only what waits to be told. */
    suspend fun tell(): Answer<Unit> = inside { syncer.tell().map { } }

    /**
     * News at the moment, while the app is on screen: cancel it when it goes away. It reconnects by itself.
     */
    suspend fun watch() {
        var wait = SECOND
        while (true) {
            val token = withContext(io) { vault.read().session?.token } ?: return
            val messages = Channel<String>(Channel.UNLIMITED)
            val opened = CompletableDeferred<Unit>()
            val socket = api.live(token, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) { opened.complete(Unit); messages.trySend("") }
                override fun onMessage(webSocket: WebSocket, text: String) { messages.trySend(text) }
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(code, null); messages.close() }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { messages.close() }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { messages.close() }
            })
            try {
                for (message in messages) {
                    val live = runCatching { JSON.decodeFromString(LiveMessage.serializer(), message) }.getOrNull()
                    if (live?.alarm != null) inside { Answer.Done(syncer.keep(live.alarm)) } else synchronize()
                }
            } finally {
                socket.cancel()
            }
            if (opened.isCompleted) wait = SECOND
            // Closed because of the session: this finds it out. If it is the network, nothing is lost.
            synchronize()
            wait = if (withTimeoutOrNull(wait) { again.receive() } != null) SECOND else minOf(wait * 2, MOST_WAIT)
        }
    }

    /** The phone has a network again: [watch] does not wait for its turn. */
    fun networkBack() {
        again.trySend(Unit)
    }

    // --- For whoever rings, without waiting --------------------------------------------------------------------

    /** Null before the first unlock. */
    fun nameOf(person: String): String? = vault.read().snapshot?.links?.firstOrNull { it.person == person }?.name
    fun textOf(alarm: String): String? = vault.read().texts[alarm]

    /** Name of the friend and text, only if this phone lets what that person writes be read aloud (D10). */
    fun aloud(alarm: String): Pair<String, String>? {
        val secrets = vault.read()
        val from = secrets.snapshot?.incoming?.firstOrNull { it.alarm == alarm }?.from
        val link = secrets.snapshot?.links?.firstOrNull { it.person == from } ?: return null
        return if (link.iAllow?.settings?.speakText == true) secrets.texts[alarm]?.let { link.name to it } else null
    }

    // --- Account and sessions --------------------------------------------------------------------------------------

    suspend fun create(name: String): Answer<Unit> = inside {
        val (key, told) = keyNow() to Told(here.push(), here.ready(), here.zone())
        syncer.open(Session.serializer(), "/v1/people", buildJsonObject { put("name", name); describeHere(key, told) }).enter(key, told)
    }

    /** Opens on this phone the account of another one: show `code` as a QR and call [waitLogin]. */
    suspend fun startLogin(): Answer<LoginStarted> = inside {
        syncer.open(LoginStarted.serializer(), "/v1/logins", buildJsonObject { put("kind", "android"); put("label", here.label()) })
    }

    /** It ends when the other phone approves it or when the code expires. */
    suspend fun waitLogin(login: LoginStarted): Answer<Unit> = inside { claim(login) }

    /** Without it one can also enter: it is made the first time that something has to be approved. */
    private suspend fun keyNow() = try { approver.publicKey() } catch (_: KeyUnavailable) { null }

    private suspend fun claim(login: LoginStarted): Answer<Unit> {
        val (key, told) = keyNow() to Told(here.push(), here.ready(), here.zone())
        val body = buildJsonObject { describeHere(key, told); put("code", login.code); put("claim", login.claim) }
        while (true) {
            val answer = syncer.open(LoginResult.serializer(), "/v1/logins/claim", body)
            when {
                answer is Answer.Done && answer.value.session != null -> return Answer.Done(answer.value.session).enter(key, told)
                answer is Answer.Refused && answer.retryAfterSeconds == null -> return answer
                // Waiting, or without a network for a moment.
                else -> delay(((answer as? Answer.Refused)?.retryAfterSeconds ?: 2) * SECOND)
            }
        }
    }

    private fun JsonObjectBuilder.describeHere(key: String?, told: Told) {
        put("kind", "android")
        put("label", here.label())
        put("zone", told.zone)
        put("approval_key", key)
        put("push", told.push?.let { with(Syncer) { it.json() } } ?: JsonNull)
    }

    private suspend fun Answer<Session>.enter(key: String?, told: Told): Answer<Unit> = map {
        // The server believes that a phone is ready until it says otherwise.
        syncer.signIn(it, key, told.copy(ready = true))
        syncer.synchronize()
    }

    /** Whoever asks to open this account on another device: show who it is before approving. `code` as [Links] reads it. */
    suspend fun inspectLogin(code: String): Answer<LoginSeen> = ask(LoginSeen.serializer(), "POST", "/v1/logins/inspect", buildJsonObject { put("code", code) })
    suspend fun approveLogin(code: String): Answer<Unit> = act("POST", "/v1/logins/approve", buildJsonObject { put("code", code) }, why = "Abrir tu cuenta en otro aparato")

    suspend fun devices(): Answer<List<Device>> = ask(DeviceList.serializer(), "GET", "/v1/devices").map { it.devices }
    suspend fun closeDevice(device: String): Answer<Unit> = act("DELETE", "/v1/devices/$device")

    /** It needs a network: otherwise friends would still believe that this phone rings. */
    suspend fun signOut(): Answer<Unit> = inside {
        val device = vault.read().session?.device ?: return@inside Answer.SignedOut
        syncer.call(Syncer.ANY, "DELETE", "/v1/devices/$device").map { syncer.leave() }
    }

    suspend fun delete(): Answer<Unit> = inside {
        syncer.call(Syncer.ANY, "DELETE", "/v1/me", why = "Borrar tu cuenta").map { syncer.leave() }
    }

    /** [Stage.CLOSED_ELSEWHERE] or [Stage.UNREADABLE] was already read. */
    suspend fun understood(): Answer<Unit> = inside { vault.change { it.copy(closedElsewhere = false, unreadable = false) }; Answer.Done(Unit) }

    suspend fun rename(name: String): Answer<Unit> = act("PATCH", "/v1/me", buildJsonObject { put("name", name) })

    /** How many "wake now" a day, among all friends. More than before asks for the finger. */
    suspend fun setNowTotalPerDay(most: Int): Answer<Unit> = widening("PATCH", "/v1/me", buildJsonObject { put("now_total_per_day", most) }, "Permitir más avisos al día")

    /** When whoever set a repeated alarm learns that it is no longer available (D57). */
    suspend fun setRepeatChanges(value: RepeatChanges): Answer<Unit> =
        widening("PATCH", "/v1/me", buildJsonObject { put("repeat_changes", if (value == RepeatChanges.AT_ONCE) "at_once" else "later") }, "Avisar al momento")

    // --- Linking ----------------------------------------------------------------------------------------------------

    suspend fun invite(): Answer<Invite> = ask(Invite.serializer(), "POST", "/v1/invites", then = true)
    suspend fun renewQr(invite: String): Answer<Timed> = ask(RenewedQr.serializer(), "POST", "/v1/invites/$invite/renew").map { it.qr }
    suspend fun cancelInvite(invite: String): Answer<Unit> = act("DELETE", "/v1/invites/$invite")

    /** Only looks at who it is. */
    suspend fun openInvite(secret: String): Answer<InviteSeen> = ask(InviteSeen.serializer(), "POST", "/v1/invites/open", buildJsonObject { put("secret", secret) })

    /** `allow`: what they will be able to do on this phone. Null: nothing. The answer has the number to tell them. */
    suspend fun acceptInvite(secret: String, allow: Settings?): Answer<Link> =
        link("/v1/invites/accept", buildJsonObject { put("secret", secret); put("grant", allow.json()) }, allow)

    /** `match`: the number that the other person says. A wrong one cancels everything. */
    suspend fun confirm(person: String, match: Int, allow: Settings?): Answer<Link> =
        link("/v1/links/$person/confirm", buildJsonObject { put("match", match); put("grant", allow.json()) }, allow)

    private suspend fun link(path: String, body: JsonObject, allow: Settings?) =
        ask(LinkAnswer.serializer(), "POST", path, body, why = if (allow == null) null else ALLOW, then = true).map { it.link }

    // --- What I allow ---------------------------------------------------------------------------------------------------

    /** Allowing more asks for the finger or the PIN; allowing less never does. */
    suspend fun allow(person: String, settings: Settings): Answer<Unit> = widening("PUT", "/v1/links/$person/grant", with(Syncer) { settings.json() }, ALLOW)
    suspend fun renew(person: String): Answer<Unit> = widening("POST", "/v1/links/$person/grant/renew", null, "Renovar su permiso")
    suspend fun resume(person: String): Answer<Unit> = act("POST", "/v1/links/$person/resume", why = "Quitar la pausa")
    suspend fun resumeAll(): Answer<Unit> = act("POST", "/v1/resume", why = "Quitar la pausa de todos")

    /** "Yes, it is them", after they changed phones. */
    suspend fun trust(person: String): Answer<Unit> = act("POST", "/v1/links/$person/trust", why = "Confirmar que es esa persona")
    suspend fun unblock(person: String): Answer<Unit> = act("DELETE", "/v1/blocks/$person", why = "Desbloquear")

    /** A proposed alarm. Declining is `RingController.decline`. */
    suspend fun accept(alarm: String): Answer<Unit> = act("POST", "/v1/incoming/$alarm/accept", why = "Aceptar esta alarma")

    /** It rings after all. */
    suspend fun unskip(alarm: String): Answer<Unit> = act("PUT", "/v1/incoming/$alarm/skip", buildJsonObject { put("date", JsonNull) }, why = "Volver a activar ese día")

    // --- Waking others ------------------------------------------------------------------------------------------------------

    suspend fun card(person: String): Answer<Card> = ask(Card.serializer(), "GET", "/v1/links/$person/card")

    /**
     * It is never kept to be sent later: with [Answer.Offline] say that it was not sent, or that it is not known if `maybeSent`, and offer
     * to send the same [Draft] again.
     */
    suspend fun send(draft: Draft): Answer<List<Created>> = inside {
        val body = buildJsonObject {
            put("kind", if (draft.date == null) "now" else "at")
            put("request_id", draft.requestId)
            putJsonArray("to") { draft.to.forEach { add(it) } }
            draft.text?.let { put("text", it) }
            if (draft.date != null) { put("date", draft.date); put("local_time", draft.time) }
            draft.weekdays?.let { days -> putJsonObject("repeat") { putJsonArray("weekdays") { days.forEach { add(it) } } } }
        }
        syncer.call(CreatedAlarms.serializer(), "POST", "/v1/alarms", body).map { created ->
            sent {
                for (alarm in created.results.mapNotNull { it.alarm }) {
                    syncer.keep(alarm)
                    syncer.remember(alarm.alarm, draft.text.takeIf { alarm.hasText })
                }
            }
            created.results
        }
    }

    /** `text` null keeps the one it has, and empty removes it. With `conflict`, [Answer.Refused.current] is how it is now. */
    suspend fun edit(alarm: Outgoing, date: String, time: String, text: String? = null, weekdays: Set<Int>? = null): Answer<Outgoing> = inside {
        val body = buildJsonObject {
            put("base_rev", alarm.rev)
            put("date", date)
            put("local_time", time)
            if (text != null) put("text", text.ifEmpty { null })
            weekdays?.let { days -> putJsonObject("repeat") { putJsonArray("weekdays") { days.sorted().forEach { add(it) } } } }
        }
        syncer.call(OutgoingAnswer.serializer(), "PATCH", "/v1/alarms/${alarm.alarm}", body).kept().also {
            if (it is Answer.Done && (text != null || !it.value.hasText)) sent { syncer.remember(alarm.alarm, text.takeIf { _ -> it.value.hasText }) }
        }
    }

    /** It is not cancelled until its state says so: it can still ring if the phone does not learn of it. */
    suspend fun cancel(alarm: String): Answer<Outgoing> = inside { syncer.call(OutgoingAnswer.serializer(), "DELETE", "/v1/alarms/$alarm").kept() }

    private fun Answer<OutgoingAnswer>.kept(): Answer<Outgoing> {
        if (this is Answer.Refused) current?.let { sent { syncer.keep(it) } }
        return map { it.alarm.also { alarm -> sent { syncer.keep(alarm) } } }
    }

    /** The server already did it: not being able to write it down here must not look as if it had not. */
    private fun sent(note: () -> Unit) {
        try { note() } catch (_: Exception) { }
    }

    suspend fun readNotice(notice: String): Answer<Unit> = act("DELETE", "/v1/notices/$notice")

    // --- Inside -----------------------------------------------------------------------------------------------------------------

    /** What fails here and not in the network is this disk, almost always for lack of space. It must not take down whatever is ringing. */
    private suspend fun <T> inside(block: suspend () -> Answer<T>): Answer<T> = withContext(io) {
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: KeyUnavailable) {
            Answer.Refused("key_unavailable")
        } catch (_: Exception) {
            Answer.Refused("no_space")
        } finally {
            refresh()
        }
    }

    /** `then`: it changes the state of the account, which has to be asked for. */
    private suspend fun <T> ask(type: KSerializer<T>, method: String, path: String, body: JsonObject? = null, why: String? = null, then: Boolean = false): Answer<T> = inside {
        // A restriction that still waits would undo later what is being allowed now.
        val waiting = if (then && remote.orders().isNotEmpty()) syncer.tell() else null
        if (waiting != null && waiting !is Answer.Done) return@inside waiting.map { error("unreachable") }
        syncer.call(type, method, path, body, why = why).also { if (then && it is Answer.Done) syncer.synchronize() }
    }

    private suspend fun act(method: String, path: String, body: JsonObject? = null, why: String? = null): Answer<Unit> =
        ask(Syncer.ANY, method, path, body, why, then = true).map { }

    /** The server knows whether it allows more than before: the finger is only asked for if it says so. */
    private suspend fun widening(method: String, path: String, body: JsonObject?, why: String): Answer<Unit> {
        val first = act(method, path, body)
        return if (first is Answer.Refused && first.code == "approval_required") act(method, path, body, why) else first
    }

    private fun Settings?.json() = this?.let { with(Syncer) { it.json() } } ?: JsonNull

    private fun currentState(): State {
        if (!vault.isOpen) return State(Stage.LOCKED)
        val secrets = vault.read()
        val stage = when {
            secrets.session != null -> Stage.OPEN
            secrets.unreadable -> Stage.UNREADABLE
            secrets.closedElsewhere -> Stage.CLOSED_ELSEWHERE
            else -> Stage.NONE
        }
        val snapshot = secrets.snapshot ?: return State(stage)
        val permissions = remote.permissions()
        val orders = remote.orders()
        val gone = orders.filter { it.type == Order.Type.BLOCK || it.type == Order.Type.UNLINK }.mapTo(HashSet()) { it.target }
        val names = snapshot.links.associate { it.person to it.name }
        return State(
            stage = stage,
            me = snapshot.me,
            ringsHere = snapshot.me.ringer == snapshot.me.device,
            friends = snapshot.links.filter { it.state == LinkState.ACTIVE && it.person !in gone }.map {
                // What this phone applies is the truth here, also before the server knows it.
                val permission = permissions[it.person]
                Friend(
                    it.person, it.name, it.since, it.theyAllow, permission?.let { here -> it.iAllow?.settings?.with(here.limits) }, permission?.expiresAt,
                    permission?.pausedUntil ?: 0, permission?.suspended ?: false,
                )
            }.sortedBy { it.name.lowercase() },
            linking = snapshot.links.filter { it.state != LinkState.ACTIVE && it.person !in gone },
            blocked = snapshot.blocked,
            invites = snapshot.invites,
            incoming = remote.rows().filter { it.alarm.reported && it.phase != Phase.CLOSED }.map { row ->
                val a = row.alarm
                IncomingAlarm(
                    a.id, a.sender, a.sender?.let(names::get), row.phase == Phase.PROPOSED, a.kind == Kind.NOW, a.at, a.repeat?.weekdays, a.repeat?.skip, secrets.texts[a.id],
                )
            }.sortedWith(compareBy({ !it.asks }, { it.at })),
            outgoing = snapshot.outgoing.map { it.copy(text = secrets.sent[it.alarm]?.text) }.sortedBy { it.at },
            notices = snapshot.notices,
            allPausedUntil = remote.allPausedUntil(),
            restrictionsWaiting = orders.isNotEmpty(),
            approvalsFrom = secrets.keyWorksFrom?.takeIf { it > syncer.now() },
            syncedAt = secrets.syncedAt,
        )
    }

    private companion object {
        const val MOST_WAIT = 60 * SECOND
        const val ALLOW = "Permitir que esta persona te despierte"
    }
}
