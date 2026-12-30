package desktopApp.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.Button
import androidx.compose.material.Checkbox
import androidx.compose.material.MaterialTheme
import androidx.compose.material.RadioButton
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import desktopApp.archive.fileName
import desktopApp.policy.ViewerDisplayMode
import desktopApp.policy.ViewerStatePolicy
import desktopApp.viewer.DesktopViewerController
import desktopApp.viewer.ViewerUiState
import java.awt.FileDialog
import java.nio.file.Path

@Composable
fun DroidShowDesktopWindow(
    onCloseRequest: () -> Unit,
    initialArchivePath: String? = null
) {
    val controller = remember { DesktopViewerController() }

    LaunchedEffect(controller, initialArchivePath) {
        controller.loadArchive(initialArchivePath)
    }

    DisposableEffect(controller) {
        onDispose { controller.close() }
    }

    Window(
        onCloseRequest = {
            controller.close()
            onCloseRequest()
        },
        title = "Showlio",
        icon = painterResource("showlio-icon.svg")
    ) {
        val state by controller.uiState.collectAsState()
        var showSettings by remember { mutableStateOf(false) }

        MaterialTheme {
            Column(
                modifier = Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { openArchivePicker(window) { controller.loadArchive(it) } }) {
                        Text("Open Archive")
                    }
                    val canStep = ViewerStatePolicy.canStep(state.totalCount, state.isLoading, state.isPlaying)
                    Button(enabled = canStep && state.canGoBack, onClick = { controller.showPreviousImage() }) {
                        Text("Back")
                    }
                    Button(
                        enabled = canControlPlayback(state),
                        onClick = { controller.togglePlayback() }
                    ) {
                        Text(if (state.isPlaying) "Pause" else "Play")
                    }
                    Button(enabled = canStep, onClick = { controller.showNextImage() }) {
                        Text("Forward")
                    }
                    Button(
                        enabled = state.displayedEntry != null,
                        onClick = {
                            state.displayedEntry?.let { entry ->
                                openSaveDialog(window, entry.fileName) { controller.saveImage(entry, it) }
                            }
                        }
                    ) {
                        Text("Save Image")
                    }
                    Button(onClick = { showSettings = true }) {
                        Text("Settings")
                    }
                }

                Text(buildStatusText(state))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    val bitmap = state.bitmap
                    if (bitmap != null) {
                        Image(
                            painter = rememberArchiveImagePainter(bitmap),
                            contentDescription = "Archive image",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit
                        )
                    } else {
                        Text(
                            text = if (state.isLoading) "Loading..." else "No image",
                            color = Color.White
                        )
                    }
                }
            }

            if (showSettings) {
                SettingsDialog(
                    initialIntervalSeconds = (state.slideshowIntervalMs / 1_000L).toInt(),
                    initialDisplayMode = state.displayMode,
                    initialAutoplayOnLoad = state.autoplayOnLoad,
                    onDismiss = { showSettings = false },
                    onApply = { intervalSeconds, displayMode, autoplayOnLoad ->
                        controller.setSlideshowIntervalSeconds(intervalSeconds)
                        controller.setDisplayMode(displayMode)
                        controller.setAutoplayOnLoad(autoplayOnLoad)
                        showSettings = false
                    }
                )
            }
        }
    }
}

@Composable
private fun SettingsDialog(
    initialIntervalSeconds: Int,
    initialDisplayMode: ViewerDisplayMode,
    initialAutoplayOnLoad: Boolean,
    onDismiss: () -> Unit,
    onApply: (Int, ViewerDisplayMode, Boolean) -> Unit
) {
    var intervalSeconds by remember(initialIntervalSeconds) { mutableIntStateOf(initialIntervalSeconds) }
    var selectedMode by remember(initialDisplayMode) { mutableStateOf(initialDisplayMode) }
    var autoplayOnLoad by remember(initialAutoplayOnLoad) { mutableStateOf(initialAutoplayOnLoad) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Settings") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Slideshow interval: $intervalSeconds sec")
                IntervalSlider(seconds = intervalSeconds, onSecondsChange = { intervalSeconds = it })

                Text("Display mode")
                DisplayModeOption(
                    label = "Sequential",
                    selected = selectedMode == ViewerDisplayMode.SEQUENTIAL,
                    onSelected = { selectedMode = ViewerDisplayMode.SEQUENTIAL }
                )
                DisplayModeOption(
                    label = "Random",
                    selected = selectedMode == ViewerDisplayMode.RANDOM,
                    onSelected = { selectedMode = ViewerDisplayMode.RANDOM }
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Checkbox(
                        checked = autoplayOnLoad,
                        onCheckedChange = { autoplayOnLoad = it }
                    )
                    Text("Autoplay after archive loads")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onApply(intervalSeconds, selectedMode, autoplayOnLoad) }) {
                Text("Apply")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun DisplayModeOption(
    label: String,
    selected: Boolean,
    onSelected: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(36.dp)
            .selectable(selected = selected, onClick = onSelected),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        RadioButton(selected = selected, onClick = onSelected)
        Text(label)
    }
}

private fun canControlPlayback(state: ViewerUiState): Boolean {
    return state.totalCount > 0 && !state.isLoading
}

private fun buildStatusText(state: ViewerUiState): String {
    val archiveName = state.archivePath
        ?.let(::displayNameForPath)
        ?: "No archive opened"
    val currentFileName = state.currentEntry
        ?.entryPath
        ?.let(::displayNameForPath)
    val base = if (state.totalCount > 0) {
        buildString {
            append("${state.currentIndex + 1}/${state.totalCount} • $archiveName")
            if (!currentFileName.isNullOrBlank()) {
                append(" • $currentFileName")
            }
        }
    } else {
        archiveName
    }

    return listOfNotNull(base, state.errorMessage, state.saveMessage)
        .filter { it.isNotBlank() }
        .joinToString(" • ")
}

private fun displayNameForPath(path: String): String {
    return runCatching {
        Path.of(path).fileName?.toString().orEmpty()
    }.getOrDefault("").ifBlank { path }
}

private fun openArchivePicker(window: androidx.compose.ui.awt.ComposeWindow, onSelected: (String) -> Unit) {
    val picker = FileDialog(window, "Open Archive", FileDialog.LOAD).apply {
        file = "*.zip;*.cbz;*.rar;*.cbr;*.7z;*.cb7"
        isVisible = true
    }

    val selectedPath = picker.files.firstOrNull()?.toPath()?.toAbsolutePath()?.toString() ?: return
    onSelected(selectedPath)
}

private fun openSaveDialog(
    window: androidx.compose.ui.awt.ComposeWindow,
    fileName: String,
    onSelected: (Path) -> Unit
) {
    // Asks before replacing an existing file.
    val dialog = FileDialog(window, "Save Image", FileDialog.SAVE).apply {
        file = fileName
        isVisible = true
    }

    dialog.files.firstOrNull()?.let { onSelected(it.toPath()) }
}
