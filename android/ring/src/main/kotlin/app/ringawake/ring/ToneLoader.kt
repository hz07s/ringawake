package app.ringawake.ring

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.SystemClock
import android.util.Log
import app.ringawake.core.SECOND
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * A sound of the phone belongs to another app or to a memory card, which may take its time or never answer. That happens in a thread
 * of its own: whoever rings does not wait for it more than [LIMIT].
 */
internal class ToneLoader(context: Context, tone: String, ready: () -> Unit = {}) {
    private val since = SystemClock.elapsedRealtime()
    private val done = CountDownLatch(1)
    private var made: MediaPlayer? = null
    private var dropped = false

    init {
        thread(name = "tone", isDaemon = true) {
            val player = MediaPlayer()
            try {
                player.setAudioAttributes(ALARM)
                player.setTone(context, tone)
                player.prepare()
                synchronized(this) { if (dropped) player.release() else made = player }
            } catch (error: Exception) {
                player.release()
                Log.w(RingController.TAG, "Chosen sound failed: ${error.javaClass.simpleName}")
            } finally {
                done.countDown()
                ready()
            }
        }
    }

    /** Whoever takes it has to release it. Null: not yet, or never. */
    @Synchronized
    fun take(): MediaPlayer? = made.also { made = null }

    /** There is nothing to wait for any more. */
    val failed get() = done.count == 0L || SystemClock.elapsedRealtime() - since >= LIMIT

    @Synchronized
    fun drop() {
        dropped = true
        take()?.release()
    }

    companion object {
        const val LIMIT = 3 * SECOND / 2
        val ALARM: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()

        /** Whether an alarm would sound with it. It waits, so not in the main thread. */
        fun works(context: Context, tone: String?): Boolean {
            if (Tone.of(tone) != null) return true
            val loader = ToneLoader(context, tone!!)
            loader.done.await(LIMIT, TimeUnit.MILLISECONDS)
            val made = loader.take()
            loader.drop()
            made?.release()
            return made != null
        }
    }
}
