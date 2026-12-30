package app.ringawake.core

/** Compares what was asked for with what was heard. */
data class Reliability(
    val total: Int,
    val onTime: Int,
    val late: Int,
    val missed: Int,
    /** Not their time yet, or not finished. */
    val pending: Int,
    val delays: List<Long>,
) {
    val sounded get() = onTime + late
    val worstDelay get() = delays.maxOrNull()
    val medianDelay get() = delays.sorted().let { if (it.isEmpty()) null else it[(it.size - 1) / 2] }

    companion object {
        /** The limit agreed for the night trial. */
        const val ON_TIME = 10 * SECOND

        /** From the time it was set for until the sound was confirmed. */
        fun delayOf(row: Row): Long? = row.trace.soundedAt?.let { it - row.alarm.at }

        /** Cancelled ones do not count unless they had already rung. */
        fun of(rows: List<Row>): Reliability {
            val counted = rows.filter { it.outcome != Outcome.CANCELLED && it.outcome != Outcome.REFUSED || it.trace.soundedAt != null }
            val delays = counted.mapNotNull(::delayOf)
            return Reliability(
                total = counted.size,
                onTime = delays.count { it <= ON_TIME },
                late = delays.count { it > ON_TIME },
                missed = counted.count { it.trace.soundedAt == null && it.phase == Phase.CLOSED },
                pending = counted.count { it.trace.soundedAt == null && it.phase != Phase.CLOSED },
                delays = delays,
            )
        }
    }
}

object NightTrial {
    const val COUNT = 20
    const val RING_MS = 12 * SECOND

    /** Of the whole night, each of the two rests: two hours and a half out of seven. */
    private const val REST_SHARE = 35L

    /**
     * Three groups with two long rests between them. Android does not enter deep idle with an alarm in the next hour, so
     * 20 evenly spread alarms would keep the phone half awake and prove less than they seem to: what comes after each
     * rest is the hard part. Uneven times, short, without repeating and without turning the screen on.
     */
    fun plan(group: String, from: Long, to: Long, style: Style, count: Int = COUNT, random: kotlin.random.Random): List<Alarm> {
        require(count > 0 && to - from >= count * MINUTE) { "Not enough time" }
        val rests = setOf(count / 3, count * 2 / 3) - 0
        val rest = (to - from) * REST_SHARE / 100
        val stretch = (to - from - rests.size * rest) / count
        return List(count) { i ->
            // The first part of each stretch, so that two of them are never next to each other.
            val at = from + rests.count { it <= i } * rest + i * stretch + random.nextLong(stretch * 6 / 10 + 1)
            Alarm(
                id = "$group:${i + 1}", at = at, group = group, style = style.copy(screen = false),
                insistence = Insistence(rounds = 1, roundMs = RING_MS, checks = 0),
            )
        }
    }
}
