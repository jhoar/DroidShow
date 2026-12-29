package showlio.app.ui.viewer

import android.app.Application
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import showlio.app.R
import showlio.app.archive.ArchiveEntryRef
import showlio.app.archive.ArchiveReader
import showlio.app.archive.ArchiveReaderFactory
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.random.Random
import desktopApp.archive.PasswordProtectedArchiveException
import desktopApp.archive.UnsupportedArchiveFeatureException
import desktopApp.policy.ViewerIndexSelector
import desktopApp.policy.ViewerStatePolicy

class ViewerViewModel(
    application: Application,
    private val savedStateHandle: SavedStateHandle
) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(ViewerUiState())
    val uiState: StateFlow<ViewerUiState> = _uiState.asStateFlow()

    private val settingsStore = ViewerSettingsStore(application)
    private var imageEntries: List<ArchiveEntryRef> = emptyList()
    private var slideshowJob: Job? = null
    private var isSlideshowSuspended = false
    private var archiveLoadJob: Job? = null
    private var loadingUri: Uri? = null
    private var randomOrder: IntArray = IntArray(0)
    private var positionByImageIndex: IntArray = IntArray(0)
    private var currentOrderPosition: Int = -1
    private var activeReaderUri: Uri? = null
    private var activeReader: ArchiveReader? = null
    private val activeReaderMutex = Mutex()

    init {
        restoreSavedState()
    }

    fun loadArchiveIfNeeded(uri: Uri?) {
        val shouldLoad = ViewerStatePolicy.shouldStartArchiveLoad(
            requestedUri = uri?.toString(),
            currentUri = _uiState.value.archiveUri?.toString(),
            hasLoadedEntries = imageEntries.isNotEmpty(),
            loadingUri = loadingUri?.toString()
        )
        if (!shouldLoad || uri == null) return

        if (
            ViewerStatePolicy.shouldStopPlaybackForNewArchive(
                requestedUri = uri.toString(),
                currentUri = _uiState.value.archiveUri?.toString(),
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

    fun setSlideshowIntervalSeconds(seconds: Int) {
        val clampedSeconds = seconds.coerceIn(MIN_INTERVAL_SECONDS, MAX_INTERVAL_SECONDS)
        val intervalMs = clampedSeconds * 1_000L
        _uiState.value = _uiState.value.copy(slideshowIntervalMs = intervalMs)
        savedStateHandle[KEY_SLIDESHOW_INTERVAL_MS] = intervalMs
        settingsStore.save(_uiState.value)
        restartSlideshowLoopIfNeeded()
    }

    fun setDisplayMode(displayMode: ViewerUiState.DisplayMode) {
        if (_uiState.value.displayMode == displayMode) return

        val currentIndex = _uiState.value.currentIndex
        _uiState.value = _uiState.value.copy(displayMode = displayMode)
        savedStateHandle[KEY_DISPLAY_MODE] = displayMode.name
        settingsStore.save(_uiState.value)
        rebuildDisplayOrder(currentIndex)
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

    private fun loadArchive(uri: Uri, resetPosition: Boolean) {
        // Cancelling both jobs guarantees nothing from the previous archive can reach uiState:
        // they run on the main thread and cannot resume from withContext once cancelled.
        archiveLoadJob?.cancel()
        stopSlideshowLoop()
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
            rebuildDisplayOrder(restoredIndex)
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

        val entry = imageEntries[index]
        val bitmap = try {
            withContext(Dispatchers.IO) {
                val reader = ensureActiveReader(entry.archiveUri)
                reader.openEntryStream(entry).use { stream ->
                    decodeBitmap(stream)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (throwable: Throwable) {
            Log.w(LOG_TAG, "Unable to show archive entry at index $index", throwable)
            null
        }

        _uiState.value = _uiState.value.copy(
            isLoading = false,
            currentIndex = index,
            totalCount = imageEntries.size,
            bitmap = bitmap,
            errorMessage = if (bitmap == null) {
                getApplication<Application>().getString(R.string.error_unreadable_image)
            } else {
                null
            }
        )
        savedStateHandle[KEY_CURRENT_INDEX] = index
    }

    private fun decodeBitmap(stream: InputStream) =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val encodedBytes = stream.readBytes()
            if (encodedBytes.isEmpty()) {
                null
            } else {
                val source = ImageDecoder.createSource(ByteBuffer.wrap(encodedBytes))
                ImageDecoder.decodeBitmap(source)
            }
        } else {
            BitmapFactory.decodeStream(stream)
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
        // The loop may have been stopped after picking the next image but before showing it.
        // Continue from the image on screen so that one is not skipped in random order.
        currentOrderPosition = positionByImageIndex.getOrElse(_uiState.value.currentIndex) { currentOrderPosition }

        slideshowJob = viewModelScope.launch {
            while (_uiState.value.isPlaying && imageEntries.isNotEmpty()) {
                delay(_uiState.value.slideshowIntervalMs)
                if (!_uiState.value.isPlaying || imageEntries.isEmpty()) break
                val nextIndex = nextIndexForMode(_uiState.value.currentIndex)
                showEntry(nextIndex)
            }
        }
    }

    private fun nextIndexForMode(currentIndex: Int): Int {
        if (imageEntries.isEmpty()) return 0

        return when (_uiState.value.displayMode) {
            ViewerUiState.DisplayMode.SEQUENTIAL -> nextSequentialIndex(currentIndex)
            ViewerUiState.DisplayMode.RANDOM -> nextRandomIndex(currentIndex)
        }
    }

    private fun nextSequentialIndex(currentIndex: Int): Int =
        ViewerIndexSelector.nextSequentialIndex(currentIndex, imageEntries.size)

    private fun nextRandomIndex(currentIndex: Int): Int {
        ensureRandomDisplayOrder(currentIndex)
        val nextOrderPosition = nextRandomOrderPosition(currentOrderPosition, currentIndex)
        currentOrderPosition = nextOrderPosition
        return resolveRandomImageIndex(nextOrderPosition, currentIndex)
    }

    private fun ensureRandomDisplayOrder(currentIndex: Int) {
        if (!hasExpectedRandomTraversalShape()) {
            rebuildDisplayOrder(currentIndex)
        }
    }

    private fun hasExpectedRandomTraversalShape(): Boolean {
        if (_uiState.value.displayMode != ViewerUiState.DisplayMode.RANDOM) return false
        val totalCount = imageEntries.size
        if (totalCount == 0) return false
        if (randomOrder.size != totalCount || positionByImageIndex.size != totalCount) return false
        return currentOrderPosition in 0 until totalCount
    }

    private fun nextRandomOrderPosition(currentOrderPosition: Int, currentIndex: Int): Int {
        if (ViewerIndexSelector.shouldRebuildRandomOrder(currentOrderPosition, randomOrder.lastIndex)) {
            rebuildDisplayOrder(currentIndex)
            return ViewerIndexSelector.nextRandomOrderPosition(this.currentOrderPosition)
        }

        return ViewerIndexSelector.nextRandomOrderPosition(currentOrderPosition)
    }

    private fun resolveRandomImageIndex(nextOrderPosition: Int, currentIndex: Int): Int =
        ViewerIndexSelector.resolveRandomImageIndex(randomOrder, nextOrderPosition, currentIndex)

    private fun rebuildDisplayOrder(currentIndex: Int) {
        if (imageEntries.isEmpty()) {
            randomOrder = IntArray(0)
            positionByImageIndex = IntArray(0)
            currentOrderPosition = -1
            return
        }

        if (_uiState.value.displayMode == ViewerUiState.DisplayMode.RANDOM) {
            val randomTraversalState = ViewerIndexSelector.rebuildRandomTraversalState(
                totalCount = imageEntries.size,
                currentIndex = currentIndex,
                randomInt = { bound -> Random.Default.nextInt(bound) }
            )
            randomOrder = randomTraversalState.order
            positionByImageIndex = randomTraversalState.positionByImageIndex
            currentOrderPosition = randomTraversalState.currentOrderPosition
            return
        }

        randomOrder = IntArray(imageEntries.size) { it }
        positionByImageIndex = IntArray(imageEntries.size) { it }
        currentOrderPosition = currentIndex.coerceIn(0, imageEntries.lastIndex)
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
            .coerceIn(MIN_INTERVAL_SECONDS * 1_000L, MAX_INTERVAL_SECONDS * 1_000L)
        val displayMode = (savedStateHandle.get<String>(KEY_DISPLAY_MODE) ?: settingsStore.displayMode)
            ?.let { runCatching { ViewerUiState.DisplayMode.valueOf(it) }.getOrNull() }
            ?: ViewerUiState.DisplayMode.SEQUENTIAL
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
        const val MIN_INTERVAL_SECONDS = 1
        const val MAX_INTERVAL_SECONDS = 30
        private const val DEFAULT_SLIDESHOW_INTERVAL_MS = 3_000L
        private const val KEY_ARCHIVE_URI = "archive_uri"
        private const val KEY_CURRENT_INDEX = "current_index"
        private const val KEY_IS_PLAYING = "is_playing"
        private const val KEY_SLIDESHOW_INTERVAL_MS = "slideshow_interval_ms"
        private const val KEY_DISPLAY_MODE = "display_mode"
        private const val KEY_AUTOPLAY_ON_LOAD = "autoplay_on_load"
    }

    private fun errorMessageFor(throwable: Throwable): String {
        val app = getApplication<Application>()
        return when {
            throwable is IllegalArgumentException && throwable.message?.contains("Unsupported archive type") == true -> {
                app.getString(R.string.error_unsupported_archive)
            }

            hasCause(throwable) { it is PasswordProtectedArchiveException } -> {
                app.getString(R.string.error_password_protected)
            }

            hasCause(throwable) { it is UnsupportedArchiveFeatureException } -> {
                app.getString(R.string.error_unsupported_rar)
            }

            hasCause(throwable) { it is SecurityException } -> {
                app.getString(R.string.error_storage_permission_required)
            }

            hasCause(throwable) { it is IOException } -> {
                app.getString(R.string.error_corrupt_archive)
            }

            else -> app.getString(R.string.error_open_archive)
        }
    }

    private fun hasCause(throwable: Throwable, predicate: (Throwable) -> Boolean): Boolean {
        var current: Throwable? = throwable
        while (current != null) {
            if (predicate(current)) return true
            current = current.cause
        }
        return false
    }
}
