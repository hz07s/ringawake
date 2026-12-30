package app.ringawake.ring

import android.content.Context
import android.media.AudioAttributes
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.util.Locale

/**
 * Reads aloud once in each round (D10), if [RingHost.aloud] gives something. The alarm never depends on it: without a voice in the
 * phone, or before the first unlock, it only sounds as always. Only from the main thread.
 *
 * @param speaking true while it speaks, for the sound to go down.
 */
internal class Speaker(private val context: Context, private val speaking: (Boolean) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private var voice: TextToSpeech? = null

    /**
     * `words` is asked for at that moment and not before: the text of a friend can arrive after the alarm. `level`: as loud as the
     * alarm, from 0 to 1, or null if it is not sounding.
     */
    fun say(after: Long, words: () -> String?, level: () -> Float?) {
        stop()
        main.postDelayed({
            words()?.let { text ->
                // Without any voice in the phone, it answers before returning.
                voice = TextToSpeech(context) { status -> main.post { begin(status, text, level()) } }
            }
        }, after)
    }

    private fun begin(status: Int, words: String, loud: Float?) {
        val voice = voice
        if (voice == null || loud == null) return
        if (status == TextToSpeech.SUCCESS && prepare(voice)) speak(voice, words, loud) else Log.w(RingController.TAG, "No voice to read with")
    }

    /** The words are private: a voice that sends them to a server is not used. */
    private fun prepare(voice: TextToSpeech): Boolean {
        voice.setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
        )
        // The words are in Spanish, whatever the language of the phone is.
        val locale = Locale.getDefault().takeIf { it.language == "es" } ?: Locale.forLanguageTag("es-US")
        if (voice.setLanguage(locale) < TextToSpeech.LANG_AVAILABLE) return false
        if (voice.voice?.isNetworkConnectionRequired == false) return true
        val here = voice.voices?.firstOrNull {
            it.locale.language == "es" && !it.isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features
        } ?: return false
        return voice.setVoice(here) == TextToSpeech.SUCCESS
    }

    private fun speak(voice: TextToSpeech, words: String, loud: Float) {
        fun tell(on: Boolean) { main.post { if (this.voice === voice) speaking(on) } }
        voice.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) = tell(true)
            override fun onDone(id: String?) = tell(false)
            @Deprecated("Replaced by the one with a code") override fun onError(id: String?) = tell(false)
            override fun onError(id: String?, code: Int) = tell(false)
        })
        val how = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, loud) }
        voice.speak(words.take(TextToSpeech.getMaxSpeechInputLength()), TextToSpeech.QUEUE_FLUSH, how, "alarm")
    }

    fun stop() {
        main.removeCallbacksAndMessages(null)
        voice?.run { stop(); shutdown() }
        if (voice != null) speaking(false)
        voice = null
    }
}
