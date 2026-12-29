package desktopApp.archive

import java.io.Closeable
import java.io.IOException
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Reads entries of a solid archive, where an entry can only be unpacked after all entries before
 * it. The archive stays open so that unpacking can continue where it stopped, and pages passed on
 * the way are kept, so that each page is unpacked once whatever the order they are shown in.
 *
 * @param pageCount number of pages that can be kept; the archive is closed once all of them are.
 */
internal class SolidEntryReader(
    private val pageCount: () -> Int,
    private val spool: EntrySpool = EntrySpool(),
    private val openUnpacker: () -> Unpacker
) : Closeable {

    /** Unpacks entries from an open archive. Fast if they are requested in archive order. */
    interface Unpacker : Closeable {
        /** Calls [checkCancelled], which may throw, regularly while unpacking. */
        fun unpack(index: Int, checkCancelled: () -> Unit): ByteArray
    }

    private val lock = ReentrantLock()
    private var unpacker: Unpacker? = null
    private var keepPassedPages = true

    @Volatile
    private var isClosed = false

    /** [pagesBefore] are the pages that have to be unpacked to reach [index], in archive order. */
    fun read(index: Int, pagesBefore: List<Int>): ByteArray {
        try {
            return lock.withLock {
                checkOpen()
                spool.get(index) ?: unpackUpTo(index, pagesBefore)
            }
        } finally {
            if (isClosed) releaseIfIdle()
        }
    }

    private fun unpackUpTo(index: Int, pagesBefore: List<Int>): ByteArray {
        for (page in pagesBefore) {
            if (!keepPassedPages || spool.isFull) break
            if (page in spool) continue
            try {
                spool.put(page, unpack(page))
            } catch (e: Throwable) {
                if (e !is IOException && e !is OutOfMemoryError) throw e
                checkOpen()
                // Damaged or too large. Trying again on every read would unpack everything before it each time.
                keepPassedPages = false
            }
        }

        val content = unpack(index)
        spool.put(index, content)
        if (spool.size == pageCount()) closeUnpacker()
        return content
    }

    private fun unpack(index: Int): ByteArray {
        val current = unpacker ?: openUnpacker().also { unpacker = it }
        try {
            return current.unpack(index, ::checkOpen)
        } catch (e: Throwable) {
            closeUnpacker()
            throw e
        }
    }

    private fun checkOpen() = check(!isClosed) { "Archive reader has been closed." }

    /** Does not wait for a read in progress, which stops by itself and then cleans up. */
    override fun close() {
        isClosed = true
        releaseIfIdle()
    }

    private fun releaseIfIdle() {
        if (!lock.tryLock()) return
        try {
            closeUnpacker()
            spool.close()
        } finally {
            lock.unlock()
        }
    }

    private fun closeUnpacker() {
        unpacker?.close()
        unpacker = null
    }
}
