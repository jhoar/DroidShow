package desktopApp.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

/** Fixtures hold four "pages" of text; see [pageContent]. */
class RarArchiveReaderTest {

    @Test
    fun `reads RAR4`() = assertReadsAllPages("rar4")

    @Test
    fun `reads solid RAR4`() = assertReadsAllPages("rar4-solid")

    @Test
    fun `reads RAR5`() = assertReadsAllPages("rar5")

    @Test
    fun `reads solid RAR5`() = assertReadsAllPages("rar5-solid")

    @Test
    fun `reports password protected archives`() {
        val names = listOf(
            "rar4-encrypted-files", "rar4-encrypted-headers", "rar5-encrypted-files", "rar5-encrypted-headers"
        )
        for (name in names) {
            assertThrows(name, PasswordProtectedArchiveException::class.java) {
                RarArchiveReader(fixture(name).toPath()).listImageEntries()
            }
        }
    }

    @Test
    fun `reports a file that is not a RAR as an IO error`() {
        val file = File.createTempFile("not-a-rar", ".rar").apply { deleteOnExit() }
        file.writeText("this is not a RAR archive, whatever its name says")

        assertThrows(IOException::class.java) { RarArchiveReader(file.toPath()).listImageEntries() }
    }

    private fun assertReadsAllPages(name: String) {
        RarArchiveReader(fixture(name).toPath()).use { reader ->
            val entries = reader.listImageEntries()
            assertEquals(4, entries.size)

            // Out of order: solid entries can only be unpacked after the ones before them.
            for (index in listOf(3, 0, 2, 1)) {
                val content = reader.openEntryStream(entries[index]).use { it.readBytes().decodeToString() }
                assertTrue("$name page ${index + 1}", content == pageContent(index + 1))
            }
        }
    }

    private fun pageContent(page: Int): String =
        (0 until 200).joinToString(separator = "") { "page $page line $it\n" }

    private fun fixture(name: String): File =
        File(checkNotNull(javaClass.getResource("/rar/$name.rar")) { "Missing fixture $name" }.toURI())
}
