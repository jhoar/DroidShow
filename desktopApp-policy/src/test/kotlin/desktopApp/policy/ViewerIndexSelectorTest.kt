package desktopApp.policy

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewerIndexSelectorTest {

    @Test
    fun nextSequentialIndex_wrapsUsingModulo() {
        assertEquals(0, ViewerIndexSelector.nextSequentialIndex(currentIndex = 2, totalCount = 3))
        assertEquals(2, ViewerIndexSelector.nextSequentialIndex(currentIndex = 1, totalCount = 3))
    }

    @Test
    fun previousSequentialIndex_wrapsToTheEnd() {
        assertEquals(2, ViewerIndexSelector.previousSequentialIndex(currentIndex = 0, totalCount = 3))
        assertEquals(1, ViewerIndexSelector.previousSequentialIndex(currentIndex = 2, totalCount = 3))
    }

    @Test
    fun rebuildRandomTraversalState_pinsCurrentImageAtZero() {
        val traversalState = ViewerIndexSelector.rebuildRandomTraversalState(
            totalCount = 6,
            currentIndex = 4,
            randomInt = Random(7)::nextInt
        )

        assertEquals(4, traversalState.order[0])
        assertEquals(0, traversalState.positionByImageIndex[4])
        assertEquals(0, traversalState.currentOrderPosition)
        assertValidTraversalState(traversalState, totalCount = 6)
    }

    @Test
    fun rebuildRandomTraversalState_withOutOfBoundsCurrentIndexStillBuildsValidOrder() {
        val traversalState = ViewerIndexSelector.rebuildRandomTraversalState(
            totalCount = 5,
            currentIndex = 42,
            randomInt = Random(3)::nextInt
        )

        assertEquals(0, traversalState.currentOrderPosition)
        assertValidTraversalState(traversalState, totalCount = 5)
    }

    @Test
    fun rebuildRandomTraversalState_neverProducesInvalidStateAcrossSeeds() {
        repeat(64) { seed ->
            val traversalState = ViewerIndexSelector.rebuildRandomTraversalState(
                totalCount = 32,
                currentIndex = seed % 32,
                randomInt = Random(seed)::nextInt
            )
            assertValidTraversalState(traversalState, totalCount = 32)
        }
    }

    private fun assertValidTraversalState(
        traversalState: ViewerIndexSelector.RandomTraversalState,
        totalCount: Int
    ) {
        assertEquals(totalCount, traversalState.order.size)
        assertEquals(totalCount, traversalState.positionByImageIndex.size)
        assertTrue(traversalState.currentOrderPosition in 0 until totalCount)

        val seen = BooleanArray(totalCount)
        for (position in traversalState.order.indices) {
            val imageIndex = traversalState.order[position]
            assertTrue(imageIndex in 0 until totalCount)
            assertFalse(seen[imageIndex])
            seen[imageIndex] = true
            assertEquals(position, traversalState.positionByImageIndex[imageIndex])
        }
    }
}
