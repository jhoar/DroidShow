package showlio.app

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
class MainActivityIntentFiltersTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test
    fun resolvesContentArchiveWhenMimeTypeIsExplicit() {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            addCategory(Intent.CATEGORY_DEFAULT)
            setDataAndType(Uri.parse("content://provider/docs/archive.cbz"), "application/vnd.comicbook+zip")
            setPackage(context.packageName)
        }

        assertTrue(resolvesToMainActivity(intent))
    }

    @Test
    fun resolvesContentArchiveByExtensionWhenMimeTypeMissing() {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            addCategory(Intent.CATEGORY_DEFAULT)
            data = Uri.parse("content://provider/docs/archive.cbr")
            setPackage(context.packageName)
        }

        assertTrue(resolvesToMainActivity(intent))
    }

    @Test
    fun resolvesFileSchemeArchiveByExtensionFallback() {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            addCategory(Intent.CATEGORY_DEFAULT)
            data = Uri.parse("file:///sdcard/Download/archive.cbz")
            setPackage(context.packageName)
        }

        assertTrue(resolvesToMainActivity(intent))
    }


    @Test
    fun resolvesContentArchiveWhenMimeTypeIsGeneric() {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            addCategory(Intent.CATEGORY_DEFAULT)
            setDataAndType(Uri.parse("content://provider/docs/archive.rar"), "application/octet-stream")
            setPackage(context.packageName)
        }

        assertTrue(resolvesToMainActivity(intent))
    }

    @Test
    fun resolvesWildcardMimeForKnownArchiveType() {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            addCategory(Intent.CATEGORY_DEFAULT)
            setDataAndType(Uri.parse("content://provider/docs/archive.zip"), "*/*")
            setPackage(context.packageName)
        }

        // Android's intent resolution treats */* as compatible with concrete MIME filters,
        // so this still resolves via the explicit archive MIME declarations.
        assertTrue(resolvesToMainActivity(intent))
    }

    @Test
    fun doesNotResolveUnknownTypeWithUnknownExtension() {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            addCategory(Intent.CATEGORY_DEFAULT)
            setDataAndType(Uri.parse("content://provider/docs/readme.txt"), "text/plain")
            setPackage(context.packageName)
        }

        assertFalse(resolvesToMainActivity(intent))
    }

    @Test
    fun resolvesBrowsableEntry() {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            setDataAndType(Uri.parse("content://provider/docs/archive.zip"), "application/zip")
            setPackage(context.packageName)
        }

        assertTrue(resolvesToMainActivity(intent))
    }

    @Test
    fun resolvesUppercaseExtensionFallback() {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            addCategory(Intent.CATEGORY_DEFAULT)
            data = Uri.parse("content://provider/docs/archive.RAR")
            setPackage(context.packageName)
        }

        assertTrue(resolvesToMainActivity(intent))
    }

    @Test
    @Config(sdk = [30, 35])
    fun resolvesUntypedFilesOnlyByArchiveExtension() {
        val archives = listOf("a.zip", "a.cbz", "a.rar", "a.cbr", "a.7z", "a.cb7", "A.CB7", "Vol. 1.5 v2.cbz")
        val others = listOf("readme.txt", "movie.mp4", "zip", "a.zip.txt", "a.cbz2")
        for (scheme in listOf("content://provider", "file://")) {
            for (name in archives) {
                assertTrue("$scheme $name", resolvesToMainActivity(viewIntent("$scheme/docs/$name", type = null)))
            }
            for (name in others) {
                assertFalse("$scheme $name", resolvesToMainActivity(viewIntent("$scheme/docs/$name", type = null)))
            }
        }
        assertTrue(resolvesToMainActivity(Intent(Intent.ACTION_VIEW, Uri.fromFile(File("/sdcard/a.cbz")))))
    }

    @Test
    fun resolvesTypedArchives() {
        assertTrue(resolvesToMainActivity(viewIntent("content://provider/docs/1", "application/x-cb7")))
        assertTrue(resolvesToMainActivity(viewIntent("file:///sdcard/a.zip", "application/zip")))
        assertFalse(resolvesToMainActivity(viewIntent("file:///sdcard/a.jpg", "image/jpeg")))
    }

    private fun viewIntent(uri: String, type: String?) = Intent(Intent.ACTION_VIEW).apply {
        addCategory(Intent.CATEGORY_DEFAULT)
        setDataAndType(Uri.parse(uri), type)
        setPackage(context.packageName)
    }

    private fun resolvesToMainActivity(intent: Intent): Boolean {
        val matches = context.packageManager.queryIntentActivities(
            intent,
            PackageManager.MATCH_DEFAULT_ONLY
        )
        return matches.any { it.activityInfo?.name == MainActivity::class.java.name }
    }
}
