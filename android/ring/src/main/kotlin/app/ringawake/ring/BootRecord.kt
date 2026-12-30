package app.ringawake.ring

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import app.ringawake.core.MINUTE

/**
 * Whether the app could start by itself after the last reboot. Some brands (Xiaomi above all) do not tell it that the
 * phone was turned on unless "Inicio automático" is allowed, and there is no public way of asking for that.
 */
class BootRecord internal constructor(private val context: Context) {
    private val saved = context.getSharedPreferences("boots", Context.MODE_PRIVATE)
    private fun count() = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)

    internal fun told() = saved.edit().putInt(TOLD, count()).apply()

    /** To be called when the app is opened: a reboot before the first use proves nothing. */
    fun opened() {
        if (!saved.contains(FIRST)) saved.edit().putInt(FIRST, count()).apply()
    }

    fun startedAlone(): Boolean? = judge(
        count(), if (saved.contains(FIRST)) saved.getInt(FIRST, 0) else null, if (saved.contains(TOLD)) saved.getInt(TOLD, 0) else null, SystemClock.elapsedRealtime(),
    )

    companion object {
        private const val FIRST = "first"
        private const val TOLD = "told"

        /** The system takes its time to tell everybody. */
        private const val SETTLED = 10 * MINUTE

        fun judge(boots: Int, first: Int?, told: Int?, uptime: Long): Boolean? = when {
            told == boots -> true
            first == null || first == boots || uptime < SETTLED -> null
            else -> false
        }
    }
}
