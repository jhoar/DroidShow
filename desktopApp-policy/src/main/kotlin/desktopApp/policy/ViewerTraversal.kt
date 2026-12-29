package desktopApp.policy

import kotlin.random.Random

/** Decides which image a slideshow shows next. Random order shows every image once per round. */
class ViewerTraversal(private val randomInt: (bound: Int) -> Int = Random.Default::nextInt) {

    private var randomRound: ViewerIndexSelector.RandomTraversalState? = null

    /** Starts a new random round. Call when the archive or the display mode changes. */
    @Synchronized
    fun reset() {
        randomRound = null
    }

    /**
     * The round continues from [currentIndex], the image on screen, so an image that was picked
     * but never shown is not lost.
     */
    @Synchronized
    fun nextIndex(currentIndex: Int, totalCount: Int, displayMode: ViewerDisplayMode): Int {
        if (totalCount <= 0) return 0
        if (displayMode == ViewerDisplayMode.SEQUENTIAL) {
            return ViewerIndexSelector.nextSequentialIndex(currentIndex, totalCount)
        }

        val round = randomRound
            ?.takeIf { it.order.size == totalCount && !isLastInRound(it, currentIndex) }
            ?: ViewerIndexSelector.rebuildRandomTraversalState(totalCount, currentIndex, randomInt)
                .also { randomRound = it }
        val position = round.positionByImageIndex.getOrElse(currentIndex) { round.currentOrderPosition }
        return ViewerIndexSelector.resolveRandomImageIndex(
            order = round.order,
            nextOrderPosition = ViewerIndexSelector.nextRandomOrderPosition(position),
            currentIndex = currentIndex
        )
    }

    private fun isLastInRound(round: ViewerIndexSelector.RandomTraversalState, currentIndex: Int): Boolean =
        ViewerIndexSelector.shouldRebuildRandomOrder(
            currentOrderPosition = round.positionByImageIndex.getOrElse(currentIndex) { -1 },
            lastOrderPosition = round.order.lastIndex
        )
}
