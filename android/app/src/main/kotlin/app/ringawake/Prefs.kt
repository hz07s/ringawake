package app.ringawake

import android.content.Context
import android.os.UserManager
import app.ringawake.core.Insistence
import app.ringawake.core.Style
import app.ringawake.logic.Accent
import app.ringawake.logic.Book
import app.ringawake.logic.Taste
import app.ringawake.logic.Theme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * What only this phone knows. [taste] can be read before the first unlock, because the alarm screen needs it; [book] has names and
 * numbers, so it stays closed until then.
 */
class Prefs(private val context: Context) {
    private val open = context.createDeviceProtectedStorageContext().getSharedPreferences("taste", Context.MODE_PRIVATE)
    private val closed by lazy { context.getSharedPreferences("book", Context.MODE_PRIVATE) }
    private val unlocked get() = context.getSystemService(UserManager::class.java).isUserUnlocked

    private val _taste = MutableStateFlow(readTaste())
    val taste: StateFlow<Taste> = _taste.asStateFlow()

    @Volatile private var read: Book? = null

    /** Empty before the first unlock, and that is not remembered. */
    var book: Book
        get() = read ?: if (unlocked) Book.decode(closed.getString("book", null)).also { read = it } else Book()
        set(value) {
            if (!unlocked) return
            read = value
            closed.edit().putString("book", value.encode()).apply()
        }

    /** The color of each person, by an identifier that says nothing: the alarm screen also starts before the first unlock. */
    var colors: Map<String, Int>
        get() = open.getString("colors", null).orEmpty().split(' ').mapNotNull { one -> one.substringAfterLast(':').toIntOrNull()?.let { one.substringBeforeLast(':') to it } }.toMap()
        set(value) = open.edit().putString("colors", value.entries.joinToString(" ") { "${it.key}:${it.value}" }).apply()

    /** The system asks for a permission only so many times: then it has to be done in its settings. */
    var askedNotifications: Boolean
        get() = open.getBoolean("asked_notifications", false)
        set(value) = open.edit().putBoolean("asked_notifications", value).apply()

    fun save(new: Taste) {
        _taste.value = new
        open.edit()
            .putString("theme", new.theme.name).putString("accent", new.accent.name).putBoolean("hours24", new.hours24)
            .putInt("start", new.startMin).putInt("end", new.endMin).putString("style", new.style.encode()).putString("insistence", new.insistence.encode())
            .putBoolean("welcomed", new.welcomed).apply()
    }

    private fun readTaste(): Taste {
        val usual = Taste()
        fun <T> read(key: String, usual: T, change: (String) -> T): T = open.getString(key, null)?.let { runCatching { change(it) }.getOrNull() } ?: usual
        return Taste(
            read("theme", usual.theme, Theme::valueOf), read("accent", usual.accent, Accent::valueOf), open.getBoolean("hours24", usual.hours24),
            open.getInt("start", usual.startMin), open.getInt("end", usual.endMin), read("style", usual.style, Style::decode), read("insistence", usual.insistence, Insistence::decode),
            open.getBoolean("welcomed", false),
        )
    }
}
