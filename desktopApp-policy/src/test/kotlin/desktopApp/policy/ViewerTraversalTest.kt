package desktopApp.policy

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    fun goingBackAndForwardRepeatsTheRandomSequenceAcrossRounds() {
        for (total in listOf(2, 3, 5)) {
            traversal.reset()
            val forward = listOf(0) + walk(from = 0, steps = 20, total, ViewerDisplayMode.RANDOM)

            val back = generateSequence(forward.last()) {
                traversal.previousIndex(it, total, ViewerDisplayMode.RANDOM)
            }.take(100).toList()
            assertEquals(forward.reversed(), back)
            assertFalse(traversal.canGoBack(0, total, ViewerDisplayMode.RANDOM))

            assertEquals(forward.drop(1), walk(from = 0, steps = 20, total, ViewerDisplayMode.RANDOM))
        }
    }

    @Test
    fun earlierImageThatWasNotShownDoesNotMoveTheSequence() {
        val shown = listOf(0) + walk(from = 0, steps = 4, total = 9, ViewerDisplayMode.RANDOM)
        val next = traversal.nextIndex(shown.last(), totalCount = 9, ViewerDisplayMode.RANDOM)

        assertEquals(shown[3], traversal.previousIndex(shown[4], totalCount = 9, ViewerDisplayMode.RANDOM))
        assertEquals(next, traversal.nextIndex(shown[4], totalCount = 9, ViewerDisplayMode.RANDOM))
    }

    @Test
    fun sequentialOrderGoesBackAroundTheStart() {
        assertEquals(0, traversal.previousIndex(currentIndex = 1, totalCount = 3, ViewerDisplayMode.SEQUENTIAL))
        assertEquals(2, traversal.previousIndex(currentIndex = 0, totalCount = 3, ViewerDisplayMode.SEQUENTIAL))
    }

    @Test
    fun savedSequenceCanBeContinuedInBothDirections() {
        val shown = listOf(0) + walk(from = 0, steps = 12, total = 5, ViewerDisplayMode.RANDOM)
        assertTrue(traversal.canGoBack(shown.last(), totalCount = 5, ViewerDisplayMode.RANDOM))
        val saved = traversal.save()
        val following = walk(shown.last(), steps = 12, total = 5, ViewerDisplayMode.RANDOM)

        val restored = ViewerTraversal().apply { restore(saved) }
        assertEquals(saved, restored.save())
        assertEquals(shown[11], restored.previousIndex(shown[12], totalCount = 5, ViewerDisplayMode.RANDOM))
        assertEquals(shown[12], restored.nextIndex(shown[11], totalCount = 5, ViewerDisplayMode.RANDOM))
        assertEquals(following.first(), restored.nextIndex(shown[12], totalCount = 5, ViewerDisplayMode.RANDOM))
    }

    @Test
    fun unusableSavedSequenceIsIgnored() {
        for (saved in listOf(null, "", "1,2", "1,2,x", "1,7,0", "1,-1,0", "1,0,-1", "1,0,2000000000")) {
            val restored = ViewerTraversal().apply { restore(saved) }

            assertFalse("$saved", restored.canGoBack(currentIndex = 2, totalCount = 4, ViewerDisplayMode.RANDOM))
            assertTrue("$saved", restored.nextIndex(currentIndex = 2, totalCount = 4, ViewerDisplayMode.RANDOM) != 2)
        }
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
            assertNull(traversal.previousIndex(currentIndex = 0, totalCount = 0, mode))
            assertNull(traversal.previousIndex(currentIndex = 0, totalCount = 1, mode))
        }
    }

    private fun walk(from: Int, steps: Int, total: Int, mode: ViewerDisplayMode): List<Int> =
        generateSequence(from) { traversal.nextIndex(it, total, mode) }.drop(1).take(steps).toList()
}
