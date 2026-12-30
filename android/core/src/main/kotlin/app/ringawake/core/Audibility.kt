package app.ringawake.core

/** What can be observed of the phone while it rings. */
data class Signals(
    val inCall: Boolean = false,
    val totalSilence: Boolean = false,
    /** The alarm channel is muted, by Do not disturb or by the system. */
    val muted: Boolean = false,
    val volume: Int = 1,
    /** Since Android 17 a refused audio focus is the only sign that the system plays the app as silence. */
    val focusRefused: Boolean = false,
    val playerBroken: Boolean = false,
    /** The position of the player moved since the last look. */
    val advancing: Boolean = false,
)

sealed interface Verdict {
    data object Audible : Verdict

    /** It has just started: there is nothing to say yet. */
    data object Unknown : Verdict
    data class Inaudible(val reason: Reason) : Verdict
}

object Audibility {
    fun judge(signals: Signals): Verdict = when {
        signals.inCall -> Verdict.Inaudible(Reason.IN_CALL)
        signals.totalSilence -> Verdict.Inaudible(Reason.TOTAL_SILENCE)
        signals.muted -> Verdict.Inaudible(Reason.ALARMS_SILENCED)
        signals.volume <= 0 -> Verdict.Inaudible(Reason.VOLUME_ZERO)
        signals.focusRefused -> Verdict.Inaudible(Reason.AUDIO_BLOCKED)
        signals.playerBroken -> Verdict.Inaudible(Reason.PLAYER_FAILED)
        signals.advancing -> Verdict.Audible
        else -> Verdict.Unknown
    }
}
