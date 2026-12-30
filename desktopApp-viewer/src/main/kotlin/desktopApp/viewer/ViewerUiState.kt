package desktopApp.viewer

import androidx.compose.ui.graphics.ImageBitmap
import desktopApp.archive.ArchiveEntryRef
import desktopApp.policy.ViewerDisplayMode

data class ViewerUiState(
    val archivePath: String? = null,
    val isLoading: Boolean = false,
    val isPlaying: Boolean = false,
    val autoplayOnLoad: Boolean = false,
    val slideshowIntervalMs: Long = 3_000L,
    val displayMode: ViewerDisplayMode = ViewerDisplayMode.SEQUENTIAL,
    val currentIndex: Int = 0,
    val totalCount: Int = 0,
    /** False at the start of a random sequence. */
    val canGoBack: Boolean = false,
    val currentEntry: ArchiveEntryRef? = null,
    val bitmap: ImageBitmap? = null,
    /** The entry [bitmap] was read from. Differs from [currentEntry] while the next image loads. */
    val displayedEntry: ArchiveEntryRef? = null,
    val errorMessage: String? = null,
    val saveMessage: String? = null
)
