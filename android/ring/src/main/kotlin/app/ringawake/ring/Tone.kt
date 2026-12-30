package app.ringawake.ring

import android.content.Context

/** The sounds that come with the app. `key` is what is saved: it never changes. */
enum class Tone(val key: String, val label: String, internal val sound: Int) {
    CLASSIC("classic", "Clásico", R.raw.wake_tone),
    RISE("rise", "Ascendente", R.raw.rise_tone),
    BELLS("bells", "Campanas", R.raw.bells_tone),
    PULSE("pulse", "Pulso", R.raw.pulse_tone),
    ;

    companion object {
        /** Null: it is not one of ours, but the address of a sound of the phone. */
        fun of(key: String?): Tone? = if (key == null) CLASSIC else entries.firstOrNull { it.key == key }

        /** False: it was deleted or takes too long, so [CLASSIC] would sound instead. It waits for the answer: not in the main thread. */
        fun works(context: Context, key: String?): Boolean = ToneLoader.works(context, key)
    }
}
