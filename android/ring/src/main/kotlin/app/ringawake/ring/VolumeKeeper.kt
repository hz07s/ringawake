package app.ringawake.ring

import android.content.Context
import android.media.AudioManager
import kotlin.math.ceil

/**
 * Raises the alarm channel only while it rings. The previous volume is saved on disk before touching it: if the process
 * dies, it is restored the next time.
 */
internal class VolumeKeeper(context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val saved = context.getSharedPreferences("volume", Context.MODE_PRIVATE)

    /** Returns how loud the player must be, from 0 to 1, because the steps of the channel are too coarse for low volumes. */
    @Synchronized
    fun raise(percent: Int): Float {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        val wanted = max * percent.coerceIn(1, 100) / 100f
        val step = ceil(wanted).toInt().coerceIn(1, max)
        if (!saved.contains(BEFORE)) saved.edit().putInt(BEFORE, audio.getStreamVolume(AudioManager.STREAM_ALARM)).putInt(OURS, step).commit()
        else saved.edit().putInt(OURS, step).commit()
        set(step)
        return (wanted / step).coerceIn(0.02f, 1f)
    }

    @Synchronized
    fun restore() {
        if (!saved.contains(BEFORE)) return
        // If somebody moved it meanwhile, theirs is the good one.
        if (audio.getStreamVolume(AudioManager.STREAM_ALARM) == saved.getInt(OURS, -1)) set(saved.getInt(BEFORE, 0))
        saved.edit().clear().commit()
    }

    private fun set(step: Int) {
        try {
            audio.setStreamVolume(AudioManager.STREAM_ALARM, step, 0)
        } catch (_: SecurityException) {
            // Some brands refuse it in Do not disturb. What really sounds is checked afterwards.
        }
    }

    private companion object {
        const val BEFORE = "before"
        const val OURS = "ours"
    }
}
