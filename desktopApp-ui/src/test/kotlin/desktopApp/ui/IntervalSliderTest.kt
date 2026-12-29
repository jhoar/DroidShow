package desktopApp.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import org.junit.Assert.assertEquals
import org.junit.Test

class IntervalSliderTest {

    @Test
    fun `every second can be selected`() {
        var seconds by mutableIntStateOf(15)
        val scene = ImageComposeScene(width = TRACK_WIDTH + 2 * THUMB_RADIUS, height = 48) {
            IntervalSlider(seconds = seconds, onSecondsChange = { seconds = it })
        }
        var timeMillis = 0L
        // The slider moves to the nearest step with an animation, so time has to pass.
        fun renderFrames() = repeat(4) {
            timeMillis += 200
            scene.render(timeMillis * 1_000_000).close()
        }
        try {
            renderFrames()
            for (second in 1..30) {
                val position = Offset(THUMB_RADIUS + TRACK_WIDTH * (second - 1) / 29f, 24f)
                for (event in listOf(PointerEventType.Move, PointerEventType.Press, PointerEventType.Release)) {
                    scene.sendPointerEvent(event, position, timeMillis = timeMillis)
                }
                renderFrames()

                assertEquals(second, seconds)
            }
        } finally {
            scene.close()
        }
    }

    private companion object {
        const val THUMB_RADIUS = 10

        // At this width the slider reports, for example, 1.9999998 for 2 seconds.
        const val TRACK_WIDTH = 380
    }
}
