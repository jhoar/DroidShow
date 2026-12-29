package showlio.app.ui.viewer

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenBitmapDecoderTest {

    private val decoder = ScreenBitmapDecoder(screenWidth = 100, screenHeight = 200)

    @Test
    fun `large images are reduced to what the screen shows in its better orientation`() {
        assertEquals(100 to 150, decodedSize(400, 600))
        assertEquals(200 to 100, decodedSize(800, 400))
        assertEquals("fits the long side of a strip", 20 to 200, decodedSize(80, 800))
    }

    @Test
    fun `images that fit are left alone`() {
        assertEquals(100 to 200, decodedSize(100, 200))
        assertEquals(50 to 60, decodedSize(50, 60))
    }

    @Test
    fun `Android 8 decoding never goes below the screen size`() {
        fun size(width: Int, height: Int) = decoder.decodeSampled(png(width, height)).let { it?.width to it?.height }

        assertEquals(100 to 150, size(400, 600))
        assertEquals("three times too large is halved", 150 to 225, size(300, 450))
        assertEquals(50 to 60, size(50, 60))
    }

    @Test
    fun `unreadable data`() {
        assertNull(decoder.decode(ByteArray(0)))
        assertNull(decoder.decodeSampled("not an image".toByteArray()))
    }

    @Test
    @Config(qualifiers = "w320dp-h480dp-mdpi")
    fun `viewer shows large images at screen size`() {
        val application = ApplicationProvider.getApplicationContext<Application>()
        val file = File(application.filesDir, "large.zip")
        ZipOutputStream(file.outputStream()).use { output ->
            output.putNextEntry(ZipEntry("1.png"))
            output.write(png(1600, 2400))
            output.closeEntry()
        }

        val viewModel = ViewerViewModel(application, SavedStateHandle())
        viewModel.loadArchiveIfNeeded(Uri.fromFile(file))
        val deadline = System.currentTimeMillis() + 10_000
        while (viewModel.uiState.value.isLoading) {
            assertTrue("Timed out waiting", System.currentTimeMillis() < deadline)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }

        assertEquals(320 to 480, viewModel.uiState.value.bitmap?.let { it.width to it.height })
    }

    private fun decodedSize(width: Int, height: Int): Pair<Int, Int>? =
        decoder.decode(png(width, height))?.let { it.width to it.height }

    private fun png(width: Int, height: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }
}
