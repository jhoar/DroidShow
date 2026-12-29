package desktopApp.archive

import com.github.junrar.Archive
import com.github.junrar.exception.RarException
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Path

class RarArchiveReader(
    private val archivePath: Path
) : ArchiveReader {

    private var isSolid = false
    private val solidReader = SolidEntryReader(pageCount = { imageEntries.size }) { RarUnpacker(archivePath) }

    private val imageEntries by lazy {
        RarArchiveOpener.openForListing(archivePath.toFile()).use { archive ->
            archive.fileHeaders
                .mapIndexedNotNull { index, header ->
                    if (header.isDirectory) {
                        null
                    } else {
                        val name = header.fileName
                        if (!ArchiveEntrySupport.isImageEntry(name)) {
                            null
                        } else {
                            ArchiveEntryRef(
                                archivePath = archivePath,
                                entryPath = name,
                                compressedSize = header.fullPackSize,
                                uncompressedSize = header.fullUnpackSize,
                                index = index
                            )
                        }
                    }
                }
                .sortedWith(compareBy(ArchiveEntrySupport.naturalPathComparator) { it.entryPath })
                .also {
                    // RAR5 marks only the entries, and only those after the first.
                    isSolid = archive.mainHeader?.isSolid == true || archive.fileHeaders.any { it.isSolid }
                }
        }
    }

    override fun listImageEntries(): List<ArchiveEntryRef> = imageEntries

    override fun openEntryStream(entry: ArchiveEntryRef): InputStream {
        require(entry.archivePath == archivePath) {
            "Archive entry does not belong to this archive reader."
        }

        val pages = imageEntries
        if (isSolid) {
            val pagesBefore = pages.map { it.index }.filter { it < entry.index }.sorted()
            return ByteArrayInputStream(solidReader.read(entry.index, pagesBefore))
        }

        val archive = Archive(archivePath.toFile())
        val header = archive.fileHeaders.getOrNull(entry.index)
            ?: throw IllegalArgumentException("RAR entry index out of range: ${entry.index}")

        if (header.fileName != entry.entryPath) {
            archive.close()
            throw IllegalArgumentException("RAR entry mismatch for index ${entry.index}")
        }

        val stream = archive.getInputStream(header)
            ?: throw IOException("Unable to open RAR entry stream: ${entry.entryPath}")

        return object : InputStream() {
            override fun read(): Int = stream.read()

            override fun read(b: ByteArray, off: Int, len: Int): Int = stream.read(b, off, len)

            override fun close() {
                try {
                    stream.close()
                } finally {
                    archive.close()
                }
            }
        }
    }

    override fun close() {
        solidReader.close()
    }

    private class RarUnpacker(archivePath: Path) : SolidEntryReader.Unpacker {
        private val archive = Archive(archivePath.toFile())

        override fun unpack(index: Int, checkCancelled: () -> Unit): ByteArray {
            val header = archive.fileHeaders.getOrNull(index)
                ?: throw IllegalArgumentException("RAR entry index out of range: $index")
            val output = object : ByteArrayOutputStream() {
                override fun write(b: ByteArray, off: Int, len: Int) {
                    checkCancelled()
                    super.write(b, off, len)
                }
            }
            try {
                // Continues after the last entry if it can, and starts over otherwise.
                archive.extractFile(header, output)
            } catch (e: RarException) {
                throw IOException("Unable to unpack RAR entry: ${header.fileName}", e)
            }
            return output.toByteArray()
        }

        override fun close() = archive.close()
    }
}
