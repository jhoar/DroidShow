package desktopApp.archive

import java.io.IOException
import java.nio.file.AccessDeniedException
import org.junit.Assert.assertEquals
import org.junit.Test

class ArchiveFailureTest {

    @Test
    fun `classifies errors, including wrapped ones`() {
        val expected = mapOf(
            UnsupportedArchiveTypeException() to ArchiveFailure.UNSUPPORTED_TYPE,
            PasswordProtectedArchiveException() to ArchiveFailure.PASSWORD_PROTECTED,
            UnsupportedArchiveFeatureException(Exception()) to ArchiveFailure.UNSUPPORTED_FEATURE,
            SecurityException() to ArchiveFailure.ACCESS_DENIED,
            AccessDeniedException("a.cbz") to ArchiveFailure.ACCESS_DENIED,
            IOException() to ArchiveFailure.CORRUPT,
            IllegalStateException() to ArchiveFailure.OTHER
        )

        for ((error, failure) in expected) {
            assertEquals(failure, ArchiveFailure.of(error))
            assertEquals(failure, ArchiveFailure.of(RuntimeException(error)))
        }
    }
}
