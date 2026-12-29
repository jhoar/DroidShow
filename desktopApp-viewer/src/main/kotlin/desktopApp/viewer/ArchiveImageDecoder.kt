package desktopApp.viewer

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.IOException
import java.io.InputStream
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Color
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode

interface ArchiveImageDecoder {
    fun decode(stream: InputStream, maxDimension: Int): ImageBitmap
}

class DefaultArchiveImageDecoder : ArchiveImageDecoder {
    override fun decode(stream: InputStream, maxDimension: Int): ImageBitmap {
        val bytes = stream.readBytes()
        val image = try {
            SkiaImage.makeFromEncoded(bytes)
        } catch (e: Exception) {
            throw IOException("Unsupported image format", e)
        }
        return image.use { toBitmap(it, maxDimension).asImageBitmap() }
    }

    private fun toBitmap(image: SkiaImage, maxDimension: Int): Bitmap {
        val (targetW, targetH) = computeTargetSize(image.width, image.height, maxDimension)
        val bitmap = Bitmap()
        try {
            bitmap.allocN32Pixels(targetW, targetH)
            if (targetW == image.width && targetH == image.height) {
                image.readPixels(bitmap)
            } else {
                bitmap.erase(Color.TRANSPARENT)
                Canvas(bitmap).use { canvas ->
                    canvas.drawImageRect(
                        image,
                        Rect.makeWH(image.width.toFloat(), image.height.toFloat()),
                        Rect.makeWH(targetW.toFloat(), targetH.toFloat()),
                        SMOOTH_DOWNSCALING,
                        null,
                        true
                    )
                }
            }
            // Images made from an immutable bitmap share its pixels instead of copying them.
            bitmap.setImmutable()
            return bitmap
        } catch (e: Throwable) {
            bitmap.close()
            throw e
        }
    }

    private fun computeTargetSize(width: Int, height: Int, maxDimension: Int): Pair<Int, Int> {
        if (maxDimension <= 0 || maxOf(width, height) <= maxDimension) return Pair(width, height)
        val scale = maxDimension.toDouble() / maxOf(width, height)
        return Pair((width * scale).toInt().coerceAtLeast(1), (height * scale).toInt().coerceAtLeast(1))
    }
}

/** Averages source pixels when shrinking, so that fine lines do not break up. */
val SMOOTH_DOWNSCALING: SamplingMode = FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR)
