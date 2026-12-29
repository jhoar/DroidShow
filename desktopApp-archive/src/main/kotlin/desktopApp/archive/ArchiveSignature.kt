package desktopApp.archive

import java.io.InputStream

/**
 * Recognises archives by their first bytes. Comic archives often have the wrong extension, most
 * commonly a ZIP file named `.cbr`.
 */
object ArchiveSignature {
    private const val HEADER_LENGTH = 6

    private val signatures = listOf(
        ArchiveKind.ZIP to bytes('P'.code, 'K'.code, 3, 4),
        ArchiveKind.ZIP to bytes('P'.code, 'K'.code, 5, 6), // no entries
        ArchiveKind.ZIP to bytes('P'.code, 'K'.code, 7, 8), // written as a split archive
        ArchiveKind.RAR to bytes('R'.code, 'a'.code, 'r'.code, '!'.code, 0x1A, 0x07),
        ArchiveKind.SEVEN_Z to bytes('7'.code, 'z'.code, 0xBC, 0xAF, 0x27, 0x1C)
    )

    /** Reads the bytes [detect] needs; fewer if the stream is shorter. */
    fun readHeader(stream: InputStream): ByteArray {
        val header = ByteArray(HEADER_LENGTH)
        var length = 0
        while (length < HEADER_LENGTH) {
            val count = stream.read(header, length, HEADER_LENGTH - length)
            if (count < 0) break
            length += count
        }
        return header.copyOf(length)
    }

    fun detect(header: ByteArray): ArchiveKind? = signatures
        .firstOrNull { (_, signature) ->
            header.size >= signature.size && signature.indices.all { header[it] == signature[it] }
        }
        ?.first

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
}
