package showlio.app

import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.widget.NumberPicker
import androidx.test.core.app.ApplicationProvider
import desktopApp.policy.ViewerDisplayMode
import desktopApp.policy.ViewerStatePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import showlio.app.databinding.DialogSettingsBinding
import showlio.app.ui.viewer.ViewerViewModel

@RunWith(RobolectricTestRunner::class)
class MainActivitySettingsDialogTest {

    @Test
    fun `configureIntervalPicker applies bounds and clamps interval`() {
        val activity = MainActivity()
        val picker = NumberPicker(themedContext())

        activity.invokeConfigureIntervalPicker(picker = picker, intervalSeconds = Int.MAX_VALUE)

        assertEquals(ViewerStatePolicy.MIN_INTERVAL_SECONDS, picker.minValue)
        assertEquals(ViewerStatePolicy.MAX_INTERVAL_SECONDS, picker.maxValue)
        assertEquals(NumberPicker.FOCUS_BLOCK_DESCENDANTS, picker.descendantFocusability)
        assertEquals(ViewerStatePolicy.MAX_INTERVAL_SECONDS, picker.value)

        activity.invokeConfigureIntervalPicker(picker = picker, intervalSeconds = Int.MIN_VALUE)

        assertEquals(ViewerStatePolicy.MIN_INTERVAL_SECONDS, picker.value)
    }

    @Test
    fun `checkedIdForMode maps random and sequential to expected radio ids`() {
        val activity = MainActivity()
        val binding = DialogSettingsBinding.inflate(LayoutInflater.from(themedContext()))

        val randomId = activity.invokeCheckedIdForMode(binding, ViewerDisplayMode.RANDOM)
        val sequentialId = activity.invokeCheckedIdForMode(binding, ViewerDisplayMode.SEQUENTIAL)

        assertEquals(binding.displayModeRandom.id, randomId)
        assertEquals(binding.displayModeSequential.id, sequentialId)
    }

    @Test
    fun `modeFromSelection returns random when random radio is checked`() {
        val activity = MainActivity()
        val binding = DialogSettingsBinding.inflate(LayoutInflater.from(themedContext()))
        binding.displayModeGroup.check(binding.displayModeRandom.id)

        val mode = activity.invokeModeFromSelection(binding)

        assertEquals(ViewerDisplayMode.RANDOM, mode)
    }

    @Test
    fun `modeFromSelection defaults to sequential when random radio is not checked`() {
        val activity = MainActivity()
        val binding = DialogSettingsBinding.inflate(LayoutInflater.from(themedContext()))
        binding.displayModeGroup.check(binding.displayModeSequential.id)

        val mode = activity.invokeModeFromSelection(binding)

        assertEquals(ViewerDisplayMode.SEQUENTIAL, mode)
    }

    @Test
    fun `settings dialog binding includes autoplay toggle`() {
        val binding = DialogSettingsBinding.inflate(LayoutInflater.from(themedContext()))
        assertNotNull(binding.autoplayOnLoadCheckbox)
    }

    private fun themedContext() = ContextThemeWrapper(
        ApplicationProvider.getApplicationContext(),
        R.style.Theme_DroidShow
    )

    private fun MainActivity.invokeConfigureIntervalPicker(picker: NumberPicker, intervalSeconds: Int) {
        val method = MainActivity::class.java.getDeclaredMethod(
            "configureIntervalPicker",
            NumberPicker::class.java,
            Int::class.javaPrimitiveType
        )
        method.isAccessible = true
        method.invoke(this, picker, intervalSeconds)
    }

    private fun MainActivity.invokeCheckedIdForMode(
        binding: DialogSettingsBinding,
        mode: ViewerDisplayMode
    ): Int {
        val method = MainActivity::class.java.getDeclaredMethod(
            "checkedIdForMode",
            DialogSettingsBinding::class.java,
            ViewerDisplayMode::class.java
        )
        method.isAccessible = true
        return method.invoke(this, binding, mode) as Int
    }

    private fun MainActivity.invokeModeFromSelection(binding: DialogSettingsBinding): ViewerDisplayMode {
        val method = MainActivity::class.java.getDeclaredMethod(
            "modeFromSelection",
            DialogSettingsBinding::class.java
        )
        method.isAccessible = true
        return method.invoke(this, binding) as ViewerDisplayMode
    }
}
