package desktopApp.policy

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ViewerTraversalTest {

    private val traversal = ViewerTraversal(Random(5)::nextInt)

    @Test
    fun sequentialOrderWrapsAround() {
        assertEquals(listOf(1, 2, 0), walk(from = 0, steps = 3, total = 3, ViewerDisplayMode.SEQUENTIAL))
    }

    @Test
    fun randomOrderShowsEveryImageOncePerRound() {
        var current = 4
        repeat(20) {
            val round = walk(current, steps = 9, total = 10, ViewerDisplayMode.RANDOM)
            assertEquals((0 until 10).toList(), (round + current).sorted())
            current = round.last()
        }
    }

    @Test
    fun randomOrderDoesNotRepeatAnImageBetweenRounds() {
        var current = 0
        repeat(200) {
            val next = traversal.nextIndex(current, totalCount = 4, ViewerDisplayMode.RANDOM)
            assertNotEquals(current, next)
            current = next
        }
    }

    @Test
    fun imageThatWasPickedButNotShownIsPickedAgain() {
        val picked = traversal.nextIndex(currentIndex = 2, totalCount = 8, ViewerDisplayMode.RANDOM)

        assertEquals(picked, traversal.nextIndex(currentIndex = 2, totalCount = 8, ViewerDisplayMode.RANDOM))
    }

    @Test
    fun resetAndArchiveSizeChangesStartANewRound() {
        val first = walk(from = 0, steps = 11, total = 12, ViewerDisplayMode.RANDOM)
        traversal.reset()
        val second = walk(from = 0, steps = 11, total = 12, ViewerDisplayMode.RANDOM)
        assertNotEquals(first, second)

        assertEquals(listOf(0, 1, 2), (walk(from = 0, steps = 2, total = 3, ViewerDisplayMode.RANDOM) + 0).sorted())
    }

    @Test
    fun handlesEmptyAndSingleImageArchives() {
        for (mode in ViewerDisplayMode.values()) {
            assertEquals(0, traversal.nextIndex(currentIndex = 0, totalCount = 0, mode))
            assertEquals(0, traversal.nextIndex(currentIndex = 0, totalCount = 1, mode))
        }
    }

    private fun walk(from: Int, steps: Int, total: Int, mode: ViewerDisplayMode): List<Int> =
        generateSequence(from) { traversal.nextIndex(it, total, mode) }.drop(1).take(steps).toList()
}
