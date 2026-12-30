package app.ringawake.ring

import android.content.Context
import android.os.PowerManager
import android.util.Log
import app.ringawake.core.Alarm
import app.ringawake.core.AlarmEngine
import app.ringawake.core.Display
import app.ringawake.core.Insistence
import app.ringawake.core.Limits
import app.ringawake.core.LocalTimes
import app.ringawake.core.Mode
import app.ringawake.core.OwnAlarm
import app.ringawake.core.Permission
import app.ringawake.core.Phase
import app.ringawake.core.PutResult
import app.ringawake.core.Reason
import app.ringawake.core.Remote
import app.ringawake.core.Row
import app.ringawake.core.Scene
import app.ringawake.core.Style
import app.ringawake.core.Wake
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The only door of this module. It does not know the network nor why an alarm exists.
 *
 * Its calls save to disk, so they do not belong in the main thread; [post] is there for buttons.
 */
class RingController private constructor(context: Context) : Display {
    internal val app: Context = context.applicationContext

    /** The only storage readable before the first unlock. No names, messages or tokens here. */
    internal val early: Context = app.createDeviceProtectedStorageContext()
    internal val host get() = app as? RingHost
    val state = PhoneState(app)
    internal val notices = Notices(app, ::aboutOf) { host }
    internal val clock = SystemAlarms(app, { host?.openApp() }, notices::inexact)
    internal val volume = VolumeKeeper(early)
    val boots = BootRecord(early)
    private val store = SqliteStore(early)
    private val names = Names(app)
    private val engine = AlarmEngine(store, clock, this, state, FileAside(File(early.filesDir, "aside")))
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "ring") }

    private val _scene = MutableStateFlow(Scene.IDLE)
    val scene: StateFlow<Scene> = _scene.asStateFlow()

    private val _changes = MutableStateFlow(0L)

    /** Goes up each time that something may have changed in [rows], [owns] or the permissions: read them again. */
    val changes: StateFlow<Long> = _changes.asStateFlow()

    // --- For whoever talks to the server --------------------------------------------------------------

    /**
     * The door of `sync`. An alarm brought by a message has to be put inside that message: its high priority allows starting to
     * ring. If the system does not allow it, the alarm clock does it some 5 seconds later.
     */
    val remote: Remote get() = engine

    /** The laboratory, which has no server. */
    fun put(alarm: Alarm, wake: Wake = Wake.APP): PutResult = engine.put(alarm, wake)
    fun cancelGroup(group: String) = engine.cancelGroup(group)
    fun allow(sender: String, permission: Permission) = engine.allow(sender, permission)

    // --- One's own alarms -----------------------------------------------------------------------------

    fun owns(): List<OwnAlarm> = engine.owns()

    /** Creates or changes it. False: it was for a day and hour that already passed, and it stays turned off. [name] is kept apart, where nobody reads it before the first unlock. */
    fun save(own: OwnAlarm, name: String? = names.of(own.id)): Boolean {
        names.set(own.id, name)
        return engine.save(own)
    }

    fun delete(id: String) {
        engine.delete(id)
        names.set(id, null)
    }

    fun nameOf(id: String): String? = names.of(id)

    /** A past day of one that repeats has the name of the whole. */
    internal fun aboutOf(id: String): String? = id.substringBefore('@').let { names.of(it) ?: host?.about(it) }

    /** Of several at once, only the first that has something: two voices would not be understood. */
    internal fun aloud(scene: Scene): String? = scene.rows.firstNotNullOfOrNull { host?.aloud(it.alarm.id) }

    /** Rings once, in [ms], and disappears. */
    fun nap(ms: Long, style: Style = Style(), insistence: Insistence = Insistence.OWN) = engine.nap("nap:${state.now()}", ms, style, insistence)

    /** Only the next time, of one's own or of a friend. [unskip] only undoes one's own: with a friend's, the server has to agree. */
    fun skipNext(id: String) = engine.skipNext(id)
    fun unskip(id: String) = engine.unskip(id)

    // --- Friends --------------------------------------------------------------------------------------

    // They rule here at once, without a network. If something of theirs rings it goes quiet and it does not ask afterwards.
    // One's own alarms are never touched. `until` null: until it is removed.

    fun pause(sender: String, until: Long? = null) = engine.pause(sender, until)
    fun pauseAll(until: Long? = null) = engine.pauseAll(until)
    fun cutAll() = engine.cutAll()
    fun revoke(sender: String) = engine.revoke(sender)
    fun block(sender: String) = engine.block(sender)
    fun unlink(sender: String) = engine.unlink(sender)
    fun decline(id: String) = engine.decline(id)

    /** Cuts down the schedule, "wake now" or asking for each one. It never allows more, whatever is given: that is `Account.allow`. */
    fun limit(sender: String, limits: Limits) = engine.limit(sender, limits)

    /** How the alarms of friends sound and insist here (D25). Null: the usual way. */
    fun friendRings(): Pair<Style, Insistence>? = engine.friendRings()
    fun setFriendRings(style: Style, insistence: Insistence) = engine.setFriendRings(style, insistence)

    fun rows(): List<Row> = engine.rows()

    /** What rings next, or null. */
    fun next(): Row? = rows().filter { it.phase == Phase.PENDING }.minByOrNull { it.alarm.at }

    // --- For the person -------------------------------------------------------------------------------

    // The sound goes away first, without waiting for anything that is being saved.

    fun stop(done: () -> Unit = {}) = act(done) { engine.stop() }
    fun awake(done: () -> Unit = {}) = act(done) { engine.awake() }
    fun snooze(done: () -> Unit = {}) = act(done) { engine.snooze() }

    /** "Silence Ana until tomorrow" (D14, D53). */
    fun muteUntilTomorrow(sender: String) = act({}) { engine.pause(sender, LocalTimes.untilTomorrow(state.now(), state.zone())) }

    fun silenceRound() = act({}) { engine.silenceRound() }

    private val saving = AtomicInteger()

    /** A button was pressed and what comes next is not known yet: meanwhile nothing brings the sound back. */
    internal val quiet get() = saving.get() > 0

    private fun act(done: () -> Unit, change: () -> Unit) {
        saving.incrementAndGet()
        RingService.current?.silence()
        post {
            try {
                try { change() } finally { saving.decrementAndGet() }
                // If there was nothing of theirs to turn off, or something else goes on, its sound comes back.
                RingService.current?.show(_scene.value)
            } finally {
                done()
            }
        }
    }

    // --- Inside -----------------------------------------------------------------------------------------

    fun tick(wake: Wake) = engine.tick(wake)
    internal fun heard(route: String) = post { engine.heard(route) }
    internal fun unheard(reason: Reason) = post { engine.unheard(reason) }

    fun post(block: () -> Unit) = worker.execute {
        try {
            block()
        } catch (error: Exception) {
            // Without the message: it could carry data of the person.
            Log.e(TAG, "Failed: ${error.javaClass.name}")
        }
    }

    override fun render(scene: Scene) {
        _scene.value = scene
        _changes.value++
        when (scene.mode) {
            in RingService.ACTIVE -> {
                notices.clear()
                val service = RingService.current
                if (service != null) service.show(scene) else startService()
            }
            else -> {
                RingService.current?.show(scene)
                if (scene.mode == Mode.IDLE) notices.clear() else notices.show(scene)
                if (RingService.current == null) {
                    volume.restore()
                    notices.stopped()
                }
            }
        }
    }

    /** The one of the alarm ends with its broadcast, and the service takes its own when it starts: this one goes in between. */
    private val bridge = app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ringawake:start").apply { setReferenceCounted(false) }

    internal fun startService() {
        bridge.acquire(BRIDGE_MS)
        try {
            RingService.start(app)
        } catch (error: IllegalStateException) {
            // Started from the background without permission (Android 12). An exact alarm does have it.
            Log.w(TAG, "Service not allowed now: ${error.javaClass.simpleName}. The alarm clock will do it")
            clock.watch(state.now() + RETRY_MS)
            // Its screen can be opened, and from there the service does start ([seen]).
            notices.update(_scene.value)
        }
    }

    /** The screen of the alarm is being looked at: now the system lets the service start, if it had not before. */
    fun seen() {
        if (RingService.current == null && _scene.value.mode in RingService.ACTIVE) startService()
    }

    override fun missed(rows: List<Row>) = notices.missed(rows)

    override fun toTell() {
        host?.toTell()
        _changes.value++
    }

    companion object {
        const val TAG = "RingAwake"
        /** Android delivers no alarm sooner than about 5 seconds, whatever is asked for. */
        private const val RETRY_MS = 1_000L
        private const val BRIDGE_MS = 10_000L

        @Volatile private var instance: RingController? = null

        fun of(context: Context): RingController = instance ?: synchronized(this) {
            instance ?: RingController(context).also { instance = it }
        }
    }
}
