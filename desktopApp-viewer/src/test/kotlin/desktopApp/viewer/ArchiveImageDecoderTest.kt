package desktopApp.viewer

import androidx.compose.ui.graphics.asSkiaBitmap
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import javax.imageio.ImageIO
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchiveImageDecoderTest {

    private val decoder = DefaultArchiveImageDecoder()

    @Test
    fun smallImageKeepsItsPixels() {
        val bitmap = decoder.decode(png(3, 2) { x, y -> x * 0x400000 + y * 0x80 }, maxDimension = 100).asSkiaBitmap()

        assertEquals(3 to 2, bitmap.width to bitmap.height)
        assertEquals(0xFF800080.toInt(), bitmap.getColor(2, 1))
        assertTrue("Mutable bitmaps are copied on every draw", bitmap.isImmutable)
    }

    @Test
    fun largeImageIsAveragedDownToTheLimit() {
        val stripes = png(800, 100) { x, _ -> if (x % 4 < 2) 0x000000 else 0xFFFFFF }

        val bitmap = decoder.decode(stripes, maxDimension = 100).asSkiaBitmap()

        assertEquals(100 to 12, bitmap.width to bitmap.height)
        for (x in 10 until 90) {
            val grey = bitmap.getColor(x, 6) and 0xFF
            assertTrue("Pixel $x is $grey", grey in 0x70..0x90)
        }
    }

    @Test
    fun unsupportedDataIsAnIoError() {
        assertThrows(IOException::class.java) {
            decoder.decode(ByteArrayInputStream("not an image".toByteArray()), maxDimension = 100)
        }
    }

    private fun png(width: Int, height: Int, rgb: (Int, Int) -> Int): ByteArrayInputStream {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until height) for (x in 0 until width) image.setRGB(x, y, rgb(x, y))
        val output = ByteArrayOutputStream()
        ImageIO.write(image, "png", output)
        return ByteArrayInputStream(output.toByteArray())
    }
}
