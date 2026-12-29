package desktopApp.archive

import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption

/**
 * Keeps unpacked entries in one temporary file, which the system deletes even if the app is
 * killed. Running out of space is not an error: further entries are just not kept.
 */
internal class EntrySpool(private val maxBytes: Long = DEFAULT_MAX_BYTES) : Closeable {

    private class Range(val offset: Long, val length: Int)

    private val ranges = HashMap<Int, Range>()
    private var channel: FileChannel? = null
    private var limit = maxBytes
    private var end = 0L

    val size: Int get() = ranges.size

    var isFull = false
        private set

    operator fun contains(index: Int): Boolean = index in ranges

    fun put(index: Int, content: ByteArray) {
        if (isFull || index in ranges) return
        try {
            val target = channel ?: open().also { channel = it }
            if (end + content.size > limit) {
                isFull = true
                return
            }
            val buffer = ByteBuffer.wrap(content)
            while (buffer.hasRemaining()) target.write(buffer, end + buffer.position())
            ranges[index] = Range(end, content.size)
            end += content.size
        } catch (_: IOException) {
            isFull = true
        }
    }

    /** Null if the entry is not kept or can no longer be read. */
    fun get(index: Int): ByteArray? {
        val range = ranges[index] ?: return null
        val source = channel ?: return null
        val buffer = ByteBuffer.allocate(range.length)
        return try {
            while (buffer.hasRemaining()) {
                if (source.read(buffer, range.offset + buffer.position()) < 0) return null
            }
            buffer.array()
        } catch (_: IOException) {
            null
        }
    }

    override fun close() {
        ranges.clear()
        channel?.close()
        channel = null
        isFull = true
    }

    private fun open(): FileChannel {
        // Not Files.createTempFile: only this one follows Android's per-app temporary folder.
        val file = File.createTempFile("showlio-pages", ".tmp")
        limit = minOf(maxBytes, file.usableSpace / 2)
        return FileChannel.open(
            file.toPath(),
            StandardOpenOption.READ,
            StandardOpenOption.WRITE,
            StandardOpenOption.DELETE_ON_CLOSE
        )
    }

    private companion object {
        const val DEFAULT_MAX_BYTES = 1024L * 1024L * 1024L
    }
}
