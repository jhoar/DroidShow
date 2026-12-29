package showlio.app.ui.viewer

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import android.view.View
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import desktopApp.policy.ViewerDisplayMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import showlio.app.MainActivity
import showlio.app.R
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Duration
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ViewerSlideshowTest {

    private val application = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun `settings survive a new process`() {
        val first = ViewerViewModel(application, SavedStateHandle())
        first.setSlideshowIntervalSeconds(12)
        first.setDisplayMode(ViewerDisplayMode.RANDOM)
        first.setAutoplayOnLoad(true)

        val second = ViewerViewModel(application, SavedStateHandle())

        assertEquals(12_000L, second.uiState.value.slideshowIntervalMs)
        assertEquals(ViewerDisplayMode.RANDOM, second.uiState.value.displayMode)
        assertTrue(second.uiState.value.autoplayOnLoad)
    }

    @Test
    fun `slideshow waits while suspended and continues afterwards`() {
        val viewModel = playingViewModel(imageCount = 3)

        viewModel.setSlideshowSuspended(true)
        giveSlideshowTimeToAdvance()
        assertEquals(0, viewModel.uiState.value.currentIndex)
        assertTrue(viewModel.uiState.value.isPlaying)

        viewModel.setSlideshowSuspended(false)
        advanceTime(seconds = 1)
        awaitUntil { viewModel.uiState.value.currentIndex == 1 }
        viewModel.togglePlayback()
    }

    @Test
    fun `autoplay does not start while suspended`() {
        val viewModel = ViewerViewModel(application, SavedStateHandle())
        viewModel.setSlideshowIntervalSeconds(1)
        viewModel.setAutoplayOnLoad(true)
        viewModel.setSlideshowSuspended(true)

        viewModel.loadArchiveIfNeeded(archive(imageCount = 3))
        awaitUntil { viewModel.uiState.value.isPlaying }
        giveSlideshowTimeToAdvance()

        assertEquals(0, viewModel.uiState.value.currentIndex)
    }

    @Test
    fun `random order skips no image when suspended while the next one loads`() {
        val imageCount = 5
        val viewModel = playingViewModel(imageCount)
        viewModel.setDisplayMode(ViewerDisplayMode.RANDOM)
        val shown = mutableListOf(viewModel.uiState.value.currentIndex)

        while (shown.size < imageCount) {
            // The next image is now being decoded in the background; interrupt it.
            advanceTime(seconds = 1)
            viewModel.setSlideshowSuspended(true)
            viewModel.setSlideshowSuspended(false)
            if (viewModel.uiState.value.currentIndex == shown.last()) {
                advanceTime(seconds = 1)
                awaitUntil { viewModel.uiState.value.currentIndex != shown.last() }
            }
            shown += viewModel.uiState.value.currentIndex
        }

        assertEquals((0 until imageCount).toList(), shown.sorted())
        viewModel.togglePlayback()
    }

    @Test
    fun `activity keeps the screen on only while playing and suspends in background`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val viewModel = ViewModelProvider(controller.get())[ViewerViewModel::class.java]
        val root = (controller.get().findViewById<View>(R.id.imageView).parent as View)
        viewModel.setSlideshowIntervalSeconds(1)
        viewModel.loadArchiveIfNeeded(archive(imageCount = 3))
        awaitUntil { viewModel.uiState.value.totalCount == 3 }
        assertFalse(root.keepScreenOn)

        viewModel.togglePlayback()
        awaitUntil { root.keepScreenOn }

        controller.pause().stop()
        giveSlideshowTimeToAdvance()
        assertEquals(0, viewModel.uiState.value.currentIndex)

        controller.start().resume()
        advanceTime(seconds = 1)
        awaitUntil { viewModel.uiState.value.currentIndex == 1 }

        viewModel.togglePlayback()
        awaitUntil { !root.keepScreenOn }
    }

    private fun playingViewModel(imageCount: Int): ViewerViewModel {
        val viewModel = ViewerViewModel(application, SavedStateHandle())
        viewModel.setSlideshowIntervalSeconds(1)
        viewModel.loadArchiveIfNeeded(archive(imageCount))
        awaitUntil { !viewModel.uiState.value.isLoading }
        viewModel.togglePlayback()
        return viewModel
    }

    private fun advanceTime(seconds: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds))

    /** Several intervals, with real time in between for images decoded in the background to arrive. */
    private fun giveSlideshowTimeToAdvance() = repeat(4) {
        advanceTime(seconds = 1)
        Thread.sleep(50)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun awaitUntil(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition()) {
            assertTrue("Timed out waiting", System.currentTimeMillis() < deadline)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    private fun archive(imageCount: Int): Uri {
        val png = ByteArrayOutputStream()
            .also { Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }
            .toByteArray()
        val file = File(application.filesDir, "slideshow.zip")
        ZipOutputStream(file.outputStream()).use { output ->
            repeat(imageCount) { index ->
                output.putNextEntry(ZipEntry("$index.png"))
                output.write(png)
                output.closeEntry()
            }
        }
        return Uri.fromFile(file)
    }
}
