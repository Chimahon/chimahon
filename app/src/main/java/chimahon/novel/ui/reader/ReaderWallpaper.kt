package chimahon.novel.ui.reader

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import chimahon.novel.data.NovelReaderSettings
import chimahon.novel.data.WallpaperImportResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.components.SettingsItemsPaddings
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.math.roundToInt

internal fun wallpaperOpacityPercent(value: Float): Int =
    value.roundToInt().coerceIn(0, 100)

@Composable
internal fun ReaderWallpaperControls(
    settings: NovelReaderSettings,
    importScope: CoroutineScope,
    wallpaperFailed: Boolean = false,
    importing: Boolean = false,
    onImportingChange: (Boolean) -> Unit = {},
    onOpacityPreview: (Float?) -> Unit,
    onPreviewingChange: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val current by settings.wallpaper.collectAsState(initial = "")
    val percent by settings.wallpaperOpacity.collectAsState(initial = 30)

    val importFailedMessage = stringResource(KMR.strings.novel_wallpaper_import_failed)
    val removeFailedMessage = stringResource(KMR.strings.novel_wallpaper_remove_failed)
    val tooLargeMessage = stringResource(KMR.strings.novel_wallpaper_too_large)
    val invalidImageMessage = stringResource(KMR.strings.novel_wallpaper_invalid)
    val loadFailedMessage = stringResource(KMR.strings.novel_wallpaper_load_failed)

    val currentOnImportingChange by rememberUpdatedState(onImportingChange)
    val currentOnOpacityPreview by rememberUpdatedState(onOpacityPreview)
    val currentOnPreviewingChange by rememberUpdatedState(onPreviewingChange)

    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            currentOnImportingChange(true)
            // Use the reader's scope so closing the Appearance sheet does not
            // cancel the internal copy halfway through.
            importScope.launch {
                try {
                    val result = try {
                        settings.importWallpaper(uri)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        WallpaperImportResult.Failed
                    }
                    when (result) {
                        is WallpaperImportResult.Success -> currentOnOpacityPreview(null)
                        WallpaperImportResult.TooLarge ->
                            Toast.makeText(context, tooLargeMessage, Toast.LENGTH_SHORT).show()
                        WallpaperImportResult.InvalidImage ->
                            Toast.makeText(context, invalidImageMessage, Toast.LENGTH_SHORT).show()
                        WallpaperImportResult.Failed ->
                            Toast.makeText(context, importFailedMessage, Toast.LENGTH_SHORT).show()
                    }
                } finally {
                    currentOnImportingChange(false)
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            currentOnPreviewingChange(false)
            currentOnOpacityPreview(null)
        }
    }

    val hasStoredWallpaper = current.isNotBlank()
    val hasWallpaper = hasStoredWallpaper && !wallpaperFailed

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = SettingsItemsPaddings.Horizontal, vertical = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = { choose.launch(arrayOf("image/*")) },
                enabled = !importing,
            ) {
                if (importing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(
                    stringResource(
                        if (hasStoredWallpaper) KMR.strings.novel_wallpaper_change else KMR.strings.novel_wallpaper_choose,
                    ),
                )
            }
            if (hasStoredWallpaper) {
                TextButton(
                    onClick = {
                        currentOnOpacityPreview(null)
                        importScope.launch {
                            try {
                                settings.removeWallpaper()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                Toast.makeText(context, removeFailedMessage, Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    enabled = !importing,
                ) {
                    Text(stringResource(KMR.strings.novel_wallpaper_remove))
                }
            }
        }

        if (hasStoredWallpaper && wallpaperFailed) {
            Text(
                text = loadFailedMessage,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        if (hasWallpaper) {
            var slider by remember { mutableFloatStateOf(percent.toFloat()) }
            var pendingPercent by remember { mutableStateOf<Int?>(null) }
            var pendingRequest by remember { mutableStateOf(0) }
            var wasPreviewing by remember { mutableStateOf(false) }
            val interactionSource = remember { MutableInteractionSource() }
            val isDragged by interactionSource.collectIsDraggedAsState()
            val isPressed by interactionSource.collectIsPressedAsState()
            val isAdjusting = isDragged || isPressed

            LaunchedEffect(percent, isAdjusting) {
                if (!isAdjusting && (pendingPercent == null || pendingPercent == percent)) {
                    slider = percent.toFloat()
                    pendingPercent = null
                }
            }

            LaunchedEffect(isAdjusting) {
                if (isAdjusting) {
                    currentOnPreviewingChange(true)
                    wasPreviewing = true
                } else if (wasPreviewing) {
                    currentOnPreviewingChange(false)
                    wasPreviewing = false
                }
            }

            Text(
                text = stringResource(
                    KMR.strings.novel_wallpaper_opacity,
                    wallpaperOpacityPercent(slider),
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Slider(
                value = slider,
                valueRange = 0f..100f,
                interactionSource = interactionSource,
                onValueChange = { value ->
                    slider = value
                    pendingPercent = null
                    pendingRequest++
                    currentOnOpacityPreview(value)
                },
                onValueChangeFinished = {
                    val rounded = wallpaperOpacityPercent(slider)
                    val request = ++pendingRequest
                    slider = rounded.toFloat()
                    pendingPercent = rounded
                    currentOnOpacityPreview(rounded.toFloat())
                    importScope.launch {
                        try {
                            settings.setWallpaperOpacity(rounded)
                            // Usually ReaderScreen clears the preview as soon as the
                            // persisted value arrives. Clear here too when the value
                            // did not change (so DataStore emits nothing).
                            if (pendingRequest == request && rounded == percent) {
                                currentOnOpacityPreview(null)
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // Ignore a stale failure if a newer drag already superseded it.
                            if (pendingRequest == request) {
                                pendingPercent = null
                                slider = percent.toFloat()
                                currentOnOpacityPreview(null)
                            }
                        }
                    }
                },
            )
        }
    }
}
