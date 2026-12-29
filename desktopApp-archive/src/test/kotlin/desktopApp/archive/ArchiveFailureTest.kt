package desktopApp.archive

import java.io.File
import java.io.IOException
import java.nio.file.AccessDeniedException
import org.apache.commons.compress.archivers.zip.UnsupportedZipFeatureException
import org.apache.commons.compress.archivers.zip.UnsupportedZipFeatureException.Feature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ArchiveFailureTest {

    @Test
    fun `classifies errors, including wrapped ones`() {
        val expected = mapOf(
            UnsupportedArchiveTypeException() to ArchiveFailure.UNSUPPORTED_TYPE,
            PasswordProtectedArchiveException() to ArchiveFailure.PASSWORD_PROTECTED,
            UnsupportedArchiveFeatureException(Exception()) to ArchiveFailure.UNSUPPORTED_FEATURE,
            SecurityException() to ArchiveFailure.ACCESS_DENIED,
            UnsupportedZipFeatureException(Feature.METHOD) to ArchiveFailure.CORRUPT,
            AccessDeniedException("a.cbz") to ArchiveFailure.ACCESS_DENIED,
            IOException() to ArchiveFailure.CORRUPT,
            IllegalStateException() to ArchiveFailure.OTHER
        )

        for ((error, failure) in expected) {
            assertEquals(failure, ArchiveFailure.of(error))
            assertEquals(failure, ArchiveFailure.of(RuntimeException(error)))
        }
    }

    @Test
    fun `encrypted ZIP and 7z files are reported as password-protected`() {
        val fixtures = listOf(
            "zip/encrypted-zipcrypto.zip", "zip/encrypted-aes.zip",
            "sevenz/encrypted-files.7z", "sevenz/encrypted-headers.7z"
        )
        for (name in fixtures) {
            val file = File(checkNotNull(javaClass.getResource("/$name")).toURI())
            val error = assertThrows(name, IOException::class.java) {
                DesktopArchiveReaderFactory.create(file.path).use { reader ->
                    reader.openEntryStream(reader.listImageEntries().first()).use { it.readBytes() }
                }
            }

            assertEquals(name, ArchiveFailure.PASSWORD_PROTECTED, ArchiveFailure.of(error))
        }
    }
}
