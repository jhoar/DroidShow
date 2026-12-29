package showlio.app.ui.viewer

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.annotation.RequiresApi
import java.io.File
import java.io.IOException
import java.util.Locale

/** Copies image files to the public Download/Showlio folder. Existing files are never replaced. */
internal class ImageExporter(private val context: Context) {

    /** Returns the name of the new file, which differs from [fileName] if that is already taken. */
    fun export(fileName: String, content: ByteArray): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            exportToMediaStore(fileName, content)
        } else {
            exportToFile(fileName, content)
        }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun exportToMediaStore(fileName: String, content: ByteArray): String {
        val resolver = context.contentResolver
        // Android numbers files with the same name, but gives up after a few dozen.
        val uri = resolver.insertDownload(fileName)
            ?: resolver.insertDownload(fileName.withSuffix("-${System.currentTimeMillis()}"))
            ?: throw IOException("Unable to create $fileName")
        try {
            val output = resolver.openOutputStream(uri) ?: throw IOException("Unable to write $fileName")
            output.use { it.write(content) }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (throwable: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw throwable
        }
        return resolver.displayName(uri) ?: fileName
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun ContentResolver.insertDownload(fileName: String): Uri? {
        val extension = fileName.substringAfterLast('.').lowercase(Locale.US)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            // Android changes the extension of a file if it does not belong to the type.
            put(
                MediaStore.MediaColumns.MIME_TYPE,
                MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "application/octet-stream"
            )
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$FOLDER_NAME")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        return runCatching { insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) }.getOrNull()
    }

    private fun ContentResolver.displayName(uri: Uri): String? = runCatching {
        query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()

    @Suppress("DEPRECATION") // The replacement is MediaStore.Downloads, which Android 9 does not have.
    private fun exportToFile(fileName: String, content: ByteArray): String {
        val folder = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            FOLDER_NAME
        )
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Unable to create $folder")

        val file = generateSequence(0) { it + 1 }
            .map { File(folder, if (it == 0) fileName else fileName.withSuffix(" ($it)")) }
            .first { it.createNewFile() }
        try {
            file.writeBytes(content)
        } catch (throwable: Throwable) {
            file.delete()
            throw throwable
        }
        // Makes the file visible to other apps and over USB.
        MediaScannerConnection.scanFile(context, arrayOf(file.path), null, null)
        return file.name
    }

    private fun String.withSuffix(suffix: String): String =
        "${substringBeforeLast('.')}$suffix.${substringAfterLast('.')}"

    private companion object {
        const val FOLDER_NAME = "Showlio"
    }
}
