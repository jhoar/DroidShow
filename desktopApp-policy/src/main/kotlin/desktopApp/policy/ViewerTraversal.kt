package desktopApp.policy

import kotlin.random.Random

/**
 * Decides which image comes after or before another one. Random order shows every image once per
 * round and remembers all rounds, so going back and then forward shows the same images again.
 */
class ViewerTraversal(private val randomSeed: () -> Int = { Random.nextInt() }) {

    private var sequence: RandomSequence? = null
    private var savedSequence: List<Int>? = null

    /** Forgets the random sequence. Call when the archive or the display mode changes. */
    @Synchronized
    fun reset() {
        sequence = null
        savedSequence = null
    }

    /**
     * [currentIndex] must be the image on screen, or the last returned one if that is still
     * loading. A returned image that was never shown is returned again.
     */
    @Synchronized
    fun nextIndex(currentIndex: Int, totalCount: Int, displayMode: ViewerDisplayMode): Int = when {
        totalCount <= 1 -> 0
        displayMode == ViewerDisplayMode.SEQUENTIAL ->
            ViewerIndexSelector.nextSequentialIndex(currentIndex, totalCount)
        else -> sequenceAt(currentIndex, totalCount).request(offset = 1)
    }

    /** Like [nextIndex], but null if there is no earlier image. */
    @Synchronized
    fun previousIndex(currentIndex: Int, totalCount: Int, displayMode: ViewerDisplayMode): Int? = when {
        !canGoBack(currentIndex, totalCount, displayMode) -> null
        displayMode == ViewerDisplayMode.SEQUENTIAL ->
            ViewerIndexSelector.previousSequentialIndex(currentIndex, totalCount)
        else -> sequenceAt(currentIndex, totalCount).request(offset = -1)
    }

    @Synchronized
    fun canGoBack(currentIndex: Int, totalCount: Int, displayMode: ViewerDisplayMode): Boolean =
        totalCount > 1 &&
            (displayMode == ViewerDisplayMode.SEQUENTIAL || sequenceAt(currentIndex, totalCount).position > 0)

    /** A short text from which [restore] can build the same random sequence, or null if there is none. */
    @Synchronized
    fun save(): String? = (sequence?.save() ?: savedSequence)?.joinToString(",")

    @Synchronized
    fun restore(saved: String?) {
        sequence = null
        savedSequence = saved?.split(',')?.mapNotNull { it.toIntOrNull() }
            ?.takeIf { (it.size == 3) && it[1] >= 0 && it[2] in 0..MAX_RESTORED_POSITION }
    }

    /** The sequence, positioned at [currentIndex]. Starts a new one if that image does not belong there. */
    private fun sequenceAt(currentIndex: Int, totalCount: Int): RandomSequence {
        val known = sequence ?: savedSequence
            ?.takeIf { (_, firstIndex, _) -> firstIndex < totalCount }
            ?.let { (seed, firstIndex, position) -> RandomSequence(seed, firstIndex, totalCount, position) }
        savedSequence = null
        return known?.takeIf { it.totalCount == totalCount && it.moveTo(currentIndex) }.let {
            it ?: RandomSequence(randomSeed(), currentIndex.coerceIn(0, totalCount - 1), totalCount)
        }.also { sequence = it }
    }

    /** All rounds follow from the seed, so the sequence can be built again at any time. */
    private class RandomSequence(
        private val seed: Int,
        private val firstIndex: Int,
        val totalCount: Int,
        position: Int = 0
    ) {
        private val random = Random(seed)
        private val images = arrayListOf(firstIndex)
        private var requestedPosition = position

        var position = position
            private set

        fun request(offset: Int): Int {
            requestedPosition = position + offset
            return imageAt(requestedPosition)
        }

        fun moveTo(imageIndex: Int): Boolean {
            // Neighbours always differ, so this tells whether the requested image has been shown.
            if (imageAt(requestedPosition) == imageIndex) position = requestedPosition
            return imageAt(position) == imageIndex
        }

        fun save(): List<Int> = listOf(seed, firstIndex, position)

        private fun imageAt(position: Int): Int {
            while (images.size <= position) {
                // A round starts with the last image of the one before, which is not shown twice.
                val round = ViewerIndexSelector.rebuildRandomTraversalState(totalCount, images.last(), random::nextInt)
                for (i in 1 until totalCount) images += round.order[i]
            }
            return images[position]
        }
    }

    private companion object {
        // Images up to the saved position are built again at once; this many take a moment.
        const val MAX_RESTORED_POSITION = 1_000_000
    }
}
