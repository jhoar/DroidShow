package desktopApp.archive

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.file.Path

class ArchiveEntryRefTest {

    @Test
    fun `file name has no folders or forbidden characters`() {
        val expected = mapOf(
            "1.jpg" to "1.jpg",
            "Comic/Vol 1/ページ 1.jpg" to "ページ 1.jpg",
            "Comic\\Vol 1\\1.jpg" to "1.jpg",
            "../../1.jpg" to "1.jpg",
            "Comic/what?: \"1\".jpg" to "what__ _1_.jpg"
        )
        for ((path, name) in expected) {
            assertEquals(name, ArchiveEntryRef(Path.of("a.zip"), path, 0, 0, 0).fileName)
        }
    }
}
