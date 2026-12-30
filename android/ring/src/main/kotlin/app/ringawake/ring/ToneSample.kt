package app.ringawake.ring

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import app.ringawake.core.Mode
import app.ringawake.core.Style
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * How a sound will be, for choosing it. It goes quiet by itself when its screen stops being seen, after some seconds, and if an alarm
 * starts to ring. Only from the main thread.
 */
class ToneSample(private val context: Context, private val screen: Lifecycle) {
    private val ring = RingController.of(context)
    private val main = Handler(Looper.getMainLooper())
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(ALARM).build()
    private var player: MediaPlayer? = null
    private var until = 0L

    private val _playing = MutableStateFlow(false)
    val playing: StateFlow<Boolean> = _playing.asStateFlow()

    private val leaving = object : DefaultLifecycleObserver {
        override fun onStop(owner: LifecycleOwner) = stop()
        override fun onDestroy(owner: LifecycleOwner) = stop()
    }

    /** With the volume that the alarms have on this phone now. False: that sound cannot be played, or it is not the time to. */
    fun play(style: Style): Boolean {
        stop()
        if (!screen.currentState.isAtLeast(Lifecycle.State.STARTED) || ring.state.inCall() || ring.scene.value.mode == Mode.RINGING) return false
        val made = MediaPlayer()
        try {
            made.setAudioAttributes(ALARM)
            made.setTone(context, style.tone)
            made.setVolume(style.volume / 100f, style.volume / 100f)
            made.isLooping = true
            made.setOnErrorListener { _, _, _ -> stop(); true }
            made.prepare()
            made.start()
        } catch (error: Exception) {
            made.release()
            Log.w(RingController.TAG, "Sample failed: ${error.javaClass.simpleName}")
            return false
        }
        player = made
        ring.state.audio.requestAudioFocus(focus)
        screen.addObserver(leaving)
        until = System.nanoTime() + LONGEST
        _playing.value = true
        main.post(watch)
        return true
    }

    private val watch = object : Runnable {
        override fun run() {
            if (System.nanoTime() > until || ring.scene.value.mode == Mode.RINGING || ring.state.inCall()) stop() else main.postDelayed(this, 200)
        }
    }

    fun stop() {
        main.removeCallbacks(watch)
        screen.removeObserver(leaving)
        val playing = player ?: return
        player = null
        playing.release()
        ring.state.audio.abandonAudioFocusRequest(focus)
        _playing.value = false
    }

    private companion object {
        const val LONGEST = 12_000_000_000L
        val ALARM: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    }
}

/** One of ours by its name, or one of the phone by its address. */
internal fun MediaPlayer.setTone(context: Context, tone: String?) {
    val own = Tone.of(tone)
    if (own != null) context.resources.openRawResourceFd(own.sound).use { setDataSource(it.fileDescriptor, it.startOffset, it.length) }
    else setDataSource(context, Uri.parse(tone))
}
