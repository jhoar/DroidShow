package desktopApp.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Fixtures hold four "pages" of text; see [pageContent]. */
class SolidArchiveTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `reads pages in any order, repeatedly`() {
        val fixtures = listOf("sevenz/solid.7z", "sevenz/two-blocks.7z", "sevenz/not-solid.7z", "rar/rar4-solid.rar", "rar/rar5-solid.rar")
        for (fixture in fixtures) {
            for (order in listOf(listOf(0, 1, 2, 3, 0, 1), listOf(3, 2, 1, 0), listOf(2, 2, 0, 3, 1))) {
                open(fixture).use { reader ->
                    val entries = reader.listImageEntries()
                    for (page in order) assertEquals("$fixture $order", pageContent(page), reader.text(entries[page]))
                }
            }
        }
    }

    @Test
    fun `a damaged page does not affect the others`() {
        for (order in listOf(listOf(3, 0, 2, 1), listOf(0, 1, 2, 3), listOf(1, 3, 2, 0))) {
            open("rar/rar5-solid-damaged-page.rar").use { reader ->
                val entries = reader.listImageEntries()
                for (page in order) {
                    if (page == 1) {
                        assertThrows(IOException::class.java) { reader.text(entries[page]) }
                    } else {
                        assertEquals("$order", pageContent(page), reader.text(entries[page]))
                    }
                }
            }
        }
    }

    @Test
    fun `pages passed on the way to the last one are kept`() {
        for (fixture in listOf("sevenz/solid.7z", "rar/rar4-solid.rar", "rar/rar5-solid.rar")) {
            val file = resource(fixture).copyTo(folder.newFile(), overwrite = true)
            DesktopArchiveReaderFactory.create(file.path).use { reader ->
                val entries = reader.listImageEntries()
                reader.text(entries[3])
                assertTrue("$fixture should be closed", file.delete())
                for (page in 0..3) assertEquals(fixture, pageContent(page), reader.text(entries[page]))
            }
        }
    }

    @Test
    fun `unpacks each page once and then closes the archive`() {
        val archive = FakeArchive()
        SolidEntryReader(pageCount = { 5 }) { archive.Unpacker() }.use { reader ->
            for (page in listOf(3, 1, 4, 0, 2, 3)) {
                assertEquals("$page", reader.read(page, pagesBefore = (0 until page).toList()).decodeToString())
            }
        }

        assertEquals(listOf(0, 1, 2, 3, 4), archive.unpacked)
        assertEquals(1, archive.closeCount)
    }

    @Test
    fun `keeps working when pages can not be kept`() {
        val archive = FakeArchive()
        SolidEntryReader(pageCount = { 5 }, spool = EntrySpool(maxBytes = 2)) { archive.Unpacker() }.use { reader ->
            for (page in listOf(4, 1, 3, 3, 0)) {
                assertEquals("$page", reader.read(page, pagesBefore = (0 until page).toList()).decodeToString())
            }
        }
    }

    @Test
    fun `closing a reader that was never used does not open the archive`() {
        SevenZArchiveReader(File("missing.7z").toPath()).close()
        RarArchiveReader(File("missing.rar").toPath()).close()
    }

    @Test
    fun `closing stops a read in progress without waiting for it`() {
        val started = CountDownLatch(1)
        val closed = CountDownLatch(1)
        var unpackerClosed = false
        val reader = SolidEntryReader(pageCount = { 1 }) {
            object : SolidEntryReader.Unpacker {
                override fun unpack(index: Int, checkCancelled: () -> Unit): ByteArray {
                    started.countDown()
                    closed.await(5, TimeUnit.SECONDS)
                    checkCancelled()
                    throw AssertionError("Should have been cancelled")
                }

                override fun close() {
                    unpackerClosed = true
                }
            }
        }
        val executor = Executors.newSingleThreadExecutor()
        try {
            val read = executor.submit { reader.read(0, pagesBefore = emptyList()) }
            started.await(5, TimeUnit.SECONDS)
            reader.close()
            closed.countDown()

            val error = assertThrows(Exception::class.java) { read.get(5, TimeUnit.SECONDS) }
            assertEquals(IllegalStateException::class.java, error.cause?.javaClass)
            assertEquals(true, unpackerClosed)
        } finally {
            executor.shutdownNow()
        }
    }

    private class FakeArchive {
        val unpacked = mutableListOf<Int>()
        var closeCount = 0

        inner class Unpacker : SolidEntryReader.Unpacker {
            override fun unpack(index: Int, checkCancelled: () -> Unit): ByteArray {
                unpacked += index
                return "$index".toByteArray()
            }

            override fun close() {
                closeCount++
            }
        }
    }

    private fun ArchiveReader.text(entry: ArchiveEntryRef) = openEntryStream(entry).use { it.readBytes().decodeToString() }

    private fun open(fixture: String): ArchiveReader =
        DesktopArchiveReaderFactory.create(resource(fixture).path)

    private fun resource(name: String): File =
        File(checkNotNull(javaClass.getResource("/$name")) { "Missing fixture $name" }.toURI())

    private fun pageContent(page: Int): String =
        (0 until 200).joinToString(separator = "") { "page ${page + 1} line $it\n" }
}
