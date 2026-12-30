package app.ringawake.core

/**
 * What synchronizing needs from the engine, and nothing else. Whoever talks to the server brings and takes; whether something
 * rings is decided here, with what is on disk and without a network.
 */
interface Remote {
    /**
     * An alarm that rings, brought by a message. With `sure = false` it is not refused because of the permissions: it answers
     * [PutResult.DOUBTFUL] and saves nothing. `serverTime` is that of the message, which may have been delayed.
     */
    fun put(alarm: Alarm, wake: Wake = Wake.MESSAGE, sure: Boolean = true, serverTime: Long = 0): PutResult

    /** Whoever created it cancelled it. It goes quiet, and it is confirmed even if it was never here. */
    fun cancel(id: String, rev: Int)

    /** Everything at once, in a single write. False: it was older than what is here, and it was ignored. */
    fun apply(state: RemoteState): Boolean

    /** Number of the last state applied. */
    fun seq(): Long

    /** Time of the server, taken from an HTTPS answer. Never from a message. */
    fun serverTime(time: Long)

    fun events(): List<Event>
    fun removeEvents(seqs: Collection<Long>)

    /** Restrictions made here that the server does not know yet. While there is one, the permissions of the server do not enter. */
    fun orders(): List<Order>
    fun removeOrder(seq: Long)

    /** The session was closed. What belongs to others goes, also what is ringing; one's own alarms stay. */
    fun signedOut()

    fun rows(): List<Row>
    fun permissions(): Map<String, Permission>

    /** 0: nothing is paused. */
    fun allPausedUntil(): Long
}
