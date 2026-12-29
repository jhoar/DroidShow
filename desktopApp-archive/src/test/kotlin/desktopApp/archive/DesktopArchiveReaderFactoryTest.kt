package desktopApp.archive

import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DesktopArchiveReaderFactoryTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `opens archives by content whatever they are called`() {
        for (extension in listOf("cbz", "cbr", "cb7", "bin")) {
            assertOpens(zip("a-zip.$extension"), expectedImages = 1)
            assertOpens(sevenZ("a-7z.$extension"), expectedImages = 1)
            assertOpens(rar("rar4", "a-rar4.$extension"), expectedImages = 4)
            assertOpens(rar("rar5", "a-rar5.$extension"), expectedImages = 4)
        }
    }

    @Test
    fun `uses the name when the start of the file is not recognised`() {
        // Self-extracting ZIPs have a program in front, which the ZIP reader skips.
        val prefixed = folder.newFile("prefixed.cbz")
        prefixed.writeBytes("program".toByteArray() + zip("plain.cbz").readBytes())

        assertTrue(DesktopArchiveReaderFactory.create(prefixed.path) is ZipArchiveReader)
    }

    @Test
    fun `rejects other files`() {
        for (content in listOf("", "PK", "some text")) {
            val file = File(folder.root, "notes.txt").apply { writeText(content) }
            assertThrows(IllegalArgumentException::class.java) { DesktopArchiveReaderFactory.create(file.path) }
        }
        assertThrows(IOException::class.java) { DesktopArchiveReaderFactory.create("${folder.root}/missing.cbz") }
    }

    private fun assertOpens(file: File, expectedImages: Int) {
        DesktopArchiveReaderFactory.create(file.path).use { reader ->
            val entries = reader.listImageEntries()
            assertEquals(file.name, expectedImages, entries.size)
            assertTrue(file.name, reader.openEntryStream(entries[0]).use { it.readBytes() }.isNotEmpty())
        }
    }

    private fun zip(name: String): File = folder.newFile(name).also { file ->
        ZipOutputStream(file.outputStream()).use { output ->
            output.putNextEntry(ZipEntry("1.jpg"))
            output.write(1)
            output.closeEntry()
        }
    }

    private fun sevenZ(name: String): File = folder.newFile(name).also { file ->
        SevenZOutputFile(file).use { output ->
            output.putArchiveEntry(output.createArchiveEntry(file, "1.jpg"))
            output.write(1)
            output.closeArchiveEntry()
        }
    }

    private fun rar(fixture: String, name: String): File = folder.newFile(name).also { file ->
        file.writeBytes(checkNotNull(javaClass.getResource("/rar/$fixture.rar")).readBytes())
    }
}
