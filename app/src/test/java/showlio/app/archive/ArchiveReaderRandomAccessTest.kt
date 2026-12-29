package showlio.app.archive

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
class ArchiveReaderRandomAccessTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `zip reader can open image entries repeatedly in random order`() {
        val imagePayloads = linkedMapOf(
            "images/001.png" to "zip-image-one".encodeToByteArray(),
            "images/010.jpg" to "zip-image-two".encodeToByteArray(),
            "images/002.webp" to "zip-image-three".encodeToByteArray()
        )
        val zipFile = createZipArchive(imagePayloads + ("docs/readme.txt" to "ignore".encodeToByteArray()))

        ZipArchiveReader(Uri.fromFile(zipFile), zipFile).use { reader ->
            val entries = reader.listImageEntries()
            assertEquals(imagePayloads.keys.sorted(), entries.map { it.entryPath }.sorted())

            val randomOrder = entries.shuffled(Random(42)) + entries.shuffled(Random(314))
            randomOrder.forEach { ref ->
                val bytes = reader.openEntryStream(ref).use { it.readBytes() }
                assertTrue(bytes.contentEquals(imagePayloads.getValue(ref.entryPath)))
            }
        }
    }

    @Test
    fun `7z reader can open image entries repeatedly in random order`() {
        val imagePayloads = linkedMapOf(
            "images/100.png" to "sevenz-image-one".encodeToByteArray(),
            "images/020.jpg" to "sevenz-image-two".encodeToByteArray(),
            "images/003.avif" to "sevenz-image-three".encodeToByteArray()
        )
        val sevenZFile = createSevenZArchive(imagePayloads + ("notes/skip.txt" to "ignore".encodeToByteArray()))

        SevenZArchiveReader(Uri.fromFile(sevenZFile), sevenZFile).use { reader ->
            val entries = reader.listImageEntries()
            assertEquals(imagePayloads.keys.sorted(), entries.map { it.entryPath }.sorted())

            val randomOrder = entries.shuffled(Random(7)) + entries.shuffled(Random(77))
            randomOrder.forEach { ref ->
                val bytes = reader.openEntryStream(ref).use { it.readBytes() }
                assertTrue(bytes.contentEquals(imagePayloads.getValue(ref.entryPath)))
            }
        }
    }

    @Test(expected = IllegalStateException::class)
    fun `7z reader rejects entry access after close`() {
        val sevenZFile = createSevenZArchive(mapOf("images/locked.png" to "locked".encodeToByteArray()))
        val reader = SevenZArchiveReader(Uri.fromFile(sevenZFile), sevenZFile)
        val entry = reader.listImageEntries().first()

        reader.close()
        reader.openEntryStream(entry)
    }

    @Test
    fun `archive readers defer heavy lookup structures until open request`() {
        val imagePayloads = (0 until 1200).associate { index ->
            "images/%04d.png".format(index) to "payload-$index".encodeToByteArray()
        }
        val zipFile = createZipArchive(imagePayloads + ("docs/readme.txt" to "ignore".encodeToByteArray()))
        val sevenZFile = createSevenZArchive(imagePayloads + ("docs/readme.txt" to "ignore".encodeToByteArray()))

        ZipArchiveReader(Uri.fromFile(zipFile), zipFile).use { reader ->
            val listed = reader.listImageEntries()
            assertEquals(1200, listed.size)
            assertNull(privateField(reader, "zipEntriesByOffset"))
            assertNull(privateField(reader, "metadataByIndexAndPath"))

            val sample = listed.shuffled(Random(100)).take(25)
            sample.forEach { ref ->
                val bytes = reader.openEntryStream(ref).use { it.readBytes() }
                assertTrue(bytes.contentEquals(imagePayloads.getValue(ref.entryPath)))
            }

            val zipLookup = privateField(reader, "zipEntriesByOffset") as Map<*, *>
            val zipMetadataLookup = privateField(reader, "metadataByIndexAndPath") as Map<*, *>
            assertEquals(1201, zipLookup.size)
            assertEquals(1200, zipMetadataLookup.size)
        }

        SevenZArchiveReader(Uri.fromFile(sevenZFile), sevenZFile).use { reader ->
            val listed = reader.listImageEntries()
            assertEquals(1200, listed.size)
            assertNull(privateField(reader, "metadataByIndexAndPath"))

            val sample = listed.shuffled(Random(101)).take(25)
            sample.forEach { ref ->
                val bytes = reader.openEntryStream(ref).use { it.readBytes() }
                assertTrue(bytes.contentEquals(imagePayloads.getValue(ref.entryPath)))
            }

            val sevenZMetadataLookup = privateField(reader, "metadataByIndexAndPath") as Map<*, *>
            assertEquals(1200, sevenZMetadataLookup.size)
        }
    }

    @Test
    fun `7z reader supports switching from random opens to sequential opens`() {
        val imagePayloads = (0 until 64).associate { index ->
            "images/%03d.png".format(index) to "payload-$index".encodeToByteArray()
        }
        val sevenZFile = createSevenZArchive(imagePayloads)

        SevenZArchiveReader(Uri.fromFile(sevenZFile), sevenZFile).use { reader ->
            val listed = reader.listImageEntries()
            listed.shuffled(Random(55)).take(16).forEach { ref ->
                val bytes = reader.openEntryStream(ref).use { it.readBytes() }
                assertTrue(bytes.contentEquals(imagePayloads.getValue(ref.entryPath)))
            }

            val listedAgain = reader.listImageEntries()
            assertEquals(listed.map { it.entryPath }, listedAgain.map { it.entryPath })
            listedAgain.forEach { ref ->
                val bytes = reader.openEntryStream(ref).use { it.readBytes() }
                assertTrue(bytes.contentEquals(imagePayloads.getValue(ref.entryPath)))
            }
        }
    }

    private fun privateField(target: Any, name: String): Any? {
        val field = target.javaClass.getDeclaredField(name)
        field.isAccessible = true
        return field.get(target)
    }

    private fun createZipArchive(entries: Map<String, ByteArray>): File {
        val file = File.createTempFile("zip-random-access", ".zip", context.cacheDir)
        ZipOutputStream(file.outputStream().buffered()).use { output ->
            entries.forEach { (name, payload) ->
                output.putNextEntry(ZipEntry(name))
                output.write(payload)
                output.closeEntry()
            }
        }
        return file
    }

    private fun createSevenZArchive(entries: Map<String, ByteArray>): File {
        val file = File.createTempFile("sevenz-random-access", ".7z", context.cacheDir)
        SevenZOutputFile(file).use { output ->
            entries.forEach { (name, payload) ->
                val entry: SevenZArchiveEntry = output.createArchiveEntry(file, name)
                entry.size = payload.size.toLong()
                output.putArchiveEntry(entry)
                output.write(payload)
                output.closeArchiveEntry()
            }
            output.finish()
        }
        return file
    }
}
