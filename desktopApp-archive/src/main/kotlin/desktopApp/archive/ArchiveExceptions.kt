package desktopApp.archive

import java.io.IOException

/** The file is not a ZIP, RAR or 7z archive. */
class UnsupportedArchiveTypeException : IllegalArgumentException("Unsupported archive type")

/** Nothing in the archive can be read without a password. */
class PasswordProtectedArchiveException(cause: Throwable? = null) :
    IOException("Archive is password protected", cause)

/** The archive is valid but uses a format version or feature the reader does not support. */
class UnsupportedArchiveFeatureException(cause: Throwable) :
    IOException("Archive uses an unsupported feature", cause)
