package app.ringawake.sync

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.Serializable

/** What is private: the session, the names and the texts. */
@Serializable
internal data class Secrets(
    val session: Session? = null,
    val snapshot: Snapshot? = null,
    /** Alarm -> what the friend wrote. The server gives it only once (S44). */
    val texts: Map<String, String> = emptyMap(),
    /** Alarm for others -> what one wrote. Until it leaves the list. */
    val sent: Map<String, Sent> = emptyMap(),
    /** The last `applied` that the server took. */
    val confirmed: Long = 0,
    /** What the server knows of this phone. */
    val told: Told? = null,
    /** The approval key that the server has. */
    val key: String? = null,
    /** It was replaced and does not work until then. */
    val keyWorksFrom: Long? = null,
    /** The session was closed from another place, and nobody has seen it yet. */
    val closedElsewhere: Boolean = false,
    /** There was an account and it can no longer be read, and nobody has seen it yet. */
    val unreadable: Boolean = false,
    /** When the last whole answer arrived, with the clock of the server. */
    val syncedAt: Long? = null,
)

@Serializable
internal data class Sent(val text: String, val at: Long)

@Serializable
internal data class Told(val push: Push? = null, val ready: Boolean = true, val zone: String = "")

/**
 * One file, in storage that is closed until the first unlock after turning the phone on. `open` says whether it can be read now:
 * before that there is no account at all, and nothing is written.
 */
class Vault(private val file: File, private val open: () -> Boolean = { true }) {
    @Volatile private var memory: Secrets? = null

    val isOpen get() = open()

    internal fun read(): Secrets {
        memory?.let { return it }
        if (!open()) return Secrets()
        synchronized(this) {
            memory?.let { return it }
            return load().also { memory = it }
        }
    }

    private fun load(): Secrets {
        repeat(TRIES) { turn ->
            if (!file.exists()) return Secrets()
            try {
                return JSON.decodeFromString(Secrets.serializer(), file.readText())
            } catch (_: IOException) {
                // The disk, and not what is written: it may be read later, so it is left as it is.
                if (turn < TRIES - 1) Thread.sleep(50)
            } catch (_: IllegalArgumentException) {
                // It is broken, and it will not get better.
                val none = Secrets(unreadable = true)
                try {
                    write(none)
                } catch (_: IOException) {
                    // The next time.
                }
                return none
            }
        }
        return Secrets(unreadable = true)
    }

    /** On disk when it returns. The old one stays whole until the new one is. */
    internal fun change(block: (Secrets) -> Secrets): Secrets = synchronized(this) {
        val old = read()
        val new = block(old)
        if (new == old) return old
        check(open()) { "Locked" }
        write(new)
        memory = new
        new
    }

    private fun write(new: Secrets) {
        file.parentFile?.mkdirs()
        val next = File(file.path + ".new")
        FileOutputStream(next).use {
            it.write(JSON.encodeToString(Secrets.serializer(), new).toByteArray())
            it.fd.sync()
        }
        Files.move(next.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    private companion object {
        const val TRIES = 3
    }
}
