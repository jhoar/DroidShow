package desktopApp.viewer

import androidx.compose.ui.graphics.ImageBitmap
import desktopApp.archive.ArchiveEntryRef
import desktopApp.archive.ArchiveFailure
import desktopApp.archive.ArchiveReader
import desktopApp.archive.DesktopArchiveReaderFactory
import desktopApp.policy.ViewerDisplayMode
import desktopApp.policy.ViewerStatePolicy
import desktopApp.policy.ViewerTraversal
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.random.Random

class ViewerViewModel(
    private val persistence: ViewerPersistence = PreferencesViewerPersistence(),
    private val readerFactory: (String) -> ArchiveReader = DesktopArchiveReaderFactory::create,
    private val imageDecoder: ArchiveImageDecoder = DefaultArchiveImageDecoder(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    randomSeed: () -> Int = { Random.nextInt() },
    private val maxBitmapDimension: Int = DEFAULT_MAX_BITMAP_DIMENSION
) {

    private val _uiState = MutableStateFlow(ViewerUiState())
    val uiState: StateFlow<ViewerUiState> = _uiState.asStateFlow()

    private val traversal = ViewerTraversal(randomSeed)
    private var imageEntries: List<ArchiveEntryRef> = emptyList()
    private var slideshowJob: Job? = null
    private var loadingPath: String? = null
    private var activeReaderPath: String? = null
    private var activeReader: ArchiveReader? = null
    private val activeReaderMutex = Mutex()
    private var imageLoadJob: Job? = null
    @Volatile
    private var imageLoadRequestId: Long = 0L
    private var archiveLoadJob: Job? = null
    private var archiveLoadRequestId: Long = 0L

    init {
        restorePersistedState()
    }

    fun loadArchiveIfNeeded(path: String?) {
        val shouldLoad = ViewerStatePolicy.shouldStartArchiveLoad(
            requestedArchive = path,
            currentArchive = _uiState.value.archivePath,
            hasLoadedEntries = imageEntries.isNotEmpty(),
            loadingArchive = loadingPath
        )
        if (!shouldLoad || path == null) return

        if (ViewerStatePolicy.shouldStopPlaybackForNewArchive(path, _uiState.value.archivePath, _uiState.value.isPlaying)) {
            setPlaying(playing = false, restartLoop = false)
            stopSlideshowLoop()
        }

        loadArchive(path, resetPosition = true)
    }

    fun togglePlayback() {
        if (imageEntries.isEmpty()) {
            setPlaying(playing = false, restartLoop = false)
            return
        }

        setPlaying(playing = !_uiState.value.isPlaying)
    }

    fun setSlideshowIntervalSeconds(seconds: Int) {
        val intervalSeconds = ViewerStatePolicy.clampIntervalSeconds(seconds)
        updateState { it.copy(slideshowIntervalMs = intervalSeconds * 1_000L) }
        syncPersistenceFromState()
        restartSlideshowLoopIfNeeded()
    }

    fun setDisplayMode(displayMode: ViewerDisplayMode) {
        if (_uiState.value.displayMode == displayMode) return

        traversal.reset()
        val canGoBack = traversal.canGoBack(_uiState.value.currentIndex, imageEntries.size, displayMode)
        updateState { it.copy(displayMode = displayMode, canGoBack = canGoBack) }
        syncPersistenceFromState()
        restartSlideshowLoopIfNeeded()
    }

    fun setAutoplayOnLoad(enabled: Boolean) {
        if (_uiState.value.autoplayOnLoad == enabled) return
        updateState { it.copy(autoplayOnLoad = enabled) }
        syncPersistenceFromState()
    }

    /** Shows the next image. Only while the slideshow is paused. */
    fun showNextImage() {
        if (canStep()) showEntry(nextIndex())
    }

    /** Shows the image before the current one, in random order the one shown before it. */
    fun showPreviousImage() {
        if (!canStep()) return
        val state = _uiState.value
        traversal.previousIndex(state.currentIndex, imageEntries.size, state.displayMode)?.let(::showEntry)
    }

    private fun canStep(): Boolean {
        val state = _uiState.value
        return ViewerStatePolicy.canStep(imageEntries.size, state.isLoading, state.isPlaying)
    }

    /** Copies the image file as it is in the archive; the bitmap on screen may be scaled down. */
    fun saveImage(entry: ArchiveEntryRef, target: Path) {
        scope.launch {
            val message = try {
                withContext(Dispatchers.IO) {
                    val archivePath = entry.archivePath.toString()
                    // Not ensureActiveReader, which would replace the reader of a newer archive.
                    val reader = activeReaderMutex.withLock { activeReader.takeIf { activeReaderPath == archivePath } }
                        ?: throw IOException("Archive is no longer open")
                    val content = reader.openEntryStream(entry).use { it.readBytes() }
                    Files.write(target, content)
                }
                "Saved ${target.fileName}"
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                "Unable to save ${target.fileName}"
            }
            updateState { it.copy(saveMessage = message) }
        }
    }

    fun close() {
        stopSlideshowLoop()
        cancelImageLoad()
        cancelArchiveLoad()
        closeActiveReader()
        updateState { it.copy(bitmap = null, displayedEntry = null) }
    }

    private fun loadArchive(path: String, resetPosition: Boolean) {
        val requestId = nextArchiveLoadRequestId()
        loadingPath = path
        imageEntries = emptyList()
        cancelImageLoad()
        cancelArchiveLoad()
        // Read the restored index before updateLoadingState, which resets it.
        val initialIndex = ViewerStatePolicy.initialIndexForLoad(resetPosition, _uiState.value.currentIndex)
        updateLoadingState(path)
        updateState { it.copy(currentIndex = initialIndex) }
        syncPersistenceFromState()

        val job = scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val reader = ensureActiveReader(path)
                    reader.listImageEntries()
                }
            }

            if (!isArchiveLoadCurrent(requestId)) return@launch

            result.onSuccess { entries ->
                loadingPath = null
                imageEntries = entries
                if (entries.isEmpty()) {
                    clearContentWithError("No images found in archive")
                    stopSlideshowLoop()
                    return@onSuccess
                }

                val restoredIndex = ViewerStatePolicy.clampIndex(_uiState.value.currentIndex, entries.lastIndex)
                if (resetPosition) traversal.reset()
                showEntry(restoredIndex)
                if (_uiState.value.autoplayOnLoad && !_uiState.value.isPlaying) {
                    setPlaying(playing = true, restartLoop = false)
                }
                restartSlideshowLoopIfNeeded()
            }.onFailure { throwable ->
                if (throwable is CancellationException) return@onFailure
                closeActiveReader()
                loadingPath = null
                clearContentWithError(errorMessageFor(throwable))
                stopSlideshowLoop()
            }
        }
        archiveLoadJob = job
    }

    private fun setPlaying(playing: Boolean, restartLoop: Boolean = true) {
        updateState { it.copy(isPlaying = playing) }
        syncPersistenceFromState()
        if (restartLoop) restartSlideshowLoopIfNeeded()
    }

    private fun updateLoadingState(path: String?) {
        updateState {
            it.copy(
                archivePath = path,
                isLoading = path != null,
                errorMessage = null,
                saveMessage = null,
                bitmap = null,
                displayedEntry = null,
                currentEntry = null,
                currentIndex = 0,
                totalCount = 0
            )
        }
        syncPersistenceFromState()
    }

    private fun clearContentWithError(message: String, stopPlayback: Boolean = true) {
        imageEntries = emptyList()
        cancelImageLoad()
        updateState {
            it.copy(
                isLoading = false,
                isPlaying = if (stopPlayback) false else it.isPlaying,
                currentIndex = 0,
                totalCount = 0,
                currentEntry = null,
                bitmap = null,
                displayedEntry = null,
                errorMessage = message
            )
        }
        syncPersistenceFromState()
    }

    private fun syncPersistenceFromState() {
        val state = _uiState.value
        persistence.save(
            ViewerPersistedState(
                archivePath = state.archivePath,
                currentIndex = state.currentIndex,
                isPlaying = state.isPlaying,
                autoplayOnLoad = state.autoplayOnLoad,
                slideshowIntervalMs = state.slideshowIntervalMs,
                displayMode = state.displayMode,
                randomSequence = traversal.save()
            )
        )
    }

    private fun showEntry(index: Int): Job? {
        if (imageEntries.isEmpty()) return null

        val entry = imageEntries[index]
        cancelImageLoad()
        val requestId = nextImageLoadRequestId()
        val canGoBack = traversal.canGoBack(index, imageEntries.size, _uiState.value.displayMode)
        updateState {
            it.copy(
                isLoading = false,
                currentIndex = index,
                totalCount = imageEntries.size,
                canGoBack = canGoBack,
                currentEntry = entry,
                errorMessage = null,
                saveMessage = null
            )
        }
        syncPersistenceFromState()

        val job = scope.launch {
            // Kept outside withContext, which drops its result if the job is cancelled meanwhile.
            var decoded: ImageBitmap? = null
            try {
                withContext(Dispatchers.IO) {
                    val reader = ensureActiveReader(entry.archivePath.toString())
                    reader.openEntryStream(entry).use { stream ->
                        decoded = imageDecoder.decode(stream, maxDimension = maxBitmapDimension)
                    }
                }
                publishImageResult(requestId, entry, bitmap = decoded, errorMessage = null)
            } catch (e: CancellationException) {
                throw e
            } catch (throwable: Throwable) {
                publishImageResult(requestId, entry, bitmap = null, errorMessage = errorMessageFor(throwable))
            } finally {
                decoded?.let { if (_uiState.value.bitmap !== it) it.release() }
            }
        }
        imageLoadJob = job
        return job
    }

    private fun publishImageResult(
        requestId: Long,
        entry: ArchiveEntryRef,
        bitmap: ImageBitmap?,
        errorMessage: String?
    ) {
        updateState { state ->
            // Checked here so that a newer request cannot slip in between the check and the update.
            if (isImageLoadCurrent(requestId)) {
                state.copy(
                    bitmap = bitmap,
                    displayedEntry = entry.takeIf { bitmap != null },
                    errorMessage = errorMessage
                )
            } else {
                state
            }
        }
    }

    /** All state changes go through here: a bitmap is released as soon as the state drops it. */
    private inline fun updateState(transform: (ViewerUiState) -> ViewerUiState) {
        while (true) {
            val previous = _uiState.value
            val next = transform(previous)
            if (_uiState.compareAndSet(previous, next)) {
                if (previous.bitmap !== next.bitmap) previous.bitmap?.release()
                return
            }
        }
    }

    private suspend fun ensureActiveReader(path: String): ArchiveReader = activeReaderMutex.withLock {
        val currentReader = activeReader
        if (currentReader != null && activeReaderPath == path) return@withLock currentReader

        closeActiveReaderLocked()
        val newReader = readerFactory(path)
        activeReader = newReader
        activeReaderPath = path
        newReader
    }

    private fun closeActiveReader() {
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
        activeReaderPath = null
    }

    private fun restartSlideshowLoopIfNeeded() {
        stopSlideshowLoop()
        if (!_uiState.value.isPlaying || imageEntries.isEmpty()) return

        slideshowJob = scope.launch {
            while (_uiState.value.isPlaying && imageEntries.isNotEmpty()) {
                imageLoadJob?.join()
                if (!_uiState.value.isPlaying || imageEntries.isEmpty()) break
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

    private fun cancelImageLoad() {
        // Also invalidates a load that has finished decoding and can no longer be cancelled.
        nextImageLoadRequestId()
        imageLoadJob?.cancel()
        imageLoadJob = null
    }

    private fun cancelArchiveLoad() {
        archiveLoadJob?.cancel()
        archiveLoadJob = null
    }

    private fun nextImageLoadRequestId(): Long {
        imageLoadRequestId += 1L
        return imageLoadRequestId
    }

    private fun isImageLoadCurrent(requestId: Long): Boolean = imageLoadRequestId == requestId

    private fun nextArchiveLoadRequestId(): Long {
        archiveLoadRequestId += 1L
        return archiveLoadRequestId
    }

    private fun isArchiveLoadCurrent(requestId: Long): Boolean = archiveLoadRequestId == requestId

    private fun restorePersistedState() {
        val restored = persistence.load() ?: return
        val clampedIntervalMs = ViewerStatePolicy
            .clampIntervalSeconds((restored.slideshowIntervalMs / 1_000L).toInt())
            .toLong() * 1_000L

        updateState {
            it.copy(
                archivePath = restored.archivePath,
                currentIndex = restored.currentIndex,
                isPlaying = restored.isPlaying,
                autoplayOnLoad = restored.autoplayOnLoad,
                slideshowIntervalMs = clampedIntervalMs,
                displayMode = restored.displayMode,
                isLoading = !restored.archivePath.isNullOrBlank()
            )
        }

        if (!restored.archivePath.isNullOrBlank()) {
            traversal.restore(restored.randomSequence)
            loadArchive(restored.archivePath, resetPosition = false)
        }
    }

    private fun errorMessageFor(throwable: Throwable): String = when (ArchiveFailure.of(throwable)) {
        ArchiveFailure.UNSUPPORTED_TYPE -> "Unsupported archive format."
        ArchiveFailure.PASSWORD_PROTECTED -> "Password-protected archives are not supported."
        ArchiveFailure.UNSUPPORTED_FEATURE -> "This RAR archive uses a feature that is not supported."
        ArchiveFailure.ACCESS_DENIED -> "Permission denied or unable to read archive."
        ArchiveFailure.CORRUPT -> "Archive appears to be corrupt."
        ArchiveFailure.OTHER -> "Unable to open archive."
    }

    companion object {
        private const val DEFAULT_MAX_BITMAP_DIMENSION = 4096
    }
}
