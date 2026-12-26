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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import chimahon.novel.data.NovelReaderSettings
import chimahon.novel.data.WallpaperImportResult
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
    onOpacityPreview: (Float?) -> Unit,
    onPreviewingChange: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val current by settings.wallpaper.collectAsState(initial = "")
    val percent by settings.wallpaperOpacity.collectAsState(initial = 30)
    var importing by remember { mutableStateOf(false) }

    val importFailedMessage = stringResource(KMR.strings.novel_wallpaper_import_failed)
    val removeFailedMessage = stringResource(KMR.strings.novel_wallpaper_remove_failed)
    val tooLargeMessage = stringResource(KMR.strings.novel_wallpaper_too_large)
    val invalidImageMessage = stringResource(KMR.strings.novel_wallpaper_invalid)

    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            importing = true
            scope.launch {
                try {
                    val result = try {
                        settings.importWallpaper(uri)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        WallpaperImportResult.Failed
                    }
                    when (result) {
                        is WallpaperImportResult.Success -> onOpacityPreview(null)
                        WallpaperImportResult.TooLarge ->
                            Toast.makeText(context, tooLargeMessage, Toast.LENGTH_SHORT).show()
                        WallpaperImportResult.InvalidImage ->
                            Toast.makeText(context, invalidImageMessage, Toast.LENGTH_SHORT).show()
                        WallpaperImportResult.Failed ->
                            Toast.makeText(context, importFailedMessage, Toast.LENGTH_SHORT).show()
                    }
                } finally {
                    importing = false
                }
            }
        }
    }

    val currentOnOpacityPreview by rememberUpdatedState(onOpacityPreview)
    val currentOnPreviewingChange by rememberUpdatedState(onPreviewingChange)
    DisposableEffect(Unit) {
        onDispose {
            currentOnPreviewingChange(false)
            currentOnOpacityPreview(null)
        }
    }

    val hasWallpaper = current.isNotBlank()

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
                        if (hasWallpaper) KMR.strings.novel_wallpaper_change else KMR.strings.novel_wallpaper_choose,
                    ),
                )
            }
            if (hasWallpaper) {
                TextButton(
                    onClick = {
                        onOpacityPreview(null)
                        scope.launch {
                            try {
                                settings.removeWallpaper()
                            } catch (e: kotlinx.coroutines.CancellationException) {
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

        if (hasWallpaper) {
            var slider by remember(percent) { mutableFloatStateOf(percent.toFloat()) }
            var wasPreviewing by remember { mutableStateOf(false) }
            val interactionSource = remember { MutableInteractionSource() }
            val isDragged by interactionSource.collectIsDraggedAsState()
            val isPressed by interactionSource.collectIsPressedAsState()
            val isAdjusting = isDragged || isPressed

            LaunchedEffect(isAdjusting) {
                if (isAdjusting) {
                    onPreviewingChange(true)
                    wasPreviewing = true
                } else if (wasPreviewing) {
                    onPreviewingChange(false)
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
                    onOpacityPreview(value)
                },
                onValueChangeFinished = {
                    val rounded = wallpaperOpacityPercent(slider)
                    slider = rounded.toFloat()
                    onOpacityPreview(rounded.toFloat())
                    scope.launch {
                        settings.setWallpaperOpacity(rounded)
                        // Usually ReaderScreen clears the preview as soon as the
                        // persisted value arrives. Clear here too when the value
                        // did not change (so DataStore emits nothing).
                        if (rounded == percent) onOpacityPreview(null)
                    }
                },
            )
        }
    }
}
