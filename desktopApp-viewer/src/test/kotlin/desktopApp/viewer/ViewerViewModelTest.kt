package desktopApp.viewer

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import desktopApp.archive.ArchiveEntryRef
import desktopApp.archive.ArchiveReader
import desktopApp.policy.ViewerDisplayMode
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewerViewModelTest {

    @Test
    fun intervalIsClampedToOneAndThirtySeconds() {
        val vm = createViewModel()

        vm.setSlideshowIntervalSeconds(0)
        assertEquals(1_000L, vm.uiState.value.slideshowIntervalMs)

        vm.setSlideshowIntervalSeconds(99)
        assertEquals(30_000L, vm.uiState.value.slideshowIntervalMs)

        vm.close()
    }

    @Test
    fun loadArchiveStopsPlaybackWhenArchiveChanges() = runBlocking {
        val vm = createViewModel()
        vm.loadArchiveIfNeeded("/tmp/a.cbz")
        vm.awaitImage()
        vm.togglePlayback()
        assertTrue(vm.uiState.value.isPlaying)

        vm.loadArchiveIfNeeded("/tmp/b.cbz")
        assertFalse(vm.uiState.value.isPlaying)
        vm.close()
    }

    @Test
    fun duplicateLoadsAreGuarded() = runBlocking {
        val createCalls = AtomicInteger(0)
        val vm = createViewModel(readerFactory = {
            createCalls.incrementAndGet()
            FakeReader(entriesFor(it))
        })

        vm.loadArchiveIfNeeded("/tmp/a.cbz")
        vm.loadArchiveIfNeeded("/tmp/a.cbz")
        vm.awaitImage()
        vm.loadArchiveIfNeeded("/tmp/a.cbz")
        assertFalse(vm.uiState.value.isLoading)

        assertEquals(1, createCalls.get())
        vm.close()
    }

    @Test
    fun backAndForwardRepeatTheRandomSequenceAlsoAfterARestart() = runBlocking {
        val persistence = InMemoryPersistence()
        val vm = createViewModel(persistence = persistence)
        vm.loadArchiveIfNeeded("/tmp/a.cbz")
        vm.awaitImage()
        vm.setDisplayMode(ViewerDisplayMode.RANDOM)
        assertFalse(vm.uiState.value.canGoBack)

        val shown = mutableListOf(vm.uiState.value.currentIndex)
        repeat(9) {
            vm.showNextImage()
            shown += vm.uiState.value.currentIndex
        }
        assertEquals((0..3).toList(), shown.take(4).sorted())
        repeat(3) { vm.showPreviousImage() }
        assertEquals(shown[6], vm.uiState.value.currentIndex)
        vm.close()

        val restarted = createViewModel(persistence = persistence)
        restarted.awaitImage()
        assertEquals(shown[6], restarted.uiState.value.currentIndex)
        restarted.showNextImage()
        assertEquals(shown[7], restarted.uiState.value.currentIndex)
        for (index in shown.take(7).reversed()) {
            restarted.showPreviousImage()
            assertEquals(index, restarted.uiState.value.currentIndex)
        }
        assertFalse(restarted.uiState.value.canGoBack)
        restarted.close()
    }

    @Test
    fun backAndForwardDoNothingWhilePlaying() = runBlocking {
        val vm = createViewModel()
        vm.loadArchiveIfNeeded("/tmp/a.cbz")
        vm.awaitImage()
        vm.togglePlayback()

        vm.showNextImage()
        vm.showPreviousImage()
        assertEquals(0, vm.uiState.value.currentIndex)

        vm.togglePlayback()
        vm.showPreviousImage()
        assertEquals(3, vm.uiState.value.currentIndex)
        vm.close()
    }

    @Test
    fun restoreUsesPersistenceAdapter() = runBlocking {
        val persistence = InMemoryPersistence(
            ViewerPersistedState(
                archivePath = "/tmp/a.cbz",
                currentIndex = 2,
                isPlaying = false,
                autoplayOnLoad = true,
                slideshowIntervalMs = 90_000L,
                displayMode = ViewerDisplayMode.SEQUENTIAL
            )
        )

        val vm = createViewModel(persistence = persistence)
        vm.awaitImage()

        assertEquals("/tmp/a.cbz", vm.uiState.value.archivePath)
        assertEquals(2, vm.uiState.value.currentIndex)
        assertTrue(vm.uiState.value.autoplayOnLoad)
        assertEquals(30_000L, vm.uiState.value.slideshowIntervalMs)
        assertEquals(2, persistence.value?.currentIndex)
        vm.close()
    }

    @Test
    fun autoplayStartsPlaybackWhenArchiveLoadCompletes() = runBlocking {
        val vm = createViewModel()
        vm.setAutoplayOnLoad(true)
        vm.loadArchiveIfNeeded("/tmp/a.cbz")

        vm.awaitState { it.isPlaying }
        vm.close()
    }

    @Test
    fun decodeFailureClearsPreviousBitmapAndShowsMessage() = runBlocking {
        val vm = createViewModel(
            readerFactory = { FailingOnSecondEntryReader(entriesFor("/tmp/a.cbz")) },
            decoder = RecordingDecoder()
        )

        vm.loadArchiveIfNeeded("/tmp/a.cbz")
        vm.awaitImage()

        vm.showNextImage()
        val failed = vm.awaitState { it.errorMessage != null }

        assertNull(failed.bitmap)
        assertEquals("Archive appears to be corrupt.", failed.errorMessage)
        vm.close()
    }

    @Test
    fun slideshowContinuesPastUnreadableImage() = runBlocking {
        val vm = createViewModel(readerFactory = { FailingOnSecondEntryReader(entriesFor("/tmp/a.cbz")) })
        vm.setSlideshowIntervalSeconds(1)
        vm.loadArchiveIfNeeded("/tmp/a.cbz")
        vm.awaitImage()
        vm.showNextImage()
        vm.awaitState { it.errorMessage != null }

        vm.togglePlayback()

        val next = vm.awaitState { it.currentIndex == 2 && it.bitmap != null }
        assertNull(next.errorMessage)
        vm.close()
    }

    @Test
    fun latestArchiveLoadWinsWhenPreviousLoadIsSlow() = runBlocking {
        val vm = createViewModel(
            readerFactory = { path -> DelayedByPathReader(entriesFor(path), delayMsFor(path)) }
        )

        vm.loadArchiveIfNeeded("/tmp/slow.cbz")
        Thread.sleep(20)
        vm.loadArchiveIfNeeded("/tmp/fast.cbz")
        vm.awaitImage()
        // Outlast the slow listing so a late result would be visible.
        Thread.sleep(200)

        assertEquals("/tmp/fast.cbz", vm.uiState.value.archivePath)
        assertEquals("/tmp/fast.cbz", vm.uiState.value.currentEntry?.archivePath.toString())
        vm.close()
    }

    @Test
    fun latestPageDecodeWinsWhenUserSkipsQuickly() = runBlocking {
        val decoder = DelayedByMarkerDecoder(firstDelayMs = 120L, secondDelayMs = 10L)
        val vm = createViewModel(
            readerFactory = { MarkerStreamReader(entriesFor("/tmp/a.cbz")) },
            decoder = decoder
        )

        vm.loadArchiveIfNeeded("/tmp/a.cbz")
        withTimeout(TIMEOUT_MS) { decoder.firstDecodeStarted.await() }
        vm.showNextImage()
        vm.awaitImage()
        // The first decode cannot be interrupted; let it finish and check it is discarded.
        withTimeout(TIMEOUT_MS) { decoder.firstDecodeFinished.await() }
        Thread.sleep(50)

        assertEquals(1, vm.uiState.value.currentIndex)
        assertEquals(DelayedByMarkerDecoder.widthFor(marker = 1), vm.uiState.value.bitmap?.width)
        val skipped = decoder.decoded.first { it.width == DelayedByMarkerDecoder.widthFor(marker = 0) }
        assertTrue("Skipped image should be released", skipped.asSkiaBitmap().isClosed)
        vm.close()
    }

    @Test
    fun bitmapIsReleasedWhenReplacedAndOnClose() = runBlocking {
        val vm = createViewModel()
        vm.loadArchiveIfNeeded("/tmp/a.cbz")
        val first = checkNotNull(vm.awaitImage().bitmap)
        val imageOnScreen = checkNotNull(first.toSkiaImage())

        vm.showNextImage()
        val second = checkNotNull(vm.awaitState { it.bitmap !== first }.bitmap)

        awaitReleased(first)
        assertNull(first.toSkiaImage())
        assertFalse("The UI keeps its own image until it closes it", imageOnScreen.isClosed)
        assertFalse(second.asSkiaBitmap().isClosed)
        imageOnScreen.close()

        vm.close()
        awaitReleased(second)
    }

    @Test
    fun savesTheFileOfTheImageOnScreen() = runBlocking {
        val decoder = DelayedByMarkerDecoder(firstDelayMs = 0, secondDelayMs = 300)
        val vm = createViewModel(decoder = decoder)
        val target = Files.createTempDirectory("save").resolve("saved.jpg")
        vm.loadArchiveIfNeeded("/tmp/a.cbz")
        vm.awaitImage()

        // The next image is loading, but the first one is still on screen.
        vm.showNextImage()
        val state = vm.uiState.value
        assertEquals(1, state.currentIndex)
        vm.saveImage(state.displayedEntry!!, target)
        vm.awaitState { it.saveMessage == "Saved saved.jpg" }

        assertArrayEquals(byteArrayOf(0), Files.readAllBytes(target))
        vm.awaitState { it.displayedEntry?.index == 1 }
        vm.close()
    }

    @Test
    fun failedSaveIsReportedUntilTheNextImage() = runBlocking {
        val vm = createViewModel()
        vm.loadArchiveIfNeeded("/tmp/a.cbz")
        val entry = vm.awaitImage().displayedEntry!!

        vm.saveImage(entry, Files.createTempDirectory("save").resolve("missing/saved.jpg"))
        vm.awaitState { it.saveMessage == "Unable to save saved.jpg" }

        vm.showNextImage()
        assertNull(vm.uiState.value.saveMessage)
        vm.close()
    }

    private suspend fun awaitReleased(bitmap: ImageBitmap) = withTimeout(TIMEOUT_MS) {
        while (!bitmap.asSkiaBitmap().isClosed) delay(5)
    }

    private suspend fun ViewerViewModel.awaitState(predicate: (ViewerUiState) -> Boolean): ViewerUiState =
        withTimeout(TIMEOUT_MS) { uiState.first(predicate) }

    private suspend fun ViewerViewModel.awaitImage(): ViewerUiState = awaitState { it.bitmap != null }

    private fun createViewModel(
        persistence: ViewerPersistence = InMemoryPersistence(),
        readerFactory: (String) -> ArchiveReader = { FakeReader(entriesFor(it)) },
        decoder: ArchiveImageDecoder = RecordingDecoder()
    ): ViewerViewModel {
        return ViewerViewModel(
            persistence = persistence,
            readerFactory = readerFactory,
            imageDecoder = decoder,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        )
    }

    private fun entriesFor(path: String): List<ArchiveEntryRef> {
        return List(4) { idx ->
            ArchiveEntryRef(Path.of(path), "image_$idx.jpg", 0, 0, idx)
        }
    }

    private fun delayMsFor(path: String): Long = if (path.contains("slow")) 150L else 0L

    private class InMemoryPersistence(
        initial: ViewerPersistedState? = null
    ) : ViewerPersistence {
        var value: ViewerPersistedState? = initial

        override fun load(): ViewerPersistedState? = value

        override fun save(state: ViewerPersistedState) {
            value = state
        }
    }

    private class FakeReader(
        private val entries: List<ArchiveEntryRef>
    ) : ArchiveReader {
        override fun listImageEntries(): List<ArchiveEntryRef> = entries

        override fun openEntryStream(entry: ArchiveEntryRef) = ByteArrayInputStream(byteArrayOf(entry.index.toByte()))

        override fun close() = Unit
    }

    private class FailingOnSecondEntryReader(
        private val entries: List<ArchiveEntryRef>
    ) : ArchiveReader {
        override fun listImageEntries(): List<ArchiveEntryRef> = entries

        override fun openEntryStream(entry: ArchiveEntryRef): ByteArrayInputStream {
            if (entry.index == 1) throw IOException("corrupt")
            return ByteArrayInputStream(byteArrayOf(entry.index.toByte()))
        }

        override fun close() = Unit
    }

    private class DelayedByPathReader(
        private val entries: List<ArchiveEntryRef>,
        private val listingDelayMs: Long
    ) : ArchiveReader {
        override fun listImageEntries(): List<ArchiveEntryRef> {
            if (listingDelayMs > 0) Thread.sleep(listingDelayMs)
            return entries
        }

        override fun openEntryStream(entry: ArchiveEntryRef) = ByteArrayInputStream(byteArrayOf(entry.index.toByte()))

        override fun close() = Unit
    }

    private class MarkerStreamReader(
        private val entries: List<ArchiveEntryRef>
    ) : ArchiveReader {
        override fun listImageEntries(): List<ArchiveEntryRef> = entries

        override fun openEntryStream(entry: ArchiveEntryRef): ByteArrayInputStream {
            return ByteArrayInputStream(byteArrayOf(entry.index.toByte()))
        }

        override fun close() = Unit
    }

    private class RecordingDecoder : ArchiveImageDecoder {
        override fun decode(stream: java.io.InputStream, maxDimension: Int): ImageBitmap = ImageBitmap(1, 1)
    }

    private class DelayedByMarkerDecoder(
        private val firstDelayMs: Long,
        private val secondDelayMs: Long
    ) : ArchiveImageDecoder {
        val firstDecodeStarted = CompletableDeferred<Unit>()
        val firstDecodeFinished = CompletableDeferred<Unit>()
        val decoded = CopyOnWriteArrayList<ImageBitmap>()

        override fun decode(stream: java.io.InputStream, maxDimension: Int): ImageBitmap {
            val marker = stream.read()
            if (marker == 0) {
                firstDecodeStarted.complete(Unit)
                Thread.sleep(firstDelayMs)
                firstDecodeFinished.complete(Unit)
            } else {
                Thread.sleep(secondDelayMs)
            }
            return ImageBitmap(widthFor(marker), 1).also { decoded += it }
        }

        companion object {
            fun widthFor(marker: Int): Int = marker + 1
        }
    }

    private companion object {
        const val TIMEOUT_MS = 5_000L
    }
}
