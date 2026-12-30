package app.ringawake.ring

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import app.ringawake.core.AlarmEngine
import app.ringawake.core.Signals
import app.ringawake.core.Style

/** Sound and vibration of one round. Only from the main thread. */
internal class RingPlayer(private val context: Context, private val state: PhoneState, private val volume: VolumeKeeper) {
    private var style = Style()
    private var player: MediaPlayer? = null
    private var broken = false

    /** In this round. The usual sound comes with the app and does not depend on anything. */
    private var toneFailed = false
    private var loading: ToneLoader? = null
    private val main = Handler(Looper.getMainLooper())
    private var startedAt = 0L
    private var gain = 1f

    /** Something is being read aloud over it. */
    private var under = false

    /** Since when there is a call. Null: there is none. */
    private var callSince: Long? = null

    /** In a call it only vibrates at first (D68). */
    private val waits get() = callSince?.let { SystemClock.elapsedRealtime() - it < AlarmEngine.HOLD } == true

    /** What the sound has now, for a voice as loud as it. Null: it is not sounding, or whoever is on the other side of a call would hear it. */
    val level: Float? get() = if (player == null || state.inCall()) null else gain * cap()
    private var vibrating = false
    private var focusRefused = false
    private var position = 0
    private var stuck = 0
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(ALARM).build()

    /** `waited`: it already vibrated as long as it had to, and the call goes on. */
    fun start(style: Style, waited: Boolean = false) {
        stop()
        this.style = style
        look()
        if (waited && callSince != null) callSince = SystemClock.elapsedRealtime() - AlarmEngine.HOLD
        startedAt = SystemClock.elapsedRealtime()
        toneFailed = false
        if (style.sound) gain = volume.raise(style.volume)
        step()
    }

    /** It waits for a call, or for its two minutes: it vibrates, also if that was turned off, because there is nothing else to notice it by. */
    fun hold() {
        stop()
        look()
        vibrate()
    }

    /** To be called twice a second, whatever is going on. True: there is a call. */
    fun look(): Boolean {
        val call = state.inCall()
        if (!call) callSince = null else if (callSince == null) callSince = SystemClock.elapsedRealtime()
        return call
    }

    /** To be called twice a second: it keeps the sound as it must be and tells what it sees. */
    fun step(): Signals {
        look()
        val waits = waits
        val advancing = if (style.sound) stepSound(waits) else true
        if (style.vibrate || waits && style.sound) vibrate() else quietVibration()
        return Signals(
            inCall = waits,
            totalSilence = state.totalSilence,
            muted = style.sound && state.alarmsMuted,
            volume = if (style.sound) state.alarmVolume else 1,
            focusRefused = focusRefused,
            playerBroken = broken,
            advancing = advancing,
        )
    }

    private fun stepSound(waits: Boolean): Boolean {
        if (waits) {
            release()
            return false
        }
        val playing = player ?: open() ?: return false
        val elapsed = SystemClock.elapsedRealtime() - startedAt
        val ramp = if (style.rampMs <= 0) 1f else (START + (1 - START) * elapsed / style.rampMs).coerceAtMost(1f)
        val volume = gain * ramp * cap() * (if (under) UNDER else 1f)
        return try {
            playing.setVolume(volume, volume)
            // In a call the system may send it to the earpiece, where nobody asleep hears it.
            if (callSince != null && playing.routedDevice?.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE) {
                playing.preferredDevice = state.audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            }
            val now = playing.currentPosition
            val moved = playing.isPlaying && now != position
            position = now
            stuck = if (moved) 0 else stuck + 1
            // Two seconds without moving: a new one instead of trusting that it will wake up, and not the chosen one again.
            if (stuck >= 4) {
                toneFailed = true
                release()
            }
            moved
        } catch (error: IllegalStateException) {
            fail(error)
            false
        }
    }

    /** With headphones on, never above half. */
    private fun cap() = if (onHeadphones()) (HEADPHONES / style.volume.coerceAtLeast(1)).coerceAtMost(1f) else 1f

    fun goUnder(on: Boolean) {
        under = on
        if (player != null) step()
    }

