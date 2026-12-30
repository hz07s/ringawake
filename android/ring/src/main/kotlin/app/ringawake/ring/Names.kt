package app.ringawake.ring

import android.content.Context
import android.os.UserManager

/** Names of one's own alarms. They are private, so they stay in storage that is closed until the first unlock. */
internal class Names(private val context: Context) {
    private val saved by lazy { context.getSharedPreferences("names", Context.MODE_PRIVATE) }
    private fun open() = context.getSystemService(UserManager::class.java).isUserUnlocked

    fun of(id: String): String? = if (open()) saved.getString(id, null) else null

    fun set(id: String, name: String?) {
        if (!open()) return
        val text = name?.trim()
        if (text.isNullOrEmpty()) saved.edit().remove(id).apply() else saved.edit().putString(id, text).apply()
    }
}
