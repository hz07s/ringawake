package app.ringawake.ring

import android.app.Activity
import android.app.PendingIntent

/**
 * What this module needs from the app. The `Application` implements it, so it is there even when the system starts the
 * process only to ring.
 */
interface RingHost {
    /**
     * Name of whoever created the alarm. Null if it is unknown or cannot be read before the first unlock.
     * It is called while ringing: it must answer at once and never wait for the network.
     */
    fun callerName(sender: String?): String?

    /**
     * What the alarm is for: the name of one's own, or the text of the friend. Null if there is none or it cannot be read yet.
     * Like [callerName], at once.
     */
    fun about(alarmId: String): String? = null

    /**
     * What to read aloud over the sound in each round, or null, which is the usual: others who are near hear it too (D10). At once, like
     * [callerName].
     */
    fun aloud(alarmId: String): String? = null

    /** There are events or orders for the server. From any thread, and also before the first unlock. */
    fun toTell() = Unit

    /**
     * The screen of an alarm. That of the app has to be `directBootAware`, `showWhenLocked` and `turnScreenOn` in its manifest, and to work
     * with everything closed: before the first unlock it is the only thing that is seen.
     */
    fun alarmScreen(): Class<out Activity> = RingActivity::class.java

    /** Opened from the notifications and from the clock of the system. */
    fun openApp(): PendingIntent
}
