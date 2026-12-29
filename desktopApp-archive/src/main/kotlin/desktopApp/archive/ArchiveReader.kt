package desktopApp.archive

import java.io.Closeable
import java.io.InputStream
import java.nio.file.Path

interface ArchiveReader : Closeable {
    fun listImageEntries(): List<ArchiveEntryRef>

    fun openEntryStream(entry: ArchiveEntryRef): InputStream
}

fun ArchiveKind.createReader(archivePath: Path): ArchiveReader = when (this) {
    ArchiveKind.ZIP -> ZipArchiveReader(archivePath)
    ArchiveKind.RAR -> RarArchiveReader(archivePath)
    ArchiveKind.SEVEN_Z -> SevenZArchiveReader(archivePath)
}
