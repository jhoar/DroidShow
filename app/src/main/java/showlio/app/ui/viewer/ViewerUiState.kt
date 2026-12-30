package showlio.app.ui.viewer

import android.graphics.Bitmap
import android.net.Uri
import desktopApp.policy.ViewerDisplayMode

data class ViewerUiState(
    val archiveUri: Uri? = null,
    val isLoading: Boolean = false,
    val isPlaying: Boolean = false,
    val autoplayOnLoad: Boolean = false,
    val slideshowIntervalMs: Long = 3_000L,
    val displayMode: ViewerDisplayMode = ViewerDisplayMode.SEQUENTIAL,
    val currentIndex: Int = 0,
    val totalCount: Int = 0,
    /** False at the start of a random sequence. */
    val canGoBack: Boolean = false,
    val bitmap: Bitmap? = null,
    val errorMessage: String? = null
)
