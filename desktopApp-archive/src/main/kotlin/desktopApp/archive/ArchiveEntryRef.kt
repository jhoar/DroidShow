package desktopApp.archive

import java.nio.file.Path

data class ArchiveEntryRef(
    val archivePath: Path,
    val entryPath: String,
    val compressedSize: Long,
    val uncompressedSize: Long,
    val index: Int
)

/** Name to save the entry under: without folders and characters that some systems do not allow. */
val ArchiveEntryRef.fileName: String
    get() = entryPath.substringAfterLast('/').substringAfterLast('\\')
        .replace(Regex("""[:*?"<>|\p{Cntrl}]"""), "_")
