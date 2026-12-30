package app.ringawake.sync

import app.ringawake.core.Limits
import app.ringawake.core.Permissions
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonTransformingSerializer
import kotlinx.serialization.json.contentOrNull

// What the server answers (contract/src/schemas.ts). Times in milliseconds UTC, with the clock of the server.

/** Fields that are not known are ignored, and a value that is not known becomes the default one. */
internal val JSON = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
}

/** What whoever set an alarm can see. Only the server computes it. */
@Serializable
enum class AlarmState(val finished: Boolean, val mayRingAgain: Boolean = false) {
    @SerialName("sent") SENT(false),
    @SerialName("awaiting_approval") AWAITING_APPROVAL(false),
    @SerialName("stored") STORED(false),
    @SerialName("ringing") RINGING(false),
    @SerialName("paused_between_rounds") PAUSED_BETWEEN_ROUNDS(false),
    @SerialName("stopped") STOPPED(true, mayRingAgain = true),
    @SerialName("awake") AWAKE(true),
    @SerialName("no_answer") NO_ANSWER(true),
    @SerialName("late") LATE(false),
    @SerialName("not_delivered") NOT_DELIVERED(true),
    @SerialName("unconfirmed") UNCONFIRMED(true, mayRingAgain = true),
    @SerialName("not_rung") NOT_RUNG(true),
    @SerialName("cancel_pending") CANCEL_PENDING(false),
    @SerialName("cancelled") CANCELLED(true),
    @SerialName("unavailable") UNAVAILABLE(true),

    /** From a newer server. It says nothing: do not show it as if it had gone well. */
    UNKNOWN(false),
    ;

    /** Whether "Cancel" has to be shown (D46). */
    val cancellable get() = this != CANCEL_PENDING && (!finished || mayRingAgain)
}

@Serializable
enum class Mode {
    @SerialName("allow") ALLOW,
    @SerialName("ask") ASK,
}

@Serializable
enum class Lasts {
    @SerialName("idle_90d") UNTIL_UNUSED_90_DAYS,
    @SerialName("24h") ONE_DAY,
    @SerialName("7d") SEVEN_DAYS,
}

/** What one allows a friend to do on this phone. The defaults are those of the decisions (D9, D24). */
@Serializable
data class Settings(
    /** [Mode.ASK]: each alarm waits until it is accepted, and there is no "wake now". */
    val mode: Mode = Mode.ALLOW,
    @SerialName("wake_now") val wakeNow: Boolean = true,
    /** Minutes of the local day. If the start is later than the end, it crosses midnight. They cannot be equal. */
    @SerialName("start_min") val startMin: Int = 5 * 60,
    @SerialName("end_min") val endMin: Int = 22 * 60,
    @SerialName("now_per_day") val nowPerDay: Int = 3,
    @SerialName("alarms_per_day") val alarmsPerDay: Int = 3,
    @SerialName("allow_text") val allowText: Boolean = true,
    @SerialName("speak_text") val speakText: Boolean = false,
    val lasts: Lasts = Lasts.UNTIL_UNUSED_90_DAYS,
) {
    /**
     * What to give to `RingController.limit` if going from `old` to this one only cuts down what this phone can apply by itself: the
     * schedule, "wake now" and asking for each one. Null: it is for [Account.allow].
     */
    fun limitsFrom(old: Settings): Limits? {
        val limits = limits()
        return limits.takeIf { old.with(it) == this && Permissions.narrow(old.limits(), it) == it }
    }

    internal fun limits() = Limits(mode == Mode.ASK, wakeNow, startMin, endMin)
    internal fun with(limits: Limits) = copy(mode = if (limits.ask) Mode.ASK else Mode.ALLOW, wakeNow = limits.wakeNow, startMin = limits.startMin, endMin = limits.endMin)
}

/** `until` null: until it is removed. */
@Serializable
data class Pause(val until: Long? = null)

/** D71: what this version does not know is read as what allows the least. A value that is missing is the usual one: that is how it is saved here. */
private open class Careful<T : Any>(type: KSerializer<T>) : JsonTransformingSerializer<T>(type) {
    override fun transformDeserialize(element: JsonElement): JsonElement = if (element !is JsonObject) element else JsonObject(
        element.mapValues { (key, value) ->
            val (known, least) = LEAST[key] ?: return@mapValues value
            if ((value as? JsonPrimitive)?.contentOrNull in known) value else JsonPrimitive(least)
        },
    )

