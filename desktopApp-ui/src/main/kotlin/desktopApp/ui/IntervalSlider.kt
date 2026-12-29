package desktopApp.ui

import androidx.compose.material.Slider
import androidx.compose.runtime.Composable
import desktopApp.policy.ViewerStatePolicy
import kotlin.math.roundToInt

@Composable
internal fun IntervalSlider(seconds: Int, onSecondsChange: (Int) -> Unit) {
    Slider(
        value = seconds.toFloat(),
        valueRange = ViewerStatePolicy.MIN_INTERVAL_SECONDS.toFloat()..
            ViewerStatePolicy.MAX_INTERVAL_SECONDS.toFloat(),
        // A step can arrive as slightly less than the whole number, so it must not be truncated.
        onValueChange = { onSecondsChange(it.roundToInt()) },
        steps = ViewerStatePolicy.MAX_INTERVAL_SECONDS - ViewerStatePolicy.MIN_INTERVAL_SECONDS - 1
    )
}
