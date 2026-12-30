package app.ringawake.ring

/**
 * The tables, one list of orders for each version. What is already on a phone is never edited: a change is a new list.
 * No names, messages or tokens: it is read before the first unlock.
 */
internal object RingSchema {
    private val FIRST = listOf(
        """CREATE TABLE alarm (
            id TEXT PRIMARY KEY, rev INTEGER NOT NULL, at INTEGER NOT NULL, kind TEXT NOT NULL, expires_at INTEGER NOT NULL,
            local TEXT, sender TEXT, grp TEXT,
            rounds INTEGER NOT NULL, round_ms INTEGER NOT NULL, pause_ms INTEGER NOT NULL,
            max_checks INTEGER NOT NULL, check_after_ms INTEGER NOT NULL, check_wait_ms INTEGER NOT NULL,
            sound INTEGER NOT NULL, volume INTEGER NOT NULL, ramp_ms INTEGER NOT NULL, vibrate INTEGER NOT NULL, screen INTEGER NOT NULL,
            phase TEXT NOT NULL, next_at INTEGER, round INTEGER NOT NULL, heard INTEGER NOT NULL, checks INTEGER NOT NULL, outcome TEXT,
            scheduled_at INTEGER, scheduled_boot INTEGER, fired_at INTEGER, fired_by TEXT, sounded_at INTEGER, route TEXT, stopped_at INTEGER, reason TEXT, conditions TEXT
        )""",
        "CREATE INDEX alarm_phase ON alarm (phase)",
        "CREATE TABLE event (seq INTEGER PRIMARY KEY AUTOINCREMENT, alarm_id TEXT NOT NULL, rev INTEGER NOT NULL, type TEXT NOT NULL, at INTEGER NOT NULL, reason TEXT)",
        "CREATE TABLE mute (sender TEXT PRIMARY KEY, until INTEGER NOT NULL)",
    )

    /** One's own alarms, those that repeat, and everything that the server needs. */
    private val SECOND = listOf(
        "ALTER TABLE alarm ADD COLUMN snooze_ms INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE alarm ADD COLUMN tone TEXT",
        "ALTER TABLE alarm ADD COLUMN weekdays TEXT",
        "ALTER TABLE alarm ADD COLUMN repeat_from TEXT",
        "ALTER TABLE alarm ADD COLUMN repeat_until INTEGER",
        "ALTER TABLE alarm ADD COLUMN skip TEXT",
        "ALTER TABLE alarm ADD COLUMN reported INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE alarm ADD COLUMN accepted INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE alarm ADD COLUMN seq INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE alarm ADD COLUMN n INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE alarm ADD COLUMN told INTEGER",
        "DROP INDEX alarm_phase",
        "CREATE INDEX alarm_next ON alarm (next_at) WHERE next_at IS NOT NULL",
        // Nothing read them in the first version, and without their number they cannot be sent.
        "DROP TABLE event",
        """CREATE TABLE event (
            seq INTEGER PRIMARY KEY AUTOINCREMENT, alarm_id TEXT NOT NULL, rev INTEGER NOT NULL, n INTEGER NOT NULL, type TEXT NOT NULL, at INTEGER NOT NULL,
            reason TEXT, until INTEGER
        )""",
        """CREATE TABLE permission (
            sender TEXT PRIMARY KEY, ask INTEGER NOT NULL, wake_now INTEGER NOT NULL, start_min INTEGER NOT NULL, end_min INTEGER NOT NULL,
            expires_at INTEGER NOT NULL, paused_until INTEGER NOT NULL, suspended INTEGER NOT NULL, idle INTEGER NOT NULL
        )""",
        // In the first version there were no permissions: whoever had an alarm here could set it.
        """INSERT INTO permission SELECT DISTINCT a.sender, 0, 1, 0, 1440, 8640000000000000,
            COALESCE((SELECT m.until FROM mute m WHERE m.sender = a.sender), 0), 0, 0 FROM alarm a WHERE a.sender IS NOT NULL AND a.phase <> 'CLOSED'""",
        "DROP TABLE mute",
        """CREATE TABLE own (
            id TEXT PRIMARY KEY, time TEXT NOT NULL, weekdays TEXT NOT NULL, enabled INTEGER NOT NULL, style TEXT NOT NULL, insistence TEXT NOT NULL, skip TEXT, date TEXT
        )""",
        "CREATE TABLE orders (seq INTEGER PRIMARY KEY AUTOINCREMENT, type TEXT NOT NULL, target TEXT, until INTEGER, date TEXT, limits TEXT)",
        "CREATE TABLE value (name TEXT PRIMARY KEY, value TEXT NOT NULL)",
    )

    private val VERSIONS = listOf(FIRST, SECOND)
    val VERSION = VERSIONS.size

    fun steps(from: Int, to: Int = VERSION): List<String> = VERSIONS.subList(from, to).flatten()
}
