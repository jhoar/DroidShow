package showlio.app.ui.viewer

import android.content.Context
import androidx.core.content.edit

/** Slideshow settings that outlive the app process, unlike SavedStateHandle. */
internal class ViewerSettingsStore(context: Context) {

    private val preferences = context.getSharedPreferences("viewer_settings", Context.MODE_PRIVATE)

    val slideshowIntervalMs: Long?
        get() = if (preferences.contains(KEY_INTERVAL_MS)) preferences.getLong(KEY_INTERVAL_MS, 0L) else null

    val displayMode: String?
        get() = preferences.getString(KEY_DISPLAY_MODE, null)

    val autoplayOnLoad: Boolean
        get() = preferences.getBoolean(KEY_AUTOPLAY_ON_LOAD, false)

    fun save(state: ViewerUiState) {
        preferences.edit {
            putLong(KEY_INTERVAL_MS, state.slideshowIntervalMs)
            putString(KEY_DISPLAY_MODE, state.displayMode.name)
            putBoolean(KEY_AUTOPLAY_ON_LOAD, state.autoplayOnLoad)
        }
    }

    private companion object {
        const val KEY_INTERVAL_MS = "slideshow_interval_ms"
        const val KEY_DISPLAY_MODE = "display_mode"
        const val KEY_AUTOPLAY_ON_LOAD = "autoplay_on_load"
    }
}
