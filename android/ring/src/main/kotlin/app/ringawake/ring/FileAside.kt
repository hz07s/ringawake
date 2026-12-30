package app.ringawake.ring

import app.ringawake.core.Aside
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** Its bytes are taken from the disk when there is space, and afterwards they are only written over: that never needs any more. */
internal class FileAside(private val file: File) : Aside {
    init {
        try {
            if (file.length() != SIZE.toLong()) put(ByteArray(SIZE))
        } catch (_: IOException) {
            // The disk is already full: the next time that the app starts.
        }
    }

    override fun read(): String = try {
        file.readBytes().takeWhile { it != END }.toByteArray().decodeToString()
    } catch (_: IOException) {
        ""
    }

    override fun write(text: String) {
        var kept = text
        // The oldest ones matter the least.
        while (kept.encodeToByteArray().size > SIZE) kept = kept.substringAfter('\n', "")
        put(kept.encodeToByteArray().copyOf(SIZE))
    }

    private fun put(bytes: ByteArray) = RandomAccessFile(file, "rw").use {
        it.write(bytes)
        it.fd.sync()
    }

    private companion object {
        const val SIZE = 4_096
        const val END: Byte = 0
    }
}