    /** The sound that was chosen, or the usual one if it cannot be read: deleted, or still locked after a reboot. */
    private fun open(): MediaPlayer? {
        val tone = style.tone.takeIf { !toneFailed } ?: return ours(null)
        if (Tone.of(tone) != null) return ours(tone) ?: ours(null)
        val loader = loading ?: ToneLoader(context, tone) { main.post { if (loading != null) step() } }.also { loading = it }
        loader.take()?.let { made ->
            loading = null
            return begin(made, last = false) ?: ours(null)
        }
        // The vibration is already on.
        if (!loader.failed) return null
        loader.drop()
        loading = null
        toneFailed = true
        return ours(null)
    }

    private fun ours(tone: String?): MediaPlayer? {
        val made = MediaPlayer()
        try {
            made.setAudioAttributes(ALARM)
            made.setTone(context, tone)
            made.prepare()
        } catch (error: Exception) {
            made.release()
            if (tone == null) fail(error) else toneFailed = true
            return null
        }
        return begin(made, last = tone == null)
    }

    private fun begin(made: MediaPlayer, last: Boolean): MediaPlayer? {
        try {
            made.isLooping = true
            made.setOnErrorListener { _, what, extra ->
                Log.w(RingController.TAG, "Player error $what/$extra")
                if (last) broken = true else toneFailed = true
                release()
                true
            }
            made.setVolume(0f, 0f)
            // Before Android 17 a refusal means other things and it sounds anyway. In a call it is always refused.
            val granted = state.audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_FAILED
            focusRefused = !granted && Build.VERSION.SDK_INT >= 37 && callSince == null
            made.start()
            player = made
            broken = false
            position = 0
            stuck = 0
            return made
        } catch (error: Exception) {
            made.release()
            if (last) fail(error) else {
                Log.w(RingController.TAG, "Chosen sound failed: ${error.javaClass.simpleName}")
                toneFailed = true
            }
            return null
        }
    }

    private fun fail(error: Exception) {
        Log.w(RingController.TAG, "Player failed: ${error.javaClass.simpleName}")
        broken = true
        release()
    }

    private fun onHeadphones() = player?.routedDevice?.type in HEADSETS

    fun route(): String = when {
        !style.sound -> "vibración"
        player?.routedDevice == null -> "sonido"
        onHeadphones() -> "auriculares"
        player?.routedDevice?.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "altavoz"
        else -> "otra salida (tipo ${player?.routedDevice?.type})"
    }

    private fun vibrate() {
        if (vibrating) return
        vibrating = true
        buzz(context, VibrationEffect.createWaveform(longArrayOf(0, 700, 300, 700, 1_100), 0))
    }

    private fun quietVibration() {
        if (vibrating) context.getSystemService(Vibrator::class.java).cancel()
        vibrating = false
    }

    private fun release() {
        loading?.drop()
        loading = null
        player?.release()
        player = null
    }

    /** Silence at once. The volume of the phone is restored by [VolumeKeeper.restore]. */
    fun stop() {
        quietVibration()
        release()
        state.audio.abandonAudioFocusRequest(focus)
        focusRefused = false
        broken = false
        under = false
    }

    /** The question: two soft notes and a touch, not an alarm. */
    fun ask(style: Style) {
        buzz(context, VibrationEffect.createWaveform(longArrayOf(0, 120, 120, 120), -1))
        if (!style.sound || state.inCall()) return
        try {
            val note = MediaPlayer()
            note.setAudioAttributes(ALARM)
            context.resources.openRawResourceFd(R.raw.ask_tone).use { note.setDataSource(it.fileDescriptor, it.startOffset, it.length) }
            note.setOnCompletionListener { it.release() }
            note.prepare()
            note.start()
        } catch (error: Exception) {
            Log.w(RingController.TAG, "Question without sound: ${error.javaClass.simpleName}")
        }
    }

    private fun buzz(context: Context, effect: VibrationEffect) {
        val vibrator = context.getSystemService(Vibrator::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(effect, ALARM)
        }
    }

    private companion object {
        const val START = 0.2f
        const val HEADPHONES = 50f
        const val UNDER = 0.2f
        val ALARM = ToneLoader.ALARM
        val HEADSETS = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_HEARING_AID,
        )
    }
}
