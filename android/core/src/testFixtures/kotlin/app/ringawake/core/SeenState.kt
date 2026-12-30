package app.ringawake.core

/**
 * What whoever set the alarm would see. Only the server computes it (`server/src/state.ts`) and the app only shows it: this copy
 * is for the tests, to know if what this phone says is understood as what really happened.
 */
object SeenState {
    class Facts(val now: Boolean, val status: String, val rev: Int, val at: Long, val expiresAt: Long)
    class Said(val id: String, val rev: Int, val n: Int, val type: String, val until: Long? = null, val reason: String? = null)

    private const val SILENCE = MINUTE
    private const val LONGEST_RING = HOUR
    private const val LONGEST = 2 * HOUR
    private const val TRAVEL = 26 * HOUR
    private val RANK = listOf("stored", "ringing", "round_ended", "no_answer", "not_rung", "refused", "cancelled", "stopped", "awake")
    private val ORDER = compareBy<Said>({ it.rev }, { it.n }, { RANK.indexOf(it.type) }, { it.id })

    fun of(facts: Facts, events: List<Said>, now: Long): String {
        if (facts.status == "withdrawn") return "unavailable"
        if (facts.status == "awaiting") return if (now < facts.at) "awaiting_approval" else "unavailable"
        val cancelling = facts.status == "cancelling"
        fun pending(otherwise: String) = if (cancelling && now < facts.expiresAt + LONGEST_RING) "cancel_pending" else otherwise

        val last = events.maxWithOrNull(ORDER)
        if (last != null && last.type != "stored") {
            if (last.type == "ringing" || last.type == "round_ended") {
                val silent = minOf(last.until!!, facts.expiresAt + LONGEST) + SILENCE
                return if (now >= silent) pending("unconfirmed") else if (last.type == "ringing") "ringing" else "paused_between_rounds"
            }
            if (last.rev >= facts.rev || now >= facts.at && last.type != "cancelled") return when (last.type) {
                "cancelled" -> if (cancelling) "cancelled" else "unavailable"
                "refused" -> if (last.reason == "expired") "not_delivered" else "unavailable"
                "stopped" -> pending("stopped")
                else -> last.type
            }
        }
        val kept = events.any { it.type == "stored" }
        val ended = if (kept) "unconfirmed" else "not_delivered"
        if (cancelling) return if (kept) pending("unconfirmed") else if (now < facts.expiresAt) "cancel_pending" else ended
        if (last != null && last.rev >= facts.rev) {
            val planned = last.until!!.coerceIn(facts.at - TRAVEL, facts.at + TRAVEL)
            val silent = (if (facts.now) planned.coerceIn(facts.at, facts.expiresAt) else planned) + SILENCE
            return if (now < silent) "stored" else "unconfirmed"
        }
        if (now < if (facts.now) facts.at + SILENCE else facts.at) return "sent"
        return if (now < facts.expiresAt) "late" else ended
    }
}
