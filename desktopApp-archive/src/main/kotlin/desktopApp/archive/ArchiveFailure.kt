package desktopApp.archive

import java.io.IOException
import java.nio.file.AccessDeniedException
import org.apache.commons.compress.PasswordRequiredException

/** Why an archive or an image in it could not be read, in terms that can be shown to the user. */
enum class ArchiveFailure {
    UNSUPPORTED_TYPE,
    PASSWORD_PROTECTED,
    UNSUPPORTED_FEATURE,
    ACCESS_DENIED,
    CORRUPT,
    OTHER;

    companion object {
        fun of(throwable: Throwable): ArchiveFailure {
            val causes = generateSequence(throwable) { it.cause }.toList()
            return when {
                causes.any { it is UnsupportedArchiveTypeException } -> UNSUPPORTED_TYPE
                causes.any { it is PasswordProtectedArchiveException || it is PasswordRequiredException } ->
                    PASSWORD_PROTECTED
                causes.any { it is UnsupportedArchiveFeatureException } -> UNSUPPORTED_FEATURE
                causes.any { it is SecurityException || it is AccessDeniedException } -> ACCESS_DENIED
                causes.any { it is IOException } -> CORRUPT
                else -> OTHER
            }
        }
    }
}
