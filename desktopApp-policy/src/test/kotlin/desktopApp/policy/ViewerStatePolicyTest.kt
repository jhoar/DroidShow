package desktopApp.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewerStatePolicyTest {

    @Test
    fun `shouldStartArchiveLoad returns false for null or blank requested uri`() {
        assertFalse(
            ViewerStatePolicy.shouldStartArchiveLoad(
                requestedArchive = null,
                currentArchive = "content://archive.cbz",
                hasLoadedEntries = true,
                loadingArchive = null
            )
        )

        assertFalse(
            ViewerStatePolicy.shouldStartArchiveLoad(
                requestedArchive = "",
                currentArchive = null,
                hasLoadedEntries = false,
                loadingArchive = null
            )
        )
    }

    @Test
    fun `shouldStartArchiveLoad prevents duplicate load when same uri already loaded`() {
        assertFalse(
            ViewerStatePolicy.shouldStartArchiveLoad(
                requestedArchive = "content://archive.cbz",
                currentArchive = "content://archive.cbz",
                hasLoadedEntries = true,
                loadingArchive = null
            )
        )
    }

    @Test
    fun `shouldStartArchiveLoad prevents duplicate load while same uri is in-flight`() {
        assertFalse(
            ViewerStatePolicy.shouldStartArchiveLoad(
                requestedArchive = "content://archive.cbz",
                currentArchive = "content://archive.cbz",
                hasLoadedEntries = false,
                loadingArchive = "content://archive.cbz"
            )
        )
    }

    @Test
    fun `shouldStartArchiveLoad allows first load and uri switches`() {
        assertTrue(
            ViewerStatePolicy.shouldStartArchiveLoad(
                requestedArchive = "content://archive.cbz",
                currentArchive = null,
                hasLoadedEntries = false,
                loadingArchive = null
            )
        )

        assertTrue(
            ViewerStatePolicy.shouldStartArchiveLoad(
                requestedArchive = "content://new.cbz",
                currentArchive = "content://old.cbz",
                hasLoadedEntries = true,
                loadingArchive = null
            )
        )
    }

    @Test
    fun `shouldStopPlaybackForNewArchive only stops when playback is active and uri changes`() {
        assertFalse(
            ViewerStatePolicy.shouldStopPlaybackForNewArchive(
                requestedArchive = "content://new.cbz",
                currentArchive = "content://old.cbz",
                isPlaying = false
            )
        )

        assertFalse(
            ViewerStatePolicy.shouldStopPlaybackForNewArchive(
                requestedArchive = "content://same.cbz",
                currentArchive = "content://same.cbz",
                isPlaying = true
            )
        )

        assertTrue(
            ViewerStatePolicy.shouldStopPlaybackForNewArchive(
                requestedArchive = "content://new.cbz",
                currentArchive = "content://old.cbz",
                isPlaying = true
            )
        )
    }

    @Test
    fun `initialIndexForLoad keeps current index across restore and resets for new archive`() {
        assertEquals(0, ViewerStatePolicy.initialIndexForLoad(resetPosition = true, savedIndex = 7))
        assertEquals(7, ViewerStatePolicy.initialIndexForLoad(resetPosition = false, savedIndex = 7))
    }

    @Test
    fun `canStep only while paused with several images`() {
        assertTrue(ViewerStatePolicy.canStep(totalCount = 2, isLoading = false, isPlaying = false))
        assertFalse(ViewerStatePolicy.canStep(totalCount = 2, isLoading = false, isPlaying = true))
        assertFalse(ViewerStatePolicy.canStep(totalCount = 2, isLoading = true, isPlaying = false))
        assertFalse(ViewerStatePolicy.canStep(totalCount = 1, isLoading = false, isPlaying = false))
    }

    @Test
    fun `clampIndex keeps index within entry bounds`() {
        assertEquals(0, ViewerStatePolicy.clampIndex(index = -3, lastIndex = 5))
        assertEquals(3, ViewerStatePolicy.clampIndex(index = 3, lastIndex = 5))
        assertEquals(5, ViewerStatePolicy.clampIndex(index = 9, lastIndex = 5))
    }
}
