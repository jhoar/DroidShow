package showlio.app.archive

import android.app.Application
import android.net.Uri
import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import showlio.app.R
import showlio.app.ui.viewer.ViewerViewModel
import java.io.File

/** Uses the RAR archives of the desktopApp-archive module. */
@RunWith(RobolectricTestRunner::class)
class RarArchiveReaderTest {

    private val application = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun `reads all supported RAR variants out of order`() {
        for (name in listOf("rar4", "rar4-solid", "rar5", "rar5-solid")) {
            ArchiveReaderFactory.create(application, fixture(name)).use { reader ->
                val entries = reader.listImageEntries()
                assertEquals(name, 4, entries.size)
                for (index in listOf(3, 0, 2, 1)) {
                    val content = reader.openEntryStream(entries[index]).use { it.readBytes().decodeToString() }
                    val expected = (0 until 200).joinToString(separator = "") { "page ${index + 1} line $it\n" }
                    assertTrue("$name page ${index + 1}", content == expected)
                }
            }
        }
    }

    @Test
    fun `password protected archives show their own message`() {
        val viewModel = ViewerViewModel(application, SavedStateHandle())
        for (name in listOf("rar4-encrypted-headers", "rar5-encrypted-headers", "rar5-encrypted-files")) {
            viewModel.loadArchiveIfNeeded(fixture(name))
            val deadline = System.currentTimeMillis() + 10_000
            while (viewModel.uiState.value.isLoading && System.currentTimeMillis() < deadline) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(5)
            }

            assertEquals(
                name,
                application.getString(R.string.error_password_protected),
                viewModel.uiState.value.errorMessage
            )
        }
    }

    private fun fixture(name: String): Uri =
        Uri.fromFile(File(checkNotNull(javaClass.getResource("/rar/$name.rar")) { "Missing fixture $name" }.toURI()))
}
