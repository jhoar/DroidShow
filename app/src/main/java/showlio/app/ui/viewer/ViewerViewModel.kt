package showlio.app.ui.viewer

import android.app.Application
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.net.Uri
import android.util.Log
import android.view.Display
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import showlio.app.R
import showlio.app.archive.ArchiveReaderFactory
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import desktopApp.archive.ArchiveEntryRef
import desktopApp.archive.ArchiveFailure
import desktopApp.archive.ArchiveReader
import desktopApp.archive.fileName
import desktopApp.policy.ViewerDisplayMode
import desktopApp.policy.ViewerStatePolicy
import desktopApp.policy.ViewerTraversal

class ViewerViewModel(
    application: Application,
    private val savedStateHandle: SavedStateHandle
) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(ViewerUiState())
    val uiState: StateFlow<ViewerUiState> = _uiState.asStateFlow()

    private val settingsStore = ViewerSettingsStore(application)
    private val traversal = ViewerTraversal()
    private var imageEntries: List<ArchiveEntryRef> = emptyList()
    private var slideshowJob: Job? = null
    private var isSlideshowSuspended = false
    private var stepJob: Job? = null
    private var stepTargetIndex: Int? = null
    private var archiveLoadJob: Job? = null
    private var loadingUri: Uri? = null
    private var activeReaderUri: Uri? = null
    private var activeReader: ArchiveReader? = null
    private val activeReaderMutex = Mutex()
    private val entriesBeingSaved = mutableSetOf<ArchiveEntryRef>()
    private val messageChannel = Channel<String>(Channel.BUFFERED)

    /** Short messages to show once. */
    val messages: Flow<String> = messageChannel.receiveAsFlow()

    init {
        restoreSavedState()
    }

    fun loadArchiveIfNeeded(uri: Uri?) {
        val shouldLoad = ViewerStatePolicy.shouldStartArchiveLoad(
            requestedArchive = uri?.toString(),
            currentArchive = _uiState.value.archiveUri?.toString(),
            hasLoadedEntries = imageEntries.isNotEmpty(),
            loadingArchive = loadingUri?.toString()
        )
        if (!shouldLoad || uri == null) return

        if (
            ViewerStatePolicy.shouldStopPlaybackForNewArchive(
                requestedArchive = uri.toString(),
                currentArchive = _uiState.value.archiveUri?.toString(),
                isPlaying = _uiState.value.isPlaying
            )
        ) {
            setPlaying(playing = false, restartLoop = false)
            stopSlideshowLoop()
        }

        loadArchive(uri, resetPosition = true)
    }

    fun togglePlayback() {
        if (imageEntries.isEmpty()) {
            setPlaying(playing = false, restartLoop = false)
            return
        }

        val shouldPlay = !_uiState.value.isPlaying
        setPlaying(playing = shouldPlay)
    }

    /** Shows the next image. Only while the slideshow is paused. */
    fun showNextImage() = step { index, state ->
        traversal.nextIndex(index, imageEntries.size, state.displayMode)
    }

    /** Shows the image before the current one, in random order the one shown before it. */
    fun showPreviousImage() = step { index, state ->
        traversal.previousIndex(index, imageEntries.size, state.displayMode)
    }

    private fun step(targetIndex: (currentIndex: Int, state: ViewerUiState) -> Int?) {
        val state = _uiState.value
        if (!ViewerStatePolicy.canStep(imageEntries.size, state.isLoading, state.isPlaying)) return

        // Continue from an image that is still loading, so that quick taps are not lost.
        val target = targetIndex(stepTargetIndex ?: state.currentIndex, state) ?: return
        stepJob?.cancel()
        stepTargetIndex = target
        stepJob = viewModelScope.launch {
            showEntry(target)
            stepTargetIndex = null
        }
    }

    fun setSlideshowIntervalSeconds(seconds: Int) {
        val clampedSeconds = ViewerStatePolicy.clampIntervalSeconds(seconds)
        val intervalMs = clampedSeconds * 1_000L
        _uiState.value = _uiState.value.copy(slideshowIntervalMs = intervalMs)
        savedStateHandle[KEY_SLIDESHOW_INTERVAL_MS] = intervalMs
        settingsStore.save(_uiState.value)
        restartSlideshowLoopIfNeeded()
    }

    fun setDisplayMode(displayMode: ViewerDisplayMode) {
        if (_uiState.value.displayMode == displayMode) return

        traversal.reset()
        _uiState.value = _uiState.value.copy(
            displayMode = displayMode,
            canGoBack = traversal.canGoBack(_uiState.value.currentIndex, imageEntries.size, displayMode)
        )
        savedStateHandle[KEY_DISPLAY_MODE] = displayMode.name
        savedStateHandle[KEY_RANDOM_SEQUENCE] = traversal.save()
        settingsStore.save(_uiState.value)
        restartSlideshowLoopIfNeeded()
    }

    fun setAutoplayOnLoad(enabled: Boolean) {
        if (_uiState.value.autoplayOnLoad == enabled) return

        _uiState.value = _uiState.value.copy(autoplayOnLoad = enabled)
        savedStateHandle[KEY_AUTOPLAY_ON_LOAD] = enabled
        settingsStore.save(_uiState.value)
    }

    /**
     * Holds the slideshow on the current image while the viewer is not visible. The playing
     * state is kept, so the slideshow continues when it is no longer suspended.
     */
    fun setSlideshowSuspended(suspended: Boolean) {
        if (isSlideshowSuspended == suspended) return
        isSlideshowSuspended = suspended
        restartSlideshowLoopIfNeeded()
    }

    /** Copies the image file as it is in the archive; the bitmap on screen may be scaled down. */
    fun saveImage(index: Int) {
        val archiveUri = _uiState.value.archiveUri ?: return
        val entry = imageEntries.getOrNull(index) ?: return
        if (!entriesBeingSaved.add(entry)) return

        viewModelScope.launch {
            val application = getApplication<Application>()
            val message = try {
                val savedName = withContext(Dispatchers.IO) {
                    // Not ensureActiveReader, which would replace the reader of a newer archive.
                    val reader = activeReaderMutex.withLock { activeReader.takeIf { activeReaderUri == archiveUri } }
                        ?: throw IOException("Archive is no longer open")
                    val content = reader.openEntryStream(entry).use { it.readBytes() }
                    ImageExporter(application).export(entry.fileName, content)
                }
                application.getString(R.string.image_saved, savedName)
            } catch (e: CancellationException) {
                throw e
            } catch (throwable: Throwable) {
                Log.w(LOG_TAG, "Unable to save archive entry at index $index", throwable)
                application.getString(R.string.error_save_image)
            } finally {
                entriesBeingSaved -= entry
            }
            messageChannel.send(message)
        }
    }

    private fun loadArchive(uri: Uri, resetPosition: Boolean) {
        // Cancelling all jobs guarantees nothing from the previous archive can reach uiState:
        // they run on the main thread and cannot resume from withContext once cancelled.
        archiveLoadJob?.cancel()
        stepJob?.cancel()
        stepTargetIndex = null
        stopSlideshowLoop()
        if (resetPosition) traversal.reset()
        imageEntries = emptyList()
        loadingUri = uri

        // Read the saved index before updateLoadingState, which overwrites it.
        val initialIndex = ViewerStatePolicy.initialIndexForLoad(
            resetPosition = resetPosition,
            savedIndex = savedStateHandle[KEY_CURRENT_INDEX] ?: 0
        )
        updateLoadingState(uri)
        savedStateHandle[KEY_CURRENT_INDEX] = initialIndex

        archiveLoadJob = viewModelScope.launch {
            val entries = try {
                withContext(Dispatchers.IO) {
                    ensureActiveReader(uri).listImageEntries()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (throwable: Throwable) {
                closeActiveReader()
                loadingUri = null
                clearContentWithError(message = errorMessageFor(throwable))
                return@launch
            }

            loadingUri = null
            imageEntries = entries
            if (entries.isEmpty()) {
                clearContentWithError(
                    message = getApplication<Application>().getString(R.string.error_no_images)
                )
                return@launch
            }

            val restoredIndex = ViewerStatePolicy.clampIndex(
                index = initialIndex,
                lastIndex = entries.lastIndex
            )
            showEntry(restoredIndex)
            if (_uiState.value.autoplayOnLoad && !_uiState.value.isPlaying) {
                setPlaying(playing = true, restartLoop = false)
            }
            restartSlideshowLoopIfNeeded()
        }
    }

    private fun setPlaying(playing: Boolean, restartLoop: Boolean = true) {
        _uiState.value = _uiState.value.copy(isPlaying = playing)
        syncSavedStateFromUiState()
        if (restartLoop) {
            restartSlideshowLoopIfNeeded()
        }
    }

    private fun updateLoadingState(uri: Uri?) {
        _uiState.value = _uiState.value.copy(
            archiveUri = uri,
            isLoading = uri != null,
            currentIndex = 0,
            totalCount = 0,
            bitmap = null,
            errorMessage = null
        )
        syncSavedStateFromUiState()
    }

    private fun clearContentWithError(message: String, stopPlayback: Boolean = true) {
        imageEntries = emptyList()
        _uiState.value = _uiState.value.copy(
            isLoading = false,
            isPlaying = if (stopPlayback) false else _uiState.value.isPlaying,
            currentIndex = 0,
            totalCount = 0,
            bitmap = null,
            errorMessage = message
        )
        syncSavedStateFromUiState()
    }

    private fun syncSavedStateFromUiState() {
        val state = _uiState.value
        savedStateHandle[KEY_IS_PLAYING] = state.isPlaying
        savedStateHandle[KEY_ARCHIVE_URI] = state.archiveUri?.toString()
        savedStateHandle[KEY_CURRENT_INDEX] = state.currentIndex
        savedStateHandle[KEY_SLIDESHOW_INTERVAL_MS] = state.slideshowIntervalMs
        savedStateHandle[KEY_DISPLAY_MODE] = state.displayMode.name
        savedStateHandle[KEY_AUTOPLAY_ON_LOAD] = state.autoplayOnLoad
    }

    /** An entry that cannot be read is reported in [ViewerUiState.errorMessage]; it never throws. */
    private suspend fun showEntry(index: Int) {
        if (imageEntries.isEmpty()) return

        val archiveUri = _uiState.value.archiveUri ?: return
        val entry = imageEntries[index]
        var errorMessageId = R.string.error_unreadable_image
        val bitmap = try {
            withContext(Dispatchers.IO) {
                val reader = ensureActiveReader(archiveUri)
                reader.openEntryStream(entry).use { stream ->
                    decodeBitmap(stream)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (throwable: Throwable) {
            Log.w(LOG_TAG, "Unable to show archive entry at index $index", throwable)
            if (ArchiveFailure.of(throwable) == ArchiveFailure.PASSWORD_PROTECTED) {
                errorMessageId = R.string.error_password_protected
            }
            null
        }

        _uiState.value = _uiState.value.copy(
            isLoading = false,
            currentIndex = index,
            totalCount = imageEntries.size,
            canGoBack = traversal.canGoBack(index, imageEntries.size, _uiState.value.displayMode),
            bitmap = bitmap,
            errorMessage = if (bitmap == null) getApplication<Application>().getString(errorMessageId) else null
        )
        savedStateHandle[KEY_CURRENT_INDEX] = index
        savedStateHandle[KEY_RANDOM_SEQUENCE] = traversal.save()
    }

    private fun decodeBitmap(stream: InputStream): Bitmap? {
        // The display mode has the full panel size, unlike metrics that leave out the system bars.
        val screen = getApplication<Application>().getSystemService(DisplayManager::class.java)
            .getDisplay(Display.DEFAULT_DISPLAY)
            .mode
        return ScreenBitmapDecoder(screen.physicalWidth, screen.physicalHeight).decode(stream.readBytes())
    }

    private suspend fun ensureActiveReader(uri: Uri): ArchiveReader = activeReaderMutex.withLock {
        val currentReader = activeReader
        if (currentReader != null && activeReaderUri == uri) {
            return@withLock currentReader
        }

        closeActiveReaderLocked()
        val newReader = ArchiveReaderFactory.create(getApplication(), uri)
        // Creating a reader can block for a long time; drop it if the load was cancelled meanwhile.
        if (!currentCoroutineContext().isActive) {
            newReader.close()
            currentCoroutineContext().ensureActive()
        }
        activeReader = newReader
        activeReaderUri = uri
        newReader
    }

    private fun closeActiveReader() {
        // If locked, a cancelled load is still creating a reader and will close it itself.
        if (!activeReaderMutex.tryLock()) return
        try {
            closeActiveReaderLocked()
        } finally {
            activeReaderMutex.unlock()
        }
    }

    private fun closeActiveReaderLocked() {
        activeReader?.close()
        activeReader = null
        activeReaderUri = null
    }

    override fun onCleared() {
        archiveLoadJob?.cancel()
        stopSlideshowLoop()
        closeActiveReader()
        super.onCleared()
    }

    private fun restartSlideshowLoopIfNeeded() {
        stopSlideshowLoop()
        if (isSlideshowSuspended || !_uiState.value.isPlaying || imageEntries.isEmpty()) {
            return
        }

        slideshowJob = viewModelScope.launch {
            stepJob?.join()
            while (_uiState.value.isPlaying && imageEntries.isNotEmpty()) {
                delay(_uiState.value.slideshowIntervalMs)
                if (!_uiState.value.isPlaying || imageEntries.isEmpty()) break
                val nextIndex = nextIndex()
                showEntry(nextIndex)
            }
        }
    }

    private fun nextIndex(): Int {
        val state = _uiState.value
        return traversal.nextIndex(state.currentIndex, imageEntries.size, state.displayMode)
    }

    private fun stopSlideshowLoop() {
        slideshowJob?.cancel()
        slideshowJob = null
    }

    private fun restoreSavedState() {
        val uriString = savedStateHandle.get<String>(KEY_ARCHIVE_URI)
        val isPlaying = savedStateHandle.get<Boolean>(KEY_IS_PLAYING) ?: false
        val intervalMs = (
            savedStateHandle.get<Long>(KEY_SLIDESHOW_INTERVAL_MS)
                ?: settingsStore.slideshowIntervalMs
                ?: DEFAULT_SLIDESHOW_INTERVAL_MS
            )
            .coerceIn(
                ViewerStatePolicy.MIN_INTERVAL_SECONDS * 1_000L,
                ViewerStatePolicy.MAX_INTERVAL_SECONDS * 1_000L
            )
        val displayMode = (savedStateHandle.get<String>(KEY_DISPLAY_MODE) ?: settingsStore.displayMode)
            ?.let { runCatching { ViewerDisplayMode.valueOf(it) }.getOrNull() }
            ?: ViewerDisplayMode.SEQUENTIAL
        val autoplayOnLoad = savedStateHandle.get<Boolean>(KEY_AUTOPLAY_ON_LOAD) ?: settingsStore.autoplayOnLoad

        if (uriString.isNullOrBlank()) {
            _uiState.value = _uiState.value.copy(
                isPlaying = isPlaying,
                slideshowIntervalMs = intervalMs,
                displayMode = displayMode,
                autoplayOnLoad = autoplayOnLoad
            )
            return
        }

        val restoredUri = Uri.parse(uriString)
        traversal.restore(savedStateHandle.get<String>(KEY_RANDOM_SEQUENCE))
        _uiState.value = _uiState.value.copy(
            archiveUri = restoredUri,
            isLoading = true,
            isPlaying = isPlaying,
            slideshowIntervalMs = intervalMs,
            displayMode = displayMode,
            autoplayOnLoad = autoplayOnLoad
        )
        loadArchive(restoredUri, resetPosition = false)
    }

    companion object {
        private const val LOG_TAG = "ViewerViewModel"
        private const val DEFAULT_SLIDESHOW_INTERVAL_MS = 3_000L
        private const val KEY_ARCHIVE_URI = "archive_uri"
        private const val KEY_CURRENT_INDEX = "current_index"
        private const val KEY_IS_PLAYING = "is_playing"
        private const val KEY_SLIDESHOW_INTERVAL_MS = "slideshow_interval_ms"
        private const val KEY_DISPLAY_MODE = "display_mode"
        private const val KEY_RANDOM_SEQUENCE = "random_sequence"
        private const val KEY_AUTOPLAY_ON_LOAD = "autoplay_on_load"
    }

    private fun errorMessageFor(throwable: Throwable): String = getApplication<Application>().getString(
        when (ArchiveFailure.of(throwable)) {
            ArchiveFailure.UNSUPPORTED_TYPE -> R.string.error_unsupported_archive
            ArchiveFailure.PASSWORD_PROTECTED -> R.string.error_password_protected
            ArchiveFailure.UNSUPPORTED_FEATURE -> R.string.error_unsupported_rar
            ArchiveFailure.ACCESS_DENIED -> R.string.error_storage_permission_required
            ArchiveFailure.CORRUPT -> R.string.error_corrupt_archive
            ArchiveFailure.OTHER -> R.string.error_open_archive
        }
    )
}
