package app.ringawake.ring

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import app.ringawake.core.AlarmEngine
import app.ringawake.core.AlarmScheduler

/**
 * Always `setAlarmClock`: the system never delays it and leaves deep idle to deliver it. The alarms carry no data: when
 * one goes off, the engine looks at the clock and at its table.
 *
 * In Android 12 the person can take that permission away, and then the system erases those alarms without telling anybody. The next one
 * is always set twice, the second time in the way that needs no permission and may arrive late: that one stays (D69).
 *
 * @param inexact whether the alarms that there are depend on that second way.
 */
internal class SystemAlarms(private val context: Context, private val openApp: () -> PendingIntent?, private val inexact: (Boolean) -> Unit) : AlarmScheduler {
    private val manager = context.getSystemService(AlarmManager::class.java)

    fun allowed(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || manager.canScheduleExactAlarms()

    override fun program(times: List<Long>): Boolean {
        val exact = allowed()
        for (slot in 0 until AlarmEngine.SLOTS) {
            val at = times.getOrNull(slot)
            if (at != null) set(at, slot, AlarmReceiver.RING, exact) else cancel(slot, AlarmReceiver.RING)
        }
        if (Build.VERSION.SDK_INT in Build.VERSION_CODES.S..Build.VERSION_CODES.S_V2) {
            if (exact && times.isNotEmpty()) set(times[0], SPARE, AlarmReceiver.RING, exact = false) else cancel(SPARE, AlarmReceiver.RING)
        }
        inexact(!exact && times.isNotEmpty())
        return exact
    }

    /** One more, moved forward while it rings: if the system kills the process, it brings the sound back. */
    fun watch(at: Long) {
        set(at, WATCHDOG, AlarmReceiver.WATCH, allowed())
    }

    fun unwatch() = cancel(WATCHDOG, AlarmReceiver.WATCH)

    private fun set(at: Long, slot: Int, action: String, exact: Boolean) {
        val pending = pending(slot, action)!!
        if (exact) manager.setAlarmClock(AlarmManager.AlarmClockInfo(at, openApp()), pending)
        else manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
    }

    private fun cancel(slot: Int, action: String) {
        val pending = pending(slot, action, PendingIntent.FLAG_NO_CREATE) ?: return
        manager.cancel(pending)
        pending.cancel()
    }

    private fun pending(slot: Int, action: String, extra: Int = 0): PendingIntent? = PendingIntent.getBroadcast(
        context, slot,
        // Ahead of the broadcasts that can wait.
        Intent(context, AlarmReceiver::class.java).setAction(action).addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
        PendingIntent.FLAG_IMMUTABLE or extra,
    )

    private companion object {
        const val WATCHDOG = 1_000
        const val SPARE = 1_001
    }
}
