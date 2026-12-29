package showlio.app.ui.viewer

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.Build
import androidx.annotation.RequiresApi
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Decodes images no larger than the screen can show. Images are always fitted to the screen, so
 * the extra pixels of a large scan would only cost memory, and Android refuses to draw bitmaps
 * beyond a certain size.
 */
internal class ScreenBitmapDecoder(private val screenWidth: Int, private val screenHeight: Int) {

    fun decode(encodedBytes: ByteArray): Bitmap? = when {
        encodedBytes.isEmpty() -> null
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.P -> decodeScaled(encodedBytes)
        else -> decodeSampled(encodedBytes)
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun decodeScaled(encodedBytes: ByteArray): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(encodedBytes))) { decoder, info, _ ->
            val scale = scaleToScreen(info.size.width, info.size.height)
            if (scale < 1.0) {
                decoder.setTargetSize(scaled(info.size.width, scale), scaled(info.size.height, scale))
            }
        }

    /** Android 8 can only shrink by powers of two, so the result may be up to twice as large. */
    fun decodeSampled(encodedBytes: ByteArray): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(encodedBytes, 0, encodedBytes.size, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) return null

        options.inJustDecodeBounds = false
        options.inSampleSize =
            Integer.highestOneBit((1.0 / scaleToScreen(options.outWidth, options.outHeight)).toInt())
        return BitmapFactory.decodeByteArray(encodedBytes, 0, encodedBytes.size, options)
    }

    /** Fits the orientation that shows the image larger, so rotating the device keeps it sharp. */
    fun scaleToScreen(width: Int, height: Int): Double {
        if (screenWidth <= 0 || screenHeight <= 0) return 1.0
        val portrait = min(screenWidth.toDouble() / width, screenHeight.toDouble() / height)
        val landscape = min(screenHeight.toDouble() / width, screenWidth.toDouble() / height)
        return min(1.0, max(portrait, landscape))
    }

    private fun scaled(length: Int, scale: Double): Int = (length * scale).roundToInt().coerceAtLeast(1)
}
