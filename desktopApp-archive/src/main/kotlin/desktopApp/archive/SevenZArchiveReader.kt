package desktopApp.archive

import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.channels.SeekableByteChannel
import java.nio.file.Files
import java.nio.file.Path

class SevenZArchiveReader(
    private val archivePath: Path
) : ArchiveReader {

    private data class SevenZEntryMetadata(
        val path: String,
        val index: Int,
        val uncompressedSize: Long,
        /** Entries of the same block are packed together, so the earlier ones are needed first. */
        val block: Int
    )

    private val metadataEntries by lazy {
        val discovered = mutableListOf<SevenZEntryMetadata>()
        val channel = SeekCountingChannel(Files.newByteChannel(archivePath))
        SevenZFile.builder().setSeekableByteChannel(channel).get().use { reader ->
            var index = 0
            var entry = reader.nextEntry
            while (entry != null) {
                if (entry.isImageFile()) {
                    discovered += SevenZEntryMetadata(
                        path = entry.requireName(),
                        index = index,
                        uncompressedSize = entry.size,
                        // Moving to the next entry seeks only when that entry starts a new block.
                        block = channel.seekCount
                    )
                }
                index++
                entry = reader.nextEntry
            }
        }
        discovered
    }

    private val pagesByBlock by lazy { metadataEntries.groupBy({ it.block }, { it.index }) }
    private val solidReader = SolidEntryReader(
        pageCount = { pagesByBlock.values.filter { it.size > 1 }.sumOf { it.size } }
    ) { SevenZUnpacker(archivePath) }

    private var isClosed = false
    private var metadataByIndexAndPath: Map<Pair<Int, String>, SevenZEntryMetadata>? = null

    private val imageEntries by lazy {
        metadataEntries
            .map {
                ArchiveEntryRef(
                    archivePath = archivePath,
                    entryPath = it.path,
                    compressedSize = -1L,
                    uncompressedSize = it.uncompressedSize,
                    index = it.index
                )
            }
            .sortedWith(compareBy(ArchiveEntrySupport.naturalPathComparator) { it.entryPath })
    }

    override fun listImageEntries(): List<ArchiveEntryRef> = imageEntries

    override fun openEntryStream(entry: ArchiveEntryRef): InputStream {
        require(entry.archivePath == archivePath) {
            "Archive entry does not belong to this archive reader."
        }

        check(!isClosed) { "Archive reader has been closed." }

        val key = entry.index to entry.entryPath
        val metadata = requireMetadataByIndexAndPath()[key]
            ?: throw IllegalArgumentException("7z entry not found: ${entry.entryPath}")
        val blockPages = pagesByBlock.getValue(metadata.block)
        if (blockPages.size > 1) {
            val pagesBefore = blockPages.filter { it < metadata.index }
            return ByteArrayInputStream(solidReader.read(metadata.index, pagesBefore))
        }

        val archive = SevenZFile.builder()
            .setPath(archivePath)
            .get()
        val sevenZEntry = archive.entries.elementAtOrNull(metadata.index)
            ?: run {
                archive.close()
                throw IllegalArgumentException("7z entry index out of range: ${metadata.index}")
            }

        if (sevenZEntry.name != metadata.path) {
            archive.close()
            throw IllegalArgumentException("7z entry mismatch for index ${metadata.index}")
        }

        val stream = archive.getInputStream(sevenZEntry)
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
        isClosed = true
        solidReader.close()
        metadataByIndexAndPath = null
    }

    private fun requireMetadataByIndexAndPath(): Map<Pair<Int, String>, SevenZEntryMetadata> {
        val existing = metadataByIndexAndPath
        if (existing != null) {
            return existing
        }

        return metadataEntries
            .associateBy { it.index to it.path }
            .also { metadataByIndexAndPath = it }
    }

    private fun SevenZArchiveEntry.isImageFile(): Boolean =
        !isDirectory && ArchiveEntrySupport.isImageEntry(name ?: "")

    private fun SevenZArchiveEntry.requireName(): String =
        name ?: throw IOException("Encountered 7z entry without a name.")

    private class SevenZUnpacker(archivePath: Path) : SolidEntryReader.Unpacker {
        private val archive = SevenZFile.builder().setPath(archivePath).get()
        private val entries = archive.entries.toList()

        override fun unpack(index: Int, checkCancelled: () -> Unit): ByteArray {
            // Continues after the last entry if it can, and starts the block over otherwise.
            val input = archive.getInputStream(entries[index])
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                checkCancelled()
                val count = input.read(buffer)
                if (count < 0) return output.toByteArray()
                output.write(buffer, 0, count)
            }
        }

        override fun close() = archive.close()
    }

    private class SeekCountingChannel(private val channel: SeekableByteChannel) : SeekableByteChannel by channel {
        var seekCount = 0
            private set

        override fun position(newPosition: Long): SeekableByteChannel {
            seekCount++
            channel.position(newPosition)
            return this
        }
    }

    private companion object {
        const val BUFFER_SIZE = 64 * 1024
    }
}
