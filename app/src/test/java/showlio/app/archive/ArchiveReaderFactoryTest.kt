package showlio.app.archive

import android.app.Application
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
class ArchiveReaderFactoryTest {

    private val application = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun `opens mislabelled and nameless archives by content`() {
        for (uri in listOf("content://provider/docs/really-a-zip.cbr", "content://provider/docs/1234")) {
            var timesOpened = 0
            serve(Uri.parse(uri)) {
                timesOpened++
                ByteArrayInputStream(zip())
            }

            ArchiveReaderFactory.create(application, Uri.parse(uri)).use { reader ->
                val entry = reader.listImageEntries().single()
                assertEquals("page", reader.openEntryStream(entry).use { it.readBytes().decodeToString() })
            }
            assertEquals("The source may be a download", 1, timesOpened)
        }
    }

    @Test
    fun `reopens a mislabelled archive from the cache`() {
        val uri = Uri.parse("content://provider/docs/cached.cbr")
        serve(uri) { ByteArrayInputStream(zip()) }
        ArchiveReaderFactory.create(application, uri).close()
        serve(uri) { throw AssertionError("Should come from the cache") }

        ArchiveReaderFactory.create(application, uri).use { assertEquals(1, it.listImageEntries().size) }
    }

    @Test
    fun `rejects another file type without reading all of it`() {
        val uri = Uri.parse("content://provider/docs/movie.mp4")
        val source = ByteArrayInputStream(ByteArray(1_000_000))
        serve(uri) { source }

        val error = assertThrows(IllegalArgumentException::class.java) {
            ArchiveReaderFactory.create(application, uri)
        }

        assertEquals("Unsupported archive type", error.message)
        assertTrue("Only the header should be read", source.available() > 900_000)
    }

    private fun serve(uri: Uri, open: () -> InputStream) =
        shadowOf(application.contentResolver).registerInputStreamSupplier(uri, open)

    private fun zip(): ByteArray = ByteArrayOutputStream().also { bytes ->
        ZipOutputStream(bytes).use { output ->
            output.putNextEntry(ZipEntry("1.jpg"))
            output.write("page".toByteArray())
            output.closeEntry()
        }
    }.toByteArray()
}
