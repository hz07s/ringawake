package app.ringawake.ring

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import app.ringawake.core.Alarm
import app.ringawake.core.AlarmStore
import app.ringawake.core.Event
import app.ringawake.core.EventType
import app.ringawake.core.Insistence
import app.ringawake.core.Kind
import app.ringawake.core.Limits
import app.ringawake.core.Outcome
import app.ringawake.core.Order
import app.ringawake.core.OwnAlarm
import app.ringawake.core.Permission
import app.ringawake.core.Phase
import app.ringawake.core.Reason
import app.ringawake.core.Repeat
import app.ringawake.core.Row
import app.ringawake.core.Style
import app.ringawake.core.Trace
import app.ringawake.core.Wake

/** Small on purpose: it is read before the first unlock, where nothing private may be. */
internal class SqliteStore(context: Context) : SQLiteOpenHelper(context, "ring.db", null, RingSchema.VERSION), AlarmStore {
    override fun onCreate(db: SQLiteDatabase) = RingSchema.steps(0).forEach(db::execSQL)

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = RingSchema.steps(oldVersion, newVersion).forEach(db::execSQL)

    override fun <T> transaction(block: () -> T): T {
        val db = writableDatabase
        db.beginTransaction()
        try {
            return block().also { db.setTransactionSuccessful() }
        } finally {
            db.endTransaction()
        }
    }

    override fun rows() = query("SELECT * FROM alarm") { it.row() }
    override fun open() = query("SELECT * FROM alarm WHERE next_at IS NOT NULL") { it.row() }
    override fun row(id: String) = query("SELECT * FROM alarm WHERE id = ?", id) { it.row() }.firstOrNull()

    override fun put(row: Row) {
        val (alarm, trace) = row.alarm to row.trace
        val values = ContentValues().apply {
            put("id", alarm.id); put("rev", alarm.rev); put("at", alarm.at); put("kind", alarm.kind.name); put("expires_at", alarm.expiresAt)
            put("local", alarm.local); put("sender", alarm.sender); put("grp", alarm.group)
            alarm.insistence.run {
                put("rounds", rounds); put("round_ms", roundMs); put("pause_ms", pauseMs)
                put("max_checks", checks); put("check_after_ms", checkAfterMs); put("check_wait_ms", checkWaitMs); put("snooze_ms", snoozeMs)
            }
            alarm.style.let {
                put("sound", it.sound); put("volume", it.volume); put("ramp_ms", it.rampMs); put("vibrate", it.vibrate); put("screen", it.screen); put("tone", it.tone)
            }
            put("weekdays", alarm.repeat?.weekdays?.let(::daysText)); put("repeat_from", alarm.repeat?.from); put("repeat_until", alarm.repeat?.until); put("skip", alarm.repeat?.skip)
            put("reported", alarm.reported); put("accepted", alarm.accepted); put("seq", alarm.seq); put("n", row.n); put("told", row.told)
            put("phase", row.phase.name); put("next_at", row.nextAt); put("round", row.round); put("heard", row.heard)
            put("checks", row.checks); put("outcome", row.outcome?.name)
            put("scheduled_at", trace.scheduledAt); put("scheduled_boot", trace.scheduledBoot); put("fired_at", trace.firedAt); put("fired_by", trace.firedBy?.name)
            put("sounded_at", trace.soundedAt); put("route", trace.route); put("stopped_at", trace.stoppedAt)
            put("reason", trace.reason?.name); put("conditions", trace.conditions)
        }
        writableDatabase.insertWithOnConflict("alarm", null, values, SQLiteDatabase.CONFLICT_REPLACE).also { check(it >= 0) }
    }

    override fun prune(closedBefore: Long) {
        writableDatabase.delete("alarm", "phase = 'CLOSED' AND at < ?", arrayOf(closedBefore.toString()))
        writableDatabase.delete("event", "at < ?", arrayOf(closedBefore.toString()))
    }

    override fun remove(id: String) {
        writableDatabase.delete("alarm", "id = ?", arrayOf(id))
    }

    override fun owns() = query("SELECT * FROM own") {
        OwnAlarm(it.text("id")!!, it.text("time")!!, daysOf(it.text("weekdays")!!), it.flag("enabled"), Style.decode(it.text("style")!!), Insistence.decode(it.text("insistence")!!), it.text("skip"), it.text("date"))
    }

    override fun putOwn(own: OwnAlarm) = replace("own") {
        put("id", own.id); put("time", own.time); put("weekdays", daysText(own.weekdays)); put("enabled", own.enabled)
        put("style", own.style.encode()); put("insistence", own.insistence.encode()); put("skip", own.skip); put("date", own.date)
    }

    override fun removeOwn(id: String) {
        writableDatabase.delete("own", "id = ?", arrayOf(id))
    }

    override fun permissions() = query("SELECT * FROM permission") {
        it.text("sender")!! to Permission(
            ask = it.flag("ask"), wakeNow = it.flag("wake_now"), startMin = it.int("start_min"), endMin = it.int("end_min"),
            expiresAt = it.long("expires_at")!!, pausedUntil = it.long("paused_until")!!, suspended = it.flag("suspended"), idle = it.flag("idle"),
        )
    }.toMap()

