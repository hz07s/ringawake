package app.ringawake.sync

import app.ringawake.core.Alarm
import app.ringawake.core.Event
import app.ringawake.core.EventType
import app.ringawake.core.FOREVER
import app.ringawake.core.Kind
import app.ringawake.core.Limits
import app.ringawake.core.MINUTE
import app.ringawake.core.Order
import app.ringawake.core.Permission
import app.ringawake.core.Permissions
import app.ringawake.core.Phase
import app.ringawake.core.PutResult
import app.ringawake.core.Reason
import app.ringawake.core.Remote
import app.ringawake.core.RemoteAlarm
import app.ringawake.core.RemoteState
import app.ringawake.core.Repeat
import app.ringawake.core.SECOND
import app.ringawake.core.Wake
import java.io.IOException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** What only this phone knows. */
interface Here {
    fun zone(): String

    /** Something like "Redmi 12". */
    fun label(): String

    /** Whether it has everything it needs to ring. The reason is never told. */
    fun ready(): Boolean

    /** Where messages reach it. Null: they do not yet, and it depends on asking every few hours. */
    fun push(): Push?
}

/** To show a notification with the app closed. */
sealed interface News {
    /** What happened with an alarm that one set for somebody. */
    data class Status(val alarm: String, val to: String?, val name: String?, val state: AlarmState) : News

    /** A friend asks for an alarm: it has to be accepted or declined. */
    data class Proposal(val alarm: String, val name: String?) : News

    /** Somebody took the invitation: the number that they say has to be chosen. */
    data class Confirm(val person: String, val name: String) : News
    data class Warning(val notice: Notice, val name: String?) : News

    /** The account was closed from another place. The alarms of friends are no longer here. */
    data object SignedOut : News

    /** What was known of the account here is gone. The alarms of friends too. */
    data object AccountUnreadable : News
}

/**
 * Speaks with the server for this phone. The reference is `tools/src/phone.ts`. It never decides whether something rings: that is
 * [Remote], with what is on disk.
 *
 * Every call blocks for as long as the disk does: use it from a thread for input and output.
 */
