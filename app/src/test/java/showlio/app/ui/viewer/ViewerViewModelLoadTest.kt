package showlio.app.ui.viewer

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import showlio.app.R
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Duration
import java.util.Random
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Loads real archives through the view model, including ones with unreadable entries. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ViewerViewModelLoadTest {

    private val application = ApplicationProvider.getApplicationContext<Application>()
    private var originalHandler: Thread.UncaughtExceptionHandler? = null
    private var uncaught: Throwable? = null

    @Before
    fun captureUncaughtExceptions() {
        // On a device these would crash the app; here the main looper runs on the test thread.
        originalHandler = Thread.currentThread().uncaughtExceptionHandler
        Thread.currentThread().setUncaughtExceptionHandler { _, throwable -> uncaught = throwable }
    }

    @After
    fun assertNothingCrashed() {
        Thread.currentThread().uncaughtExceptionHandler = originalHandler
        assertNull("Uncaught exception would have crashed the app", uncaught)
    }

    @Test
    fun `mac zip skips resource forks`() {
        val viewModel = ViewerViewModel(application, SavedStateHandle())

        viewModel.loadAndAwait(
            zip("mac.zip", "Comic/1.png" to png(), "__MACOSX/Comic/._1.png" to byteArrayOf(0, 5, 22, 7))
        )

        assertEquals(1, viewModel.uiState.value.totalCount)
        assertNotNull(viewModel.uiState.value.bitmap)
        assertNull(viewModel.uiState.value.errorMessage)
    }

    @Test
    fun `unreadable first image is reported and slideshow continues past it`() {
        val viewModel = ViewerViewModel(application, SavedStateHandle())
        viewModel.setSlideshowIntervalSeconds(1)

        viewModel.loadAndAwait(zip("bad.zip", "1.png" to "not an image".toByteArray(), "2.png" to png()))

        assertEquals(2, viewModel.uiState.value.totalCount)
        assertNull(viewModel.uiState.value.bitmap)
        assertEquals(unreadableImageMessage(), viewModel.uiState.value.errorMessage)

        viewModel.togglePlayback()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1_100))
        awaitUntil { viewModel.uiState.value.currentIndex == 1 }
        viewModel.togglePlayback()

        assertNotNull(viewModel.uiState.value.bitmap)
        assertNull(viewModel.uiState.value.errorMessage)
    }

    @Test
    fun `empty image entry is reported as unreadable`() {
        val viewModel = ViewerViewModel(application, SavedStateHandle())

        viewModel.loadAndAwait(zip("empty-entry.zip", "1.png" to ByteArray(0)))

        assertEquals(unreadableImageMessage(), viewModel.uiState.value.errorMessage)
    }

    @Test
    fun `encrypted zip is reported as unreadable`() {
        val viewModel = ViewerViewModel(application, SavedStateHandle())
        val uri = zip("encrypted.zip", "1.png" to png())
        markEncrypted(File(uri.path!!))

        viewModel.loadAndAwait(uri)

        assertEquals(unreadableImageMessage(), viewModel.uiState.value.errorMessage)
    }

    @Test
    fun `encrypted 7z is reported as password-protected`() {
        for (name in listOf("encrypted-files", "encrypted-headers")) {
            val viewModel = ViewerViewModel(application, SavedStateHandle())
            val fixture = checkNotNull(javaClass.getResource("/sevenz/$name.7z")) { "Missing fixture $name" }

            viewModel.loadAndAwait(Uri.fromFile(File(fixture.toURI())))

            assertEquals(
                name,
                application.getString(R.string.error_password_protected),
                viewModel.uiState.value.errorMessage
            )
        }
    }

    @Test
    fun `restored state keeps the current position`() {
        val uri = zip("restore.zip", *Array(5) { "$it.png" to png() })
        val savedState = SavedStateHandle(mapOf("archive_uri" to uri.toString(), "current_index" to 3))

        val viewModel = ViewerViewModel(application, savedState)
        // A second process death while still loading must not lose the position either.
        assertEquals(3, savedState.get<Int>("current_index"))
        awaitUntil { !viewModel.uiState.value.isLoading }

        assertEquals(3, viewModel.uiState.value.currentIndex)
        assertEquals(3, savedState.get<Int>("current_index"))
    }

    @Test
    fun `slow image from previous archive does not replace the new archive`() {
        val slow = zip("slow.zip", "1.png" to noisePng(size = 3_000))
        val fast = zip("fast.zip", "1.png" to png())
        val viewModel = ViewerViewModel(application, SavedStateHandle())

        viewModel.loadArchiveIfNeeded(slow)
        runMainLooperFor(millis = 150)
        viewModel.loadAndAwait(fast)
        // Outlast the first decode so a late result would be visible.
        runMainLooperFor(millis = 2_000)

        assertEquals(fast, viewModel.uiState.value.archiveUri)
        assertEquals(PNG_SIZE, viewModel.uiState.value.bitmap?.width)
    }

    @Test
    fun `archive can be retried after it failed to open`() {
        val good = zip("good.zip", "1.png" to png())
        val retried = zip("retried.zip", "1.png" to png())
        File(retried.path!!).writeText("garbage")
        val viewModel = ViewerViewModel(application, SavedStateHandle())
        viewModel.loadAndAwait(good)
        viewModel.loadAndAwait(retried)
        assertNotNull(viewModel.uiState.value.errorMessage)

        zip("retried.zip", "1.png" to png(), "2.png" to png())
        viewModel.loadAndAwait(retried)

        assertEquals(2, viewModel.uiState.value.totalCount)
        assertNull(viewModel.uiState.value.errorMessage)
    }

    private fun unreadableImageMessage(): String = application.getString(R.string.error_unreadable_image)

    private fun ViewerViewModel.loadAndAwait(uri: Uri) {
        loadArchiveIfNeeded(uri)
        awaitUntil { uncaught != null || !uiState.value.isLoading }
    }

    private fun awaitUntil(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition()) {
            assertTrue("Timed out waiting for the view model", System.currentTimeMillis() < deadline)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    private fun runMainLooperFor(millis: Long) {
        val end = System.currentTimeMillis() + millis
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    private fun zip(name: String, vararg entries: Pair<String, ByteArray>): Uri {
        val file = File(application.filesDir, name)
        ZipOutputStream(file.outputStream()).use { output ->
            entries.forEach { (path, bytes) ->
                output.putNextEntry(ZipEntry(path))
                output.write(bytes)
                output.closeEntry()
            }
        }
        return Uri.fromFile(file)
    }

    /** Sets the "encrypted" general purpose flag in every local and central header. */
    private fun markEncrypted(file: File) {
        val bytes = file.readBytes()
        for (i in 0..bytes.size - 10) {
            if (bytes[i] != 'P'.code.toByte() || bytes[i + 1] != 'K'.code.toByte()) continue
            val flagOffset = when {
                bytes[i + 2].toInt() == 3 && bytes[i + 3].toInt() == 4 -> 6
                bytes[i + 2].toInt() == 1 && bytes[i + 3].toInt() == 2 -> 8
                else -> continue
            }
            bytes[i + flagOffset] = (bytes[i + flagOffset].toInt() or 1).toByte()
        }
        file.writeBytes(bytes)
    }

    private fun png(): ByteArray = Bitmap.createBitmap(PNG_SIZE, PNG_SIZE, Bitmap.Config.ARGB_8888).toPng()

    private fun noisePng(size: Int): ByteArray {
        val random = Random(1)
        val pixels = IntArray(size * size) { random.nextInt() or (0xFF shl 24) }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888).toPng()
    }

    private fun Bitmap.toPng(): ByteArray = ByteArrayOutputStream()
        .also { compress(Bitmap.CompressFormat.PNG, 100, it) }
        .toByteArray()

    private companion object {
        const val PNG_SIZE = 8
    }
}