    private companion object {
        val LEAST = mapOf("mode" to (setOf("allow", "ask") to "ask"), "lasts" to (setOf("idle_90d", "24h", "7d") to "24h"))
    }
}

private object CarefulSettings : Careful<Settings>(Settings.serializer())
private object CarefulTerms : Careful<Terms>(Terms.serializer())

@Serializable
data class Grant(
    @Serializable(CarefulSettings::class) val settings: Settings,
    @SerialName("granted_at") val grantedAt: Long,
    @SerialName("expires_at") val expiresAt: Long,
    val paused: Pause? = null,
    /** That person signed in on another phone: nothing of theirs rings until one says "yes, it is them". */
    val suspended: Boolean = false,
    @SerialName("on_phone") val onPhone: Boolean = true,
)

/** What a friend allows me. It does not change when they pause, revoke or block: never say that it did. */
@Serializable
data class Terms(
    val mode: Mode,
    @SerialName("wake_now") val wakeNow: Boolean,
    @SerialName("start_min") val startMin: Int,
    @SerialName("end_min") val endMin: Int,
    @SerialName("now_per_day") val nowPerDay: Int,
    @SerialName("alarms_per_day") val alarmsPerDay: Int,
    @SerialName("allow_text") val allowText: Boolean,
)

@Serializable
enum class LinkState {
    /** One has to choose the number that the other person says. */
    @SerialName("confirm_here") CONFIRM_HERE,

    /** The other person has to choose it: tell them [Link.match]. */
    @SerialName("waiting_other") WAITING_OTHER,
    @SerialName("active") ACTIVE,

    /** From a newer server. It allows nothing. */
    UNKNOWN,
}

@Serializable
data class Link(
    val person: String,
    val name: String,
    val state: LinkState = LinkState.UNKNOWN,
    val since: Long,
    val match: Int? = null,
    @SerialName("match_options") val matchOptions: List<Int>? = null,
    @Serializable(CarefulTerms::class) @SerialName("they_allow") val theyAllow: Terms? = null,
    @SerialName("i_allow") val iAllow: Grant? = null,
)

@Serializable
enum class RepeatChanges {
    @SerialName("later") LATER,
    @SerialName("at_once") AT_ONCE,
}

@Serializable
data class Me(
    val person: String,
    val name: String,
    val zone: String,
    val device: String,
    /** The phone that rings. If it is not [device], this one does not ring for friends. */
    val ringer: String? = null,
    val paused: Pause? = null,
    @SerialName("now_total_per_day") val nowTotalPerDay: Int,
    @SerialName("repeat_changes") val repeatChanges: RepeatChanges = RepeatChanges.LATER,
)

@Serializable
data class OutgoingRepeat(val weekdays: List<Int>, val until: Long)

/** An alarm that one set for somebody. */
@Serializable
data class Outgoing(
    val alarm: String,
    val group: String? = null,
    val to: String,
    /** `now` or `at`. */
    val kind: String,
    val rev: Int,
    /** Day and hour of whoever receives it. */
    val date: String? = null,
    @SerialName("local_time") val localTime: String? = null,
    val at: Long,
    @SerialName("has_text") val hasText: Boolean = false,
    val state: AlarmState = AlarmState.UNKNOWN,
    /** With it, [state] speaks of the whole repetition and never of a day (D50). */
    val repeat: OutgoingRepeat? = null,
    /** What was written, if it was sent from this phone: the server never gives it back. With [hasText] and null, it was from another place. */
    @Transient val text: String? = null,
)

@Serializable
internal data class IncomingRepeat(val weekdays: List<Int>, val skip: String? = null)

@Serializable
internal data class Incoming(
    val alarm: String,
    val from: String,
    val rev: Int,
    val action: String,
    val kind: String,
    val date: String? = null,
    @SerialName("local_time") val localTime: String? = null,
    val at: Long,
    @SerialName("expires_at") val expiresAt: Long,
    val repeat: IncomingRepeat? = null,
    val accepted: Boolean = false,
    @SerialName("has_text") val hasText: Boolean = false,
    val text: String? = null,
)

