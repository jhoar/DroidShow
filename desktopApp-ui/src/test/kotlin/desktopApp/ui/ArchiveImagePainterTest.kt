package desktopApp.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.layout.ContentScale
import org.jetbrains.skia.Bitmap
import org.junit.Assert.assertEquals
import org.junit.Test

class ArchiveImagePainterTest {

    private var shown by mutableStateOf(bitmap(RED))

    @Test
    fun `keeps drawing a released bitmap until the next one replaces it`() {
        val scene = ImageComposeScene(width = 40, height = 40) {
            Image(rememberArchiveImagePainter(shown), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
        try {
            assertEquals(RED, scene.centerColor())

            // The view model releases a bitmap as soon as it moves on, before the UI catches up.
            val next = bitmap(BLUE)
            shown.asSkiaBitmap().close()
            assertEquals(RED, scene.centerColor())

            shown = next
            assertEquals(BLUE, scene.centerColor())
        } finally {
            scene.close()
        }
    }

    @Test
    fun `draws nothing for a bitmap released before it was composed`() {
        shown.asSkiaBitmap().close()
        val scene = ImageComposeScene(width = 40, height = 40) {
            Image(rememberArchiveImagePainter(shown), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
        try {
            assertEquals(0, scene.centerColor())
        } finally {
            scene.close()
        }
    }

    private fun ImageComposeScene.centerColor(): Int = render().use { frame ->
        Bitmap().use { pixels ->
            pixels.allocN32Pixels(frame.width, frame.height)
            frame.readPixels(pixels)
            pixels.getColor(frame.width / 2, frame.height / 2)
        }
    }

    private fun bitmap(color: Int): ImageBitmap = Bitmap().apply {
        allocN32Pixels(10, 10)
        erase(color)
        setImmutable()
    }.asComposeImageBitmap()

    private companion object {
        const val RED = 0xFFFF0000.toInt()
        const val BLUE = 0xFF0000FF.toInt()
    }
}
