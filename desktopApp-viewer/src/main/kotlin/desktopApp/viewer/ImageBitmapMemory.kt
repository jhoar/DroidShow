package desktopApp.viewer

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import org.jetbrains.skia.Image as SkiaImage

// Pixels live in native memory, which the garbage collector does not see, so waiting for it to
// free them lets memory grow to several gigabytes during a slideshow.

/** Gives up this owner's pixels. An image from [toSkiaImage] stays valid until it is closed. */
internal fun ImageBitmap.release() {
    val bitmap = asSkiaBitmap()
    synchronized(bitmap) {
        if (!bitmap.isClosed) bitmap.close()
    }
}

/**
 * Returns an image sharing these pixels, to be closed by the caller, or null if the bitmap has
 * been released. That is expected when the view model moves on while the UI is still composing.
 */
fun ImageBitmap.toSkiaImage(): SkiaImage? {
    val bitmap = asSkiaBitmap()
    return synchronized(bitmap) {
        if (bitmap.isClosed) null else SkiaImage.makeFromBitmap(bitmap)
    }
}
