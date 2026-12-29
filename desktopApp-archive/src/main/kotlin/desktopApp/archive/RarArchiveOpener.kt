package desktopApp.archive

import com.github.junrar.Archive
import com.github.junrar.exception.RarException
import com.github.junrar.exception.UnsupportedDictionarySizeException
import com.github.junrar.exception.UnsupportedRarEncryptedException
import com.github.junrar.exception.UnsupportedRarMethodException
import com.github.junrar.exception.UnsupportedRarVersionException
import com.github.junrar.exception.WrongPasswordException
import java.io.File
import java.io.IOException

/** Opens RAR files for listing, translating junrar failures into archive exceptions. */
object RarArchiveOpener {

    fun openForListing(file: File): Archive = translatingErrors {
        val archive = Archive(file)
        try {
            if (isUnreadableWithoutPassword(archive)) throw PasswordProtectedArchiveException()
            archive
        } catch (error: Throwable) {
            archive.close()
            throw error
        }
    }

    private fun isUnreadableWithoutPassword(archive: Archive): Boolean {
        // With encrypted headers RAR4 opens but lists nothing, whereas RAR5 fails to open.
        if (archive.isEncrypted) return true
        val files = archive.fileHeaders.filterNot { it.isDirectory }
        return files.isNotEmpty() && files.all { it.isEncrypted }
    }

    private inline fun <T> translatingErrors(block: () -> T): T = try {
        block()
    } catch (e: RarException) {
        throw when (e) {
            is WrongPasswordException -> PasswordProtectedArchiveException(e)
            is UnsupportedRarVersionException,
            is UnsupportedRarMethodException,
            is UnsupportedRarEncryptedException,
            is UnsupportedDictionarySizeException -> UnsupportedArchiveFeatureException(e)
            else -> IOException("Unable to read RAR archive", e)
        }
    }
}
