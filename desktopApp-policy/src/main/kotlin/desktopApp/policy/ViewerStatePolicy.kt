package desktopApp.policy

object ViewerStatePolicy {
    fun shouldStartArchiveLoad(
        requestedArchive: String?,
        currentArchive: String?,
        hasLoadedEntries: Boolean,
        loadingArchive: String?
    ): Boolean {
        if (requestedArchive.isNullOrBlank()) return false
        return requestedArchive != currentArchive || (!hasLoadedEntries && loadingArchive != requestedArchive)
    }

    fun initialIndexForLoad(resetPosition: Boolean, savedIndex: Int): Int {
        return if (resetPosition) 0 else savedIndex
    }

    fun shouldStopPlaybackForNewArchive(
        requestedArchive: String?,
        currentArchive: String?,
        isPlaying: Boolean
    ): Boolean {
        if (!isPlaying) return false
        if (requestedArchive.isNullOrBlank()) return false
        return requestedArchive != currentArchive
    }

    fun clampIndex(index: Int, lastIndex: Int): Int {
        return index.coerceIn(0, lastIndex)
    }

    /** Whether single steps forward and back are possible: only while the slideshow is paused. */
    fun canStep(totalCount: Int, isLoading: Boolean, isPlaying: Boolean): Boolean =
        totalCount > 1 && !isLoading && !isPlaying

    fun clampIntervalSeconds(seconds: Int): Int = seconds.coerceIn(MIN_INTERVAL_SECONDS, MAX_INTERVAL_SECONDS)

    const val MIN_INTERVAL_SECONDS: Int = 1
    const val MAX_INTERVAL_SECONDS: Int = 30
}