    override fun setPermission(sender: String, permission: Permission?) {
        if (permission == null) writableDatabase.delete("permission", "sender = ?", arrayOf(sender))
        else replace("permission") {
            put("sender", sender); put("ask", permission.ask); put("wake_now", permission.wakeNow); put("start_min", permission.startMin); put("end_min", permission.endMin)
            put("expires_at", permission.expiresAt); put("paused_until", permission.pausedUntil); put("suspended", permission.suspended); put("idle", permission.idle)
        }
    }

    override fun events() = query("SELECT * FROM event ORDER BY seq") {
        Event(
            it.text("alarm_id")!!, it.int("rev"), it.int("n"), EventType.valueOf(it.text("type")!!), it.long("at")!!, it.text("reason")?.let(Reason::valueOf),
            it.long("until"), it.long("seq")!!,
        )
    }

    override fun addEvent(event: Event) = insert("event") {
        put("alarm_id", event.alarmId); put("rev", event.rev); put("n", event.n); put("type", event.type.name); put("at", event.at)
        put("reason", event.reason?.name); put("until", event.until)
    }

    override fun removeEvents(seqs: Collection<Long>) {
        // Numbers of our own, never text of others.
        if (seqs.isNotEmpty()) writableDatabase.execSQL("DELETE FROM event WHERE seq IN (${seqs.joinToString()})")
    }

    override fun orders() = query("SELECT * FROM orders ORDER BY seq") {
        Order(Order.Type.valueOf(it.text("type")!!), it.text("target"), it.long("until"), it.text("date"), it.long("seq")!!, it.text("limits")?.let(Limits::decode))
    }

    override fun addOrder(order: Order) = insert("orders") {
        put("type", order.type.name); put("target", order.target); put("until", order.until); put("date", order.date); put("limits", order.limits?.encode())
    }

    override fun removeOrder(seq: Long) {
        writableDatabase.delete("orders", "seq = ?", arrayOf(seq.toString()))
    }

    override fun value(key: String) = query("SELECT value FROM value WHERE name = ?", key) { it.text("value") }.firstOrNull()

    override fun setValue(key: String, value: String?) {
        if (value == null) writableDatabase.delete("value", "name = ?", arrayOf(key)) else replace("value") { put("name", key); put("value", value) }
    }

    private fun insert(table: String, fill: ContentValues.() -> Unit) {
        writableDatabase.insertOrThrow(table, null, ContentValues().apply(fill))
    }

    private fun replace(table: String, fill: ContentValues.() -> Unit) {
        writableDatabase.replaceOrThrow(table, null, ContentValues().apply(fill))
    }

    private fun daysText(days: Set<Int>) = days.sorted().joinToString(",")
    private fun daysOf(text: String) = text.split(",").filter { it.isNotEmpty() }.map(String::toInt).toSet()

    private fun <T> query(sql: String, vararg args: String, read: (Cursor) -> T): List<T> =
        writableDatabase.rawQuery(sql, args).use { cursor -> buildList { while (cursor.moveToNext()) add(read(cursor)) } }

    private fun Cursor.text(name: String): String? = getColumnIndexOrThrow(name).let { if (isNull(it)) null else getString(it) }
    private fun Cursor.long(name: String): Long? = getColumnIndexOrThrow(name).let { if (isNull(it)) null else getLong(it) }
    private fun Cursor.int(name: String): Int = getInt(getColumnIndexOrThrow(name))
    private fun Cursor.flag(name: String): Boolean = int(name) != 0

    private fun Cursor.row() = Row(
        alarm = Alarm(
            id = text("id")!!, at = long("at")!!, rev = int("rev"), kind = Kind.valueOf(text("kind")!!), expiresAt = long("expires_at")!!,
            local = text("local"), sender = text("sender"), group = text("grp"),
            insistence = Insistence(int("rounds"), long("round_ms")!!, long("pause_ms")!!, int("max_checks"), long("check_after_ms")!!, long("check_wait_ms")!!, long("snooze_ms")!!),
            style = Style(flag("sound"), int("volume"), long("ramp_ms")!!, flag("vibrate"), flag("screen"), text("tone")),
            repeat = text("weekdays")?.let { Repeat(daysOf(it), text("repeat_from")!!, long("repeat_until")!!, text("skip")) },
            reported = flag("reported"), accepted = flag("accepted"), seq = long("seq")!!,
        ),
        phase = Phase.valueOf(text("phase")!!), nextAt = long("next_at"), round = int("round"), heard = flag("heard"), checks = int("checks"),
        outcome = text("outcome")?.let(Outcome::valueOf),
        trace = Trace(
            scheduledAt = long("scheduled_at"), scheduledBoot = long("scheduled_boot")?.toInt(), firedAt = long("fired_at"), firedBy = text("fired_by")?.let(Wake::valueOf),
            soundedAt = long("sounded_at"), route = text("route"), stoppedAt = long("stopped_at"),
            reason = text("reason")?.let(Reason::valueOf), conditions = text("conditions"),
        ),
        n = int("n"), told = long("told"),
    )
}
