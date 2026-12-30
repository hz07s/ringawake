package app.ringawake.logic

import app.ringawake.core.Insistence
import app.ringawake.core.OwnAlarm
import app.ringawake.core.Row
import app.ringawake.core.Scene
import app.ringawake.core.Style
import app.ringawake.ring.Check
import app.ringawake.ring.Guide
import app.ringawake.sync.Card
import app.ringawake.sync.Device
import app.ringawake.sync.Friend
import app.ringawake.sync.Invite
import app.ringawake.sync.LoginSeen
import app.ringawake.sync.LoginStarted
import app.ringawake.sync.Outgoing
import app.ringawake.sync.Stage
import app.ringawake.sync.State
import app.ringawake.sync.Terms
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

enum class Theme { SYSTEM, LIGHT, DARK }
enum class Accent { TEAL, BLUE, CORAL, NEUTRAL }

/** Taste, readable before the first unlock because the alarm screen needs it. Nothing private. */
data class Taste(
    val theme: Theme = Theme.SYSTEM,
    val accent: Accent = Accent.TEAL,
    val hours24: Boolean = true,
    /** Offered to each new friend. */
    val startMin: Int = 5 * 60,
    val endMin: Int = 22 * 60,
    /** For new alarms of one's own. */
    val style: Style = Style(),
    val insistence: Insistence = Insistence.OWN,
    val welcomed: Boolean = false,
)

/** An alarm being made or changed. It outlives the screen, and also the process. */
@Serializable
data class Form(
    /** Null: a new one. */
    val own: String? = null,
    val outgoing: Outgoing? = null,
    val time: String,
    val weekdays: Set<Int> = emptySet(),
    /** Null: the next time that the clock shows that hour. */
    val date: String? = null,
    val me: Boolean = true,
    val friends: List<String> = emptyList(),
    val name: String = "",
    val text: String = "",
    /** The one that it has cannot be read here: it is kept unless another one is written or it is removed. */
    val keepsText: Boolean = false,
    @Serializable(StyleText::class) val style: Style = Style(),
    @Serializable(InsistenceText::class) val insistence: Insistence = Insistence.OWN,
    /** Why it could not be created, for each person. */
    val refused: Map<String, String> = emptyMap(),
) {
    val editing get() = own != null || outgoing != null
}

// `core` writes them in its own way, and knows nothing of serializers.
private object StyleText : Written<Style>("Style", Style::encode, Style::decode)
private object InsistenceText : Written<Insistence>("Insistence", Insistence::encode, Insistence::decode)

private abstract class Written<T>(name: String, private val write: (T) -> String, private val read: (String) -> T) : KSerializer<T> {
    override val descriptor = PrimitiveSerialDescriptor(name, PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: T) = encoder.encodeString(write(value))
    override fun deserialize(decoder: Decoder): T = read(decoder.decodeString())
}

/** Something that is asked to the server and shown when it comes. */
data class Remote<out T>(val value: T? = null, val loading: Boolean = false, val problem: String? = null)

/** An invitation or a code of another person, being looked at. */
data class Looking<T>(val secret: String, val found: Remote<T>)

/** A short message at the bottom. `undo`: what it takes back. */
data class Said(val text: String, val id: Long, val undo: Boolean = false)

/** What came from asking to wake somebody up now. */
data class Waking(val refused: Map<String, String> = emptyMap(), val problem: String? = null, val maybeSent: Boolean = false)

/** Everything that the screens show. They only read this, so that they can be tried and photographed without a phone. */
data class World(
    val clock: Clock,
    val taste: Taste = Taste(),
    val book: Book = Book(),
    val account: State = State(Stage.NONE),
    /** False in a build without a server: only one's own alarms. */
    val hasServer: Boolean = true,
    /** Address of the web, for the links. */
    val web: String = "",
    val online: Boolean = true,
    /** Messages arrive at once. If not, only when asking every few hours. */
    val push: Boolean = true,
    /** Google already gave this phone its address: until then no message arrives, whatever [push] says. */
    val reachable: Boolean = true,
    /** Without one nothing can be allowed. */
    val screenLock: Boolean = true,

    /** Null until the disk answers. */
    val owns: List<OwnAlarm>? = null,
    val ownNames: Map<String, String> = emptyMap(),
    val rows: List<Row> = emptyList(),
    val scene: Scene = Scene.IDLE,
    val friendRings: Pair<Style, Insistence> = Style() to Insistence(),

    /** Null until it was looked at. */
    val checks: List<Check>? = null,
    val guide: Guide = Guide("Tu celular", emptyList()),
    /** Whether notifications still have to be asked for. */
    val asksNotifications: Boolean = false,

    val form: Form? = null,
    /** Null: it was asked for, and it could not be known. */
    val cards: Map<String, Card?> = emptyMap(),
    /** Asked to be cancelled, and not confirmed yet. */
    val cancelling: Set<String> = emptySet(),
    val waking: Waking = Waking(),
    val invite: Remote<Invite> = Remote(),
    val invitation: Looking<String>? = null,
    val login: Remote<LoginStarted> = Remote(),
    val approving: Looking<LoginSeen>? = null,
    val devices: Remote<List<Device>> = Remote(),
    /** Who is going to be called, whose number is not known yet. */
    val calling: String? = null,

    /** The tone that sounds as a sample. */
    val sampling: String? = null,
    /** The chosen tone of the phone can no longer be read. */
    val lostTone: String? = null,

    /** Something is being done with the server: its buttons wait. */
    val busy: Boolean = false,
    /** Of the last thing that was tried here. */
    val problem: String? = null,
    val said: Said? = null,
) {
    val now get() = clock.now
    val signedIn get() = account.stage == Stage.OPEN && account.me != null
    val me: String? get() = account.me?.person

    /** The own name that I gave them goes first. */
    fun nameOf(person: String?): String {
        if (person == null) return SOMEONE
        if (person == me) return "Yo"
        return book.names[person] ?: account.friends.firstOrNull { it.person == person }?.name ?: account.linking.firstOrNull { it.person == person }?.name
            ?: account.blocked.firstOrNull { it.person == person }?.name ?: SOMEONE
    }

    fun friend(person: String): Friend? = account.friends.firstOrNull { it.person == person }
    fun termsOf(person: String): Terms? = friend(person)?.theyAllow
    fun outgoing(alarm: String): Outgoing? = account.outgoing.firstOrNull { it.alarm == alarm }
    fun range(terms: Terms) = clock.range(terms.startMin, terms.endMin)

    val colors: Map<String, Int> by lazy { colorsOf(account) }

    /** Something is wrong enough for an alarm not to ring or not to be seen. */
    val broken: Int get() = checks.orEmpty().count { it.health == app.ringawake.ring.Health.BROKEN }
}
