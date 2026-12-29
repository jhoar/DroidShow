package desktopApp.archive

import java.nio.file.Files
import java.nio.file.Path

object DesktopArchiveReaderFactory {
    fun create(archivePath: String): ArchiveReader = create(Path.of(archivePath))

    fun create(archivePath: Path): ArchiveReader {
        val kind = resolveArchiveType(archivePath) ?: throw UnsupportedArchiveTypeException()
        return kind.createReader(archivePath)
    }

    private fun resolveArchiveType(archivePath: Path): ArchiveKind? {
        // The name decides only for files that do not start with a known signature.
        val header = Files.newInputStream(archivePath).use(ArchiveSignature::readHeader)
        ArchiveSignature.detect(header)?.let { return it }

        val fileName = archivePath.fileName?.toString()
        val mimeType = runCatching { Files.probeContentType(archivePath) }.getOrNull()

        return ArchiveTypeResolver.resolve(fileName = fileName, mimeType = mimeType)
            ?: ArchiveTypeResolver.resolve(fileName = fileName, mimeType = null)
    }
}
