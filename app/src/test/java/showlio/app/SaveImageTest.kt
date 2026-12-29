package showlio.app

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.os.Looper
import android.provider.MediaStore
import android.view.View
import android.webkit.MimeTypeMap
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast
import showlio.app.ui.viewer.ViewerViewModel
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.Random
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SaveImageTest {

    private val application = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun `button is hidden without an image`() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()

        assertEquals(View.GONE, activity.saveButton().visibility)
    }

    @Test
    fun `saves the original file to Download`() {
        val downloads = Robolectric.setupContentProvider(FakeDownloads::class.java, MediaStore.AUTHORITY)
        shadowOf(MimeTypeMap.getSingleton()).addExtensionMimeTypeMapping("png", "image/png")
        // Larger than the screen, so the bitmap on screen is not the original.
        val image = noisePng(1_500)
        val activity = openArchive("Comic/page 1.png" to image)

        activity.saveButton().performClick()
        awaitToast(activity.getString(R.string.image_saved, "page 1.png"))

        val file = downloads.files.values.single()
        assertArrayEquals(image, file.content.toByteArray())
        assertEquals("Download/Showlio", file.values.getAsString(MediaStore.MediaColumns.RELATIVE_PATH))
        assertEquals("image/png", file.values.getAsString(MediaStore.MediaColumns.MIME_TYPE))
        assertEquals(0, file.values.getAsInteger(MediaStore.MediaColumns.IS_PENDING))
    }

    @Test
    fun `failed save is reported and leaves no file`() {
        val downloads = Robolectric.setupContentProvider(FakeDownloads::class.java, MediaStore.AUTHORITY)
        downloads.isFull = true
        val activity = openArchive("1.png" to noisePng(8))

        activity.saveButton().performClick()
        awaitToast(activity.getString(R.string.error_save_image))

        assertTrue(downloads.files.isEmpty())
    }

    @Test
    fun `name that can not be used is replaced`() {
        val downloads = Robolectric.setupContentProvider(FakeDownloads::class.java, MediaStore.AUTHORITY)
        downloads.rejectedName = "1.png"
        val activity = openArchive("1.png" to noisePng(8))

        activity.saveButton().performClick()
        awaitUntil { downloads.files.values.any { it.values.getAsInteger(MediaStore.MediaColumns.IS_PENDING) == 0 } }

        val name = downloads.files.values.single().values.getAsString(MediaStore.MediaColumns.DISPLAY_NAME)
        assertTrue(name, name.matches(Regex("1-\\d+\\.png")))
    }

    @Test
    @Config(sdk = [28])
    fun `Android 9 asks for permission and keeps existing files`() {
        val image = noisePng(8)
        val folder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Showlio")
        val activity = openArchive("1.png" to image)

        activity.saveButton().performClick()
        val request = shadowOf(activity).lastRequestedPermission
        assertArrayEquals(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), request.requestedPermissions)
        assertNull(folder.list())

        shadowOf(application).grantPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        activity.onRequestPermissionsResult(
            request.requestCode, request.requestedPermissions, intArrayOf(PackageManager.PERMISSION_GRANTED)
        )
        awaitToast(activity.getString(R.string.image_saved, "1.png"))
        activity.saveButton().performClick()
        awaitToast(activity.getString(R.string.image_saved, "1 (1).png"))

        assertArrayEquals(image, File(folder, "1.png").readBytes())
        assertArrayEquals(image, File(folder, "1 (1).png").readBytes())
    }

    @Test
    @Config(sdk = [28])
    fun `Android 9 reports a denied permission`() {
        val activity = openArchive("1.png" to noisePng(8))

        activity.saveButton().performClick()
        val request = shadowOf(activity).lastRequestedPermission
        activity.onRequestPermissionsResult(
            request.requestCode, request.requestedPermissions, intArrayOf(PackageManager.PERMISSION_DENIED)
        )

        awaitToast(activity.getString(R.string.error_save_permission_required))
    }

    private fun openArchive(vararg entries: Pair<String, ByteArray>): MainActivity {
        val file = File(application.filesDir, "comic.zip")
        ZipOutputStream(file.outputStream()).use { output ->
            entries.forEach { (path, bytes) ->
                output.putNextEntry(ZipEntry(path))
                output.write(bytes)
                output.closeEntry()
            }
        }
        val activity = Robolectric.buildActivity(MainActivity::class.java, Intent()).setup().get()
        val viewModel = ViewModelProvider(activity)[ViewerViewModel::class.java]
        viewModel.loadArchiveIfNeeded(Uri.fromFile(file))
        awaitUntil { viewModel.uiState.value.bitmap != null && activity.saveButton().visibility == View.VISIBLE }
        return activity
    }

    private fun MainActivity.saveButton(): View = findViewById(R.id.saveImageButton)

    private fun awaitToast(text: String) = awaitUntil { ShadowToast.getTextOfLatestToast() == text }

    private fun awaitUntil(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition()) {
            assertTrue("Timed out", System.currentTimeMillis() < deadline)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    private fun noisePng(size: Int): ByteArray {
        val random = Random(1)
        val pixels = IntArray(size * size) { random.nextInt() or (0xFF shl 24) }
        return ByteArrayOutputStream().also {
            Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
    }

    /** Stands in for the system's list of downloaded files. */
    class FakeDownloads : ContentProvider() {
        class Download(val values: ContentValues, val content: ByteArrayOutputStream = ByteArrayOutputStream())

        val files = ConcurrentHashMap<Long, Download>()
        var isFull = false
        var rejectedName: String? = null

        override fun onCreate() = true

        override fun insert(uri: Uri, values: ContentValues?): Uri? {
            assertEquals(MediaStore.Downloads.EXTERNAL_CONTENT_URI, uri)
            if (values!!.getAsString(MediaStore.MediaColumns.DISPLAY_NAME) == rejectedName) return null
            val id = files.size + 1L
            val download = Download(ContentValues(values))
            files[id] = download
            return ContentUris.withAppendedId(uri, id).also { newUri ->
                shadowOf(context!!.contentResolver).registerOutputStreamSupplier(newUri) {
                    if (isFull) FullStream() else download.content
                }
            }
        }

        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?): Int {
            file(uri).values.putAll(values)
            return 1
        }

        override fun delete(uri: Uri, selection: String?, args: Array<String>?): Int {
            files.remove(ContentUris.parseId(uri))
            return 1
        }

        override fun query(
            uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, sortOrder: String?
        ): Cursor = MatrixCursor(projection).apply {
            addRow(projection!!.map { file(uri).values.getAsString(it) })
        }

        override fun getType(uri: Uri): String? = null

        private class FullStream : OutputStream() {
            override fun write(b: Int) = throw IOException("No space left")
        }

        private fun file(uri: Uri) = files.getValue(ContentUris.parseId(uri))
    }
}