internal class Syncer(
    private val remote: Remote,
    private val vault: Vault,
    private val api: Api,
    private val approver: Approver,
    private val here: Here,
    private val clock: () -> Long,
    /** How long an alarm may be in doubt (D60). Google gives a message some 10 seconds in all. */
    private val doubtMs: Long = DOUBT_MS,
    /** To measure: how long the answer took, and whether it came. */
    private val doubted: (ms: Long, known: Boolean) -> Unit = { _, _ -> },
    private val news: (News) -> Unit = {},
    /** Whether the server answered the last request. */
    private val reached: (Boolean) -> Unit = {},
) {
    private val turn = Mutex()
    private val uploading = Mutex()

    @Volatile private var offset = 0L

    /** The time of the server, as well as it is known. */
    fun now() = clock() + offset

    // --- One request ---------------------------------------------------------------------------------

    /** `why`: what the person reads when the finger or the PIN is asked for. Null: it is not asked for. */
    suspend fun <T> call(type: KSerializer<T>, method: String, path: String, body: JsonObject? = null, search: String = "", why: String? = null): Answer<T> {
        val session = vault.read().session ?: return Answer.SignedOut
        val bytes = Api.bytes(body)
        val approval = if (why == null) null else when (val signed = approve(session, method, path, bytes, why)) {
            is Answer.Done -> signed.value
            else -> return signed.map { error("unreachable") }
        }
        return send(type, method, path, search, bytes, session.token, approval)
    }

    /** Without an account: to create one or to open it. */
    suspend fun <T> open(type: KSerializer<T>, path: String, body: JsonObject): Answer<T> = send(type, "POST", path, "", Api.bytes(body), null, null)

    private suspend fun <T> send(type: KSerializer<T>, method: String, path: String, search: String, body: ByteArray, token: String?, approval: String?): Answer<T> {
        try {
            val reply = api.send(method, path, search, body, token, approval)
            reached(true)
            if (reply.status in 200..299) return Answer.Done(Api.read(type, reply.body))
            if (reply.status == 401 && token != null) {
                signedOut(token)
                return Answer.SignedOut
            }
            val failure = runCatching { JSON.decodeFromString(Failure.serializer(), reply.body) }.getOrDefault(Failure())
            if (failure.error == "approval_invalid") vault.read().keyWorksFrom?.let { if (it > now()) return Answer.KeyNotReady(it) }
            return Answer.Refused(failure.error, reply.retryAfter, failure.alarm)
        } catch (error: IOException) {
            reached(false)
            return Answer.Offline(maybeSent = !Api.neverLeft(error))
        }
    }

    private suspend fun approve(session: Session, method: String, path: String, body: ByteArray, why: String): Answer<String> {
        // Twice at most: the first time the key may turn out to be lost.
        repeat(2) {
            val key = approver.publicKey() ?: return Answer.NeedsScreenLock
            if (key != vault.read().key) when (val replaced = replaceKey(session, key)) {
                is Answer.Done -> if (replaced.value > now()) return Answer.KeyNotReady(replaced.value)
                else -> return replaced.map { "" }
            }
            vault.read().keyWorksFrom?.let { if (it > now()) return Answer.KeyNotReady(it) }
            val challenge = when (val asked = send(Challenge.serializer(), "POST", "/v1/approvals", "", ByteArray(0), session.token, null)) {
                is Answer.Done -> asked.value
                else -> return asked.map { "" }
            }
            val message = Approval.message(method, path, session.person, session.device, challenge.nonce, body)
            when (val signed = approver.sign(message.toByteArray(), why)) {
                is Signature.Done -> return Answer.Done(Approval.header(challenge.nonce, signed.der))
                Signature.Cancelled -> return Answer.NotApproved
                Signature.NoLock -> return Answer.NeedsScreenLock
                Signature.KeyLost -> Unit
                Signature.Unavailable -> throw KeyUnavailable()
            }
        }
        return Answer.KeyNotReady(null)
    }

    private suspend fun replaceKey(session: Session, key: String): Answer<Long> {
        val body = Api.bytes(buildJsonObject { put("approval_key", key) })
        return send(KeyReplaced.serializer(), "PUT", "/v1/devices/me/approval-key", "", body, session.token, null).map { (from) ->
            vault.change { it.copy(key = key, keyWorksFrom = from) }
            from
        }
    }

    // --- The session ---------------------------------------------------------------------------------

    fun signIn(session: Session, key: String?, told: Told) {
        // Of whoever was here before nothing may remain.
        remote.signedOut()
        vault.change { Secrets(session = session, key = key, told = told) }
    }

    /** `401`. Unless it is the answer to a session that is no longer this one. */
    private fun signedOut(token: String) {
        if (vault.read().session?.token != token) return
        leave(closedElsewhere = true)
        news(News.SignedOut)
    }

    /** What rings of others goes quiet; one's own alarms stay. */
    fun leave(closedElsewhere: Boolean = false) {
        remote.signedOut()
        vault.change { Secrets(closedElsewhere = closedElsewhere) }
        approver.forget()
    }

    /**
     * Without an account that can be read, nobody could see nor remove what friends have here: it goes too. What was set by oneself
     * stays. When it is closed from here or by the server there is nothing left, so this finds nothing to do.
     */
    fun check() {
        if (!vault.isOpen || vault.read().session != null) return
        if (remote.seq() == 0L && remote.permissions().isEmpty() && remote.rows().none { it.alarm.sender != null }) return
        remote.signedOut()
        news(News.AccountUnreadable)
        try {
            vault.change { it.copy(unreadable = true) }
        } catch (_: IOException) {
            // Without space the app will not say it later, but the notification already did.
        }
    }

    // --- Arrives ---------------------------------------------------------------------------------------

    /**
     * A message of FCM. Call it inside the message: its high priority allows starting to ring. It ends when everything has been
     * decided and, if there is a network, told.
     */
    suspend fun receive(data: Map<String, String>) {
        check()
        val type = data["type"]
        val seq = data["seq"]?.toLongOrNull() ?: 0
        // Before anything is saved: with one that is lost in between, asking brings it.
        var ask = seq > remote.seq() + 1
        when (type) {
            "alarm" -> {
                val alarm = alarmOf(data)
                if (alarm == null) ask = true else {
                    val time = data["server_time"]?.toLongOrNull() ?: 0
                    when (remote.put(alarm, Wake.MESSAGE, sure = false, serverTime = time)) {
                        PutResult.DOUBTFUL -> resolve(alarm, time)
                        PutResult.STORED, PutResult.NOT_SCHEDULED -> if (data["has_text"] != "1") forgetText(alarm.id)
                        PutResult.DUPLICATE, PutResult.EXPIRED, PutResult.REFUSED -> Unit
                    }
                }
                if (data["has_text"] == "1") ask = true
            }
            "remove" -> {
                val id = data["alarm"]
                if (id != null) remote.cancel(id, data["rev"]?.toIntOrNull() ?: 1)
            }
            else -> ask = true
        }
        // What happens to the alarms of others does not have a number of its own: with the last one already here there may be news.
        val done = if (ask) synchronize(if (type == "status") 0 else seq) else upload()
        if (type == "status") sayStatus(data, done)
    }

    /**
     * This copy of the permissions would refuse it, but it may be old: the server is asked once (D60). Meanwhile the alarm is not
     * saved, does not ring and nothing is told. If it cannot be known, it does not ring.
     */
    private suspend fun resolve(alarm: Alarm, time: Long) {
        val from = System.nanoTime()
        val known = withTimeoutOrNull(doubtMs) {
            repeat(3) {
                // With an answer from after the message, `apply` has already decided about every alarm that still exists.
                val answer = synchronize(alarm.seq)
                if (answer !is Answer.Done) return@withTimeoutOrNull answer == Answer.SignedOut && vault.isOpen
                if (answer.value >= alarm.seq) return@withTimeoutOrNull true
            }
            false
        }
        doubted((System.nanoTime() - from) / 1_000_000, known == true)
        if (known != true) remote.put(alarm, Wake.MESSAGE, sure = true, serverTime = time)
    }

    /** The new version comes without one. */
    private fun forgetText(alarm: String) {
        if (alarm in vault.read().texts) vault.change { it.copy(texts = it.texts - alarm) }
    }

    private fun sayStatus(data: Map<String, String>, synced: Answer<Long>) {
        val id = data["alarm"] ?: return
        val outgoing = vault.read().snapshot?.outgoing?.firstOrNull { it.alarm == id }
        // The answer is newer than the message.
        val state = outgoing?.state.takeIf { synced is Answer.Done } ?: runCatching { JSON.decodeFromString(AlarmState.serializer(), "\"${data["state"]}\"") }.getOrNull() ?: return
        news(News.Status(id, outgoing?.to, outgoing?.to?.let(::nameOf), state))
    }

    private fun alarmOf(data: Map<String, String>): Alarm? = runCatching {
        fun number(key: String) = data.getValue(key).toLong()
        alarm(
            data.getValue("alarm"), data.getValue("sender"), data.getValue("rev").toInt(), data.getValue("kind"), number("at"), number("expires_at"),
            data["date"], data["local_time"], data["weekdays"]?.split(",")?.map(String::toInt), data["skip"], data["accepted"] == "1", number("seq"),
        )
    }.getOrNull()

    private fun alarm(
        id: String, from: String, rev: Int, kind: String, at: Long, expiresAt: Long, date: String?, time: String?, weekdays: List<Int>?, skip: String?,
        accepted: Boolean, seq: Long,
    ): Alarm = Alarm(
        id, at, rev, if (kind == "now") Kind.NOW else Kind.SCHEDULED,
        // Of one that repeats, that is the end of all of it, and each time has its own ten minutes.
        expiresAt = if (weekdays == null) expiresAt else at + START_WINDOW,
        local = if (date != null && time != null) "${date}T$time" else null,
        sender = from, reported = true, accepted = accepted, seq = seq,
        repeat = weekdays?.let { Repeat(it.toSet(), date!!, expiresAt, skip) },
    ).also { require(kind == "now" || kind == "at") }

    // --- Synchronizes ------------------------------------------------------------------------------------

    /**
     * First what already happened, then the restrictions made here, and at the end the complete state. It gives the number of the
     * last state applied. `atLeast`: if another one already brought that much, it does not ask again.
     */
    suspend fun synchronize(atLeast: Long = 0): Answer<Long> = turn.withLock { askForAll(atLeast) }

    private suspend fun askForAll(atLeast: Long): Answer<Long> {
        if (vault.read().session == null) return Answer.SignedOut
        if (atLeast > 0 && remote.seq() >= atLeast && remote.orders().isEmpty()) return finish(upload())
        for (step in listOf(::upload, ::sendOrders, ::tellAboutHere)) step().let { if (it !is Answer.Done) return it }
        val snapshot = when (val answer = call(Snapshot.serializer(), "GET", "/v1/sync", search = "?applied=${remote.seq()}")) {
            is Answer.Done -> answer.value
            else -> return answer.map { 0L }
        }
        take(snapshot)
        return finish(upload())
    }

    /** What was applied counts, even if the confirmation could not be sent: it is sent the next time. */
    private fun finish(sent: Answer<Long>) = if (sent == Answer.SignedOut) sent else Answer.Done(remote.seq())

    /** Only what is waiting. */
    suspend fun tell(): Answer<Long> = if (remote.orders().isNotEmpty()) synchronize() else upload()

    private fun take(new: Snapshot) {
        offset = new.serverTime - clock()
        val before = vault.read()
        // Overtaken by a newer one.
        if (new.seq < remote.seq()) return
        val open = remote.rows().filter { it.phase != Phase.CLOSED }.mapTo(HashSet()) { it.alarm.id }
        // The text goes to disk first: once the state is confirmed the server forgets it. "It has one" without saying which is the one from here (D56).
        val listed = new.incoming.associateBy { it.alarm }
        val given = new.incoming.filter { it.hasText && it.action != "remove" }.mapNotNull { a -> (a.text ?: before.texts[a.alarm])?.let { a.alarm to it } }
        vault.change {
            it.copy(
                snapshot = new.copy(incoming = new.incoming.map { a -> a.copy(text = null) }), syncedAt = new.serverTime,
                texts = before.texts.filterKeys { id -> id !in listed && id in open } + given,
                // One just made may be missing from an answer that was already on its way.
                sent = it.sent.filter { (id, sent) -> sent.at > new.serverTime - 10 * MINUTE || new.outgoing.any { o -> o.alarm == id } },
            )
        }
        remote.apply(
            RemoteState(
                new.seq, new.serverTime, new.links.filter { it.state == LinkState.ACTIVE && it.iAllow != null }.associate { it.person to permission(it.iAllow!!) },
                new.me.paused.end(), new.incoming.mapNotNull { remoteAlarm(it, new.seq) }, new.me.person,
            ),
        )
        if (before.snapshot != null) sayNew(before.snapshot, new)
    }

    private fun remoteAlarm(a: Incoming, seq: Long): RemoteAlarm? {
        val action = when (a.action) {
            "ring" -> RemoteAlarm.Action.RING
            "ask" -> RemoteAlarm.Action.ASK
            "remove" -> RemoteAlarm.Action.REMOVE
            else -> return null
        }
        return runCatching {
            RemoteAlarm(action, alarm(a.alarm, a.from, a.rev, a.kind, a.at, a.expiresAt, a.date, a.localTime, a.repeat?.weekdays, a.repeat?.skip, a.accepted, seq))
        }.getOrNull()
    }

    private fun permission(grant: Grant) = Permission(
        ask = grant.settings.mode == Mode.ASK, wakeNow = grant.settings.wakeNow, startMin = grant.settings.startMin, endMin = grant.settings.endMin,
        expiresAt = grant.expiresAt, pausedUntil = grant.paused.end(), suspended = grant.suspended, idle = grant.settings.lasts == Lasts.UNTIL_UNUSED_90_DAYS,
    )

    private fun Pause?.end() = if (this == null) 0 else until ?: FOREVER

    private fun sayNew(old: Snapshot, new: Snapshot) {
        fun name(person: String) = new.links.firstOrNull { it.person == person }?.name
        val asked = old.incoming.filter { it.action == "ask" }.mapTo(HashSet()) { it.alarm to it.rev }
        for (a in new.incoming) if (a.action == "ask" && a.from != new.me.person && a.alarm to a.rev !in asked) news(News.Proposal(a.alarm, name(a.from)))
        val confirming = old.links.filter { it.state == LinkState.CONFIRM_HERE }.mapTo(HashSet()) { it.person }
        for (link in new.links) if (link.state == LinkState.CONFIRM_HERE && link.person !in confirming) news(News.Confirm(link.person, link.name))
        val seen = old.notices.mapTo(HashSet()) { it.notice }
        for (notice in new.notices) if (notice.notice !in seen) news(News.Warning(notice, name(notice.person)))
    }

    private fun nameOf(person: String): String? = vault.read().snapshot?.links?.firstOrNull { it.person == person }?.name

    /** Also without events: the server keeps telling this phone about a change until it knows that it is on disk. */
    private suspend fun upload(): Answer<Long> = uploading.withLock { uploadAll() }

    private suspend fun uploadAll(): Answer<Long> {
        var size = PER_REQUEST
        while (true) {
            val session = vault.read().session ?: return Answer.SignedOut
            val applied = remote.seq()
            val events = remote.events().take(size)
            if (events.isEmpty() && applied <= vault.read().confirmed) return Answer.Done(applied)
            val body = buildJsonObject {
                putJsonArray("events") { for (event in events) addJsonObject { for ((key, value) in describe(event, session.device)) put(key, value) } }
                put("applied", applied)
            }
            when (val answer = call(EventsTaken.serializer(), "POST", "/v1/events", body)) {
                is Answer.Done -> {
                    val taken = answer.value.taken.toHashSet()
                    remote.removeEvents(events.filter { idOf(it, session.device) in taken }.map { it.seq })
                    offset = answer.value.serverTime - clock()
                    remote.serverTime(answer.value.serverTime)
                    vault.change { if (applied > it.confirmed) it.copy(confirmed = applied) else it }
                    // Nothing was taken: asking again now would give the same.
                    if (events.isNotEmpty() && taken.isEmpty()) return Answer.Refused("internal")
                }
                is Answer.Refused -> when {
                    answer.code != "bad_request" || events.isEmpty() -> return answer
                    // One that the server does not understand must not hold the others for ever.
                    events.size > 1 -> size = 1
                    else -> {
                        remote.removeEvents(listOf(events.single().seq))
                        size = PER_REQUEST
                    }
                }
                else -> return answer.map { 0L }
            }
        }
    }

    private fun idOf(event: Event, device: String) = "$device-${event.seq}"

    private fun describe(event: Event, device: String): Map<String, JsonElement> = buildJsonObject {
        put("event_id", idOf(event, device))
        put("alarm", event.alarmId)
        put("rev", event.rev)
        put("n", event.n)
        put("at", maxOf(0, event.at))
        put("type", event.type.wire)
        when (event.type) {
            EventType.STORED -> put("scheduled_for", event.until!!)
            EventType.RINGING, EventType.PAUSED -> put("until", event.until!!)
            EventType.NOT_RUNG -> put("reason", notRung(event.reason))
            EventType.REFUSED -> put("reason", refused(event.reason))
            else -> Unit
        }
    }

    private suspend fun sendOrders(): Answer<Long> {
        for (order in remote.orders()) {
            val target = order.target
            val until = buildJsonObject { put("until", order.until) }
            val answer = when (order.type) {
                Order.Type.PAUSE -> call(ANY, "POST", "/v1/links/$target/pause", until)
                Order.Type.PAUSE_ALL -> call(ANY, "POST", "/v1/pause", until)
                Order.Type.CUT_ALL -> call(ANY, "POST", "/v1/cut-all")
                Order.Type.REVOKE -> call(ANY, "DELETE", "/v1/links/$target/grant")
                Order.Type.BLOCK -> call(ANY, "POST", "/v1/links/$target/block")
                Order.Type.UNLINK -> call(ANY, "DELETE", "/v1/links/$target")
                Order.Type.DECLINE -> call(ANY, "POST", "/v1/incoming/$target/decline")
                Order.Type.LIMIT -> limit(target!!, order.limits!!)
                Order.Type.SKIP -> call(ANY, "PUT", "/v1/incoming/$target/skip", buildJsonObject { put("date", order.date) })
            }
            when {
                answer is Answer.Done -> Unit
                // There is nothing left to restrict. If the server is the one that cannot, it stays.
                answer is Answer.Refused && answer.code !in LATER -> Unit
                else -> return answer.map { 0L }
            }
            remote.removeOrder(order.seq)
        }
        return Answer.Done(0L)
    }

    /** The server wants the whole permission, and part of it may have changed in another place: that is never undone. */
    private suspend fun limit(person: String, limits: Limits): Answer<JsonElement> {
        val now = when (val answer = call(Snapshot.serializer(), "GET", "/v1/sync")) {
            is Answer.Done -> answer.value.links.firstOrNull { it.person == person }?.iAllow?.settings
            else -> return answer.map { JsonNull }
        }
        val next = now?.run { with(Permissions.narrow(limits(), limits)) }
        if (next == null || next == now) return Answer.Done(JsonNull)
        return call(ANY, "PUT", "/v1/links/$person/grant", next.json())
    }

    /** What changed of this phone since the last time. */
    private suspend fun tellAboutHere(): Answer<Long> {
        val told = vault.read().told
        val now = Told(here.push(), here.ready(), here.zone())
        if (told == now) return Answer.Done(0L)
        val body = buildJsonObject {
            if (told?.push != now.push) put("push", now.push?.json() ?: JsonNull)
            if (told?.ready != now.ready) put("ready", now.ready)
            if (told?.zone != now.zone) put("zone", now.zone)
        }
        return when (val answer = call(ANY, "PUT", "/v1/devices/me", body)) {
            is Answer.Done -> {
                vault.change { it.copy(told = now) }
                Answer.Done(0L)
            }
            // For example, a zone that the server does not know. The rest has to go on.
            is Answer.Refused -> if (answer.code in LATER) answer else Answer.Done(0L)
            else -> answer.map { 0L }
        }
    }

    // --- What others read ------------------------------------------------------------------------------------

    /** What was written stays only here. */
    fun remember(alarm: String, text: String?) {
        vault.change { it.copy(sent = if (text.isNullOrBlank()) it.sent - alarm else it.sent + (alarm to Sent(text, now()))) }
    }

    /** The answer to an action already says how an alarm is: there is no need to ask for everything. */
    fun keep(outgoing: Outgoing) {
        vault.change { all ->
            val snapshot = all.snapshot ?: return@change all
            val rest = snapshot.outgoing.filter { it.alarm != outgoing.alarm }
            // Versions only go up: one that was delayed does not undo a newer one.
            val known = snapshot.outgoing.firstOrNull { it.alarm == outgoing.alarm }
            if (known != null && known.rev > outgoing.rev) all else all.copy(snapshot = snapshot.copy(outgoing = rest + outgoing))
        }
    }

    companion object {
        const val DOUBT_MS = 8 * SECOND
        private const val PER_REQUEST = 100
        private const val START_WINDOW = 10 * MINUTE
        val ANY: KSerializer<JsonElement> = JsonElement.serializer()

        /** It is not a "no": the server cannot now. */
        private val LATER = setOf("rate_limited", "too_many_attempts", "internal", "try_again")

        /** Requests carry every value, also those that are the usual ones. */
        private val WHOLE = Json { encodeDefaults = true }
        fun Settings.json(): JsonObject = WHOLE.encodeToJsonElement(Settings.serializer(), this).jsonObject

        fun Push.json() = buildJsonObject {
            put("kind", kind)
            put("id", id)
        }

        fun notRung(reason: Reason?) = when (reason) {
            Reason.DEVICE_OFF -> "powered_off"
            Reason.TOTAL_SILENCE, Reason.ALARMS_SILENCED -> "total_silence"
            Reason.IN_CALL -> "in_call"
            Reason.NOT_SCHEDULED, Reason.SERVICE_BLOCKED, Reason.AUDIO_BLOCKED -> "missing_permission"
            else -> "other"
        }

        fun refused(reason: Reason?) = when (reason) {
            Reason.MUTED -> "paused"
            Reason.OUTSIDE_SCHEDULE -> "outside_schedule"
            Reason.EXPIRED, Reason.PERMISSION_ENDED -> "expired"
            else -> "no_permission"
        }
    }
}
