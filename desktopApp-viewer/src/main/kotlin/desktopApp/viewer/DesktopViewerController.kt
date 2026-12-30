package desktopApp.viewer

import desktopApp.archive.ArchiveEntryRef
import desktopApp.policy.ViewerDisplayMode
import java.nio.file.Path
import kotlinx.coroutines.flow.StateFlow

class DesktopViewerController(
    private val viewModel: ViewerViewModel = ViewerViewModel()
) {
    val uiState: StateFlow<ViewerUiState> get() = viewModel.uiState
    val state get() = viewModel.uiState.value

    fun loadArchive(path: String?) {
        viewModel.loadArchiveIfNeeded(path)
    }

    fun togglePlayback() {
        viewModel.togglePlayback()
    }

    fun setSlideshowIntervalSeconds(seconds: Int) {
        viewModel.setSlideshowIntervalSeconds(seconds)
    }

    fun setDisplayMode(displayMode: ViewerDisplayMode) {
        viewModel.setDisplayMode(displayMode)
    }

    fun setAutoplayOnLoad(enabled: Boolean) {
        viewModel.setAutoplayOnLoad(enabled)
    }

    fun saveImage(entry: ArchiveEntryRef, target: Path) {
        viewModel.saveImage(entry, target)
    }

    fun showNextImage() {
        viewModel.showNextImage()
    }

    fun showPreviousImage() {
        viewModel.showPreviousImage()
    }

    fun close() {
        viewModel.close()
    }
}