@Serializable
enum class NoticeKind {
    @SerialName("will_not_ring") WILL_NOT_RING,
    @SerialName("not_stored_yet") NOT_STORED_YET,
    @SerialName("still_waiting") STILL_WAITING,
    @SerialName("repeat_ending") REPEAT_ENDING,
    @SerialName("grant_expiring") GRANT_EXPIRING,
    @SerialName("person_changed_phone") PERSON_CHANGED_PHONE,

    /** From a newer server. */
    UNKNOWN,
}

@Serializable
data class Notice(
    val notice: String,
    val kind: NoticeKind = NoticeKind.UNKNOWN,
    val person: String,
    val alarm: String? = null,
    @SerialName("created_at") val createdAt: Long,
)

@Serializable
data class PendingInvite(val invite: String, @SerialName("expires_at") val expiresAt: Long)

@Serializable
data class Blocked(val person: String, val name: String, val since: Long)

@Serializable
internal data class Snapshot(
    @SerialName("server_time") val serverTime: Long,
    val seq: Long,
    val me: Me,
    val links: List<Link> = emptyList(),
    val blocked: List<Blocked> = emptyList(),
    val invites: List<PendingInvite> = emptyList(),
    val incoming: List<Incoming> = emptyList(),
    val outgoing: List<Outgoing> = emptyList(),
    val notices: List<Notice> = emptyList(),
)

@Serializable
internal data class Session(val person: String, val device: String, val token: String, @SerialName("server_time") val serverTime: Long = 0)

/** `kind`: `fid` (installation of Firebase) or `token`. */
@Serializable
data class Push(val kind: String, val id: String)

@Serializable
data class Device(
    val device: String,
    /** `android` or `web`. */
    val kind: String,
    val label: String,
    @SerialName("created_at") val createdAt: Long,
    @SerialName("this_one") val thisOne: Boolean,
    val rings: Boolean,
)

@Serializable
data class Timed(val secret: String, @SerialName("expires_at") val expiresAt: Long)

/** Three secrets of a single invitation. How each one is shown: [Links]. */
@Serializable
data class Invite(val invite: String, @SerialName("expires_at") val expiresAt: Long, val qr: Timed, val code: Timed, val link: Timed)

@Serializable
data class InviteSeen(val name: String, @SerialName("expires_at") val expiresAt: Long)

/** `code` is shown as a QR to the phone that already has the account; `claim` never leaves this one. */
@Serializable
data class LoginStarted(val code: String, internal val claim: String, @SerialName("expires_at") val expiresAt: Long)

/** Who asks to open the account. */
@Serializable
data class LoginSeen(val kind: String, val label: String, @SerialName("expires_at") val expiresAt: Long)

@Serializable
data class Card(val ready: Boolean, @SerialName("now_left") val nowLeft: Int)

/** One for each person. `reason` null with [AlarmState.UNAVAILABLE]: "No disponible ahora", without more. */
@Serializable
data class Created(val to: String, val alarm: Outgoing? = null, val state: AlarmState = AlarmState.UNKNOWN, val reason: String? = null)

@Serializable
internal data class CreatedAlarms(val group: String? = null, val results: List<Created>, @SerialName("server_time") val serverTime: Long)

@Serializable
internal data class LoginResult(val status: String, val session: Session? = null)

@Serializable
internal data class EventsTaken(val taken: List<String>, @SerialName("server_time") val serverTime: Long)

@Serializable
internal data class Challenge(val nonce: String, @SerialName("expires_at") val expiresAt: Long)

@Serializable
internal data class KeyReplaced(@SerialName("works_from") val worksFrom: Long)

@Serializable
internal data class DeviceList(val devices: List<Device>)

@Serializable
internal data class RenewedQr(val qr: Timed)

@Serializable
internal data class LinkAnswer(val link: Link)

@Serializable
internal data class OutgoingAnswer(val alarm: Outgoing)

@Serializable
internal data class LiveMessage(val type: String, val alarm: Outgoing? = null)

@Serializable
internal data class Failure(val error: String = "internal", val alarm: Outgoing? = null)
