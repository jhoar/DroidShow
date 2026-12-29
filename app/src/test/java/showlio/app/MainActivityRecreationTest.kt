package showlio.app

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import showlio.app.ui.viewer.ViewerViewModel

@RunWith(RobolectricTestRunner::class)
class MainActivityRecreationTest {

    private val launched = Uri.parse("content://provider/launched.zip")
    private val picked = Uri.parse("content://provider/picked.zip")

    @Test
    fun `launch intent is loaded on first creation`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java, viewIntent(launched)).setup()

        assertEquals(launched, controller.get().currentArchive())
    }

    @Test
    fun `recreation keeps archive opened after launch`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java, viewIntent(launched)).setup()
        ViewModelProvider(controller.get())[ViewerViewModel::class.java].loadArchiveIfNeeded(picked)

        controller.recreate()

        assertEquals(picked, controller.get().currentArchive())
    }

    @Test
    @Config(sdk = [32])
    fun `recreation keeps archive waiting for storage permission`() {
        // file:// needs READ_EXTERNAL_STORAGE up to API 32, so the archive is not loaded yet.
        val file = Uri.parse("file:///sdcard/comic.zip")
        val firstState = Bundle()
        Robolectric.buildActivity(MainActivity::class.java, viewIntent(file)).setup().saveInstanceState(firstState)

        val recreated = Robolectric.buildActivity(MainActivity::class.java, viewIntent(file)).setup(firstState)
        val secondState = Bundle()
        recreated.saveInstanceState(secondState)

        assertNull(recreated.get().currentArchive())
        assertEquals(file.toString(), secondState.getString("pending_archive_uri"))
    }

    private fun MainActivity.currentArchive(): Uri? =
        ViewModelProvider(this)[ViewerViewModel::class.java].uiState.value.archiveUri

    private fun viewIntent(uri: Uri): Intent =
        Intent(Intent.ACTION_VIEW, uri, ApplicationProvider.getApplicationContext<Application>(), MainActivity::class.java)
}
