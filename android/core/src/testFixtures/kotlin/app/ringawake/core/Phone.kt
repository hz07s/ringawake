package app.ringawake.core

import java.time.LocalDateTime
import java.time.ZoneId

/** In memory. If a change fails halfway, everything goes back, like in SQLite. */
class MemoryStore : AlarmStore {
    private data class Disk(
        val rows: Map<String, Row> = emptyMap(), val events: List<Event> = emptyList(), val owns: Map<String, OwnAlarm> = emptyMap(),
        val permissions: Map<String, Permission> = emptyMap(), val orders: List<Order> = emptyList(), val values: Map<String, String> = emptyMap(),
    )

    private var disk = Disk()
        set(value) { if (full && value != field) error("No space left") else field = value }

    /** What is read is still there, and nothing can be written. */
    var full = false
    private var seq = 0L

    override fun <T> transaction(block: () -> T): T {
        val before = disk
        try {
            return block()
        } catch (error: Throwable) {
            disk = before
            throw error
        }
    }

    private fun <T> Map<String, T>.with(key: String, value: T?) = if (value == null) this - key else this + (key to value)

    override fun rows() = disk.rows.values.toList()
    override fun row(id: String) = disk.rows[id]
    override fun put(row: Row) { disk = disk.copy(rows = disk.rows + (row.alarm.id to row)) }
    override fun remove(id: String) { disk = disk.copy(rows = disk.rows - id) }
    override fun prune(closedBefore: Long) { disk = disk.copy(rows = disk.rows.filterValues { it.phase != Phase.CLOSED || it.alarm.at >= closedBefore }) }
    override fun owns() = disk.owns.values.toList()
    override fun putOwn(own: OwnAlarm) { disk = disk.copy(owns = disk.owns + (own.id to own)) }
    override fun removeOwn(id: String) { disk = disk.copy(owns = disk.owns - id) }
    override fun permissions() = disk.permissions
    override fun setPermission(sender: String, permission: Permission?) { disk = disk.copy(permissions = disk.permissions.with(sender, permission)) }
    override fun events() = disk.events
    override fun addEvent(event: Event) { disk = disk.copy(events = disk.events + event.copy(seq = ++seq)) }
    override fun removeEvents(seqs: Collection<Long>) { disk = disk.copy(events = disk.events.filter { it.seq !in seqs }) }
    override fun orders() = disk.orders
    override fun addOrder(order: Order) { disk = disk.copy(orders = disk.orders + order.copy(seq = ++seq)) }
    override fun removeOrder(seq: Long) { disk = disk.copy(orders = disk.orders.filter { it.seq != seq }) }
    override fun value(key: String) = disk.values[key]
    override fun setValue(key: String, value: String?) { disk = disk.copy(values = disk.values.with(key, value)) }
}

val LIMA: ZoneId = ZoneId.of("America/Lima")
fun at(local: String, zone: ZoneId = LIMA): Long = LocalDateTime.parse(local).atZone(zone).toInstant().toEpochMilli()

/** A phone with a clock moved by hand. */
class Phone(start: Long, private var zone: ZoneId = LIMA) : Environment, AlarmScheduler, Display {
    constructor(start: String = "2026-12-29T23:00") : this(at(start))

    val store = MemoryStore()
    class Corner : Aside {
        var text = ""
        override fun read() = text
        override fun write(text: String) { this.text = text }
    }
    val aside = Corner()
    var engine = AlarmEngine(store, this, this, this, aside)
    private var now = start
    private var booted = now - DAY
    private var boots = 1

    /** Nobody can move this one: that is why it is apart from `now`. */
    private var elapsed = DAY

    /** What the system has programmed: rebooting erases it. */
    var slots = listOf<Long>()
    var allowed = true
    var call = false
        set(value) {
            field = value
            // The service that vibrates looks at it twice a second.
            if (!value && scene.mode == Mode.HELD) { engine.tick(Wake.WATCHDOG); play() }
        }

    /** What stops the sound, if anything. */
    var obstacle: Reason? = null
    var scene = Scene.IDLE
    val scenes = mutableListOf<Pair<Long, Mode>>()
    val missed = mutableListOf<Row>()

    override fun now() = now
    override fun bootedAt() = booted
    override fun boots() = boots
    override fun elapsed() = elapsed
    override fun zone() = zone
    override fun inCall() = call
    override fun conditions() = "test"
    override fun program(times: List<Long>): Boolean {
        slots = if (allowed) times else emptyList()
        return allowed
    }

    override fun render(scene: Scene) {
        if (scene.mode != this.scene.mode) scenes += now to scene.mode
        this.scene = scene
    }

    override fun missed(rows: List<Row>) { missed += rows }

    /** Whoever synchronizes. */
    var told: () -> Unit = {}
    override fun toTell() = told()

    private fun move(to: Long) {
        elapsed += to - now
        now = to
    }

    /** What the service does as soon as something rings. */
    private fun play() {
        if (scene.mode == Mode.RINGING && scene.rows.any { !it.heard }) obstacle?.let { engine.unheard(it) } ?: engine.heard("speaker")
    }

    /** Time passes and the system delivers each alarm at its time. */
    fun until(end: Long, wake: Wake = Wake.ALARM) {
        play()
        while (true) {
            val next = slots.filter { it <= end }.minOrNull() ?: break
            move(maxOf(now, next))
            slots = slots.filter { it > next }
            engine.tick(wake)
            play()
        }
        move(end)
    }

    /** When something will happen, or null. */
    val next get() = slots.minOrNull()

    fun until(local: String) = until(at(local, zone))
    fun pass(ms: Long) = until(now + ms)

    /** Time passes and nothing is delivered: off, dead or stopped by the system. */
    fun jump(ms: Long) = move(now + ms)

    fun restart(wake: Wake) {
        engine = AlarmEngine(store, this, this, this, aside)
        engine.tick(wake)
        play()
    }

    fun reboot(offFor: Long, told: Boolean = true) {
        slots = emptyList()
        now += offFor
        booted = now
        elapsed = 0
        boots++
        if (told) restart(Wake.BOOT)
    }

    fun travel(to: ZoneId) {
        zone = to
        engine.tick(Wake.CLOCK)
    }

    fun setClock(to: Long) {
        booted += to - now
        now = to
        engine.tick(Wake.CLOCK)
        play()
    }

    fun row(id: String) = store.row(id)!!
    fun states(id: String) = store.events().filter { it.alarmId == id }.map { it.type.wire }

    /** Of one that repeats: how each past day ended. */
    fun days(id: String) = store.rows().filter { it.alarm.id.startsWith("$id@") }.sortedBy { it.alarm.at }.map { it.outcome }
    fun modes() = scenes.map { it.second }
}
