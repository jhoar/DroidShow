package desktopApp.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.painter.Painter
import desktopApp.viewer.SMOOTH_DOWNSCALING
import desktopApp.viewer.toSkiaImage
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.Rect

@Composable
internal fun rememberArchiveImagePainter(bitmap: ImageBitmap): Painter =
    remember(bitmap) { ArchiveImagePainter(bitmap.toSkiaImage()) }

/**
 * Draws one Skia image and closes it when it leaves the composition. Compose's own bitmap painter
 * makes a new image on every draw and leaves it, and its pixels, to the garbage collector.
 */
private class ArchiveImagePainter(private val image: SkiaImage?) : Painter(), RememberObserver {

    override val intrinsicSize: Size =
        image?.let { Size(it.width.toFloat(), it.height.toFloat()) } ?: Size.Unspecified

    override fun DrawScope.onDraw() {
        val source = image?.takeUnless { it.isClosed } ?: return
        drawIntoCanvas { canvas ->
            canvas.nativeCanvas.drawImageRect(
                source,
                Rect.makeWH(source.width.toFloat(), source.height.toFloat()),
                Rect.makeWH(size.width, size.height),
                SMOOTH_DOWNSCALING,
                null,
                true
            )
        }
    }

    override fun onRemembered() = Unit

    override fun onForgotten() = close()

    override fun onAbandoned() = close()

    private fun close() {
        image?.close()
    }
}
