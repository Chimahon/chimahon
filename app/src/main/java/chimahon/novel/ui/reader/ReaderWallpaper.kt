package chimahon.novel.ui.reader

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import chimahon.novel.data.MAX_SAVED_WALLPAPERS
import chimahon.novel.data.NovelReaderSettings
import chimahon.novel.data.ReaderWallpaperStore
import chimahon.novel.data.Theme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tachiyomi.core.common.i18n.stringResource as contextStringResource
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.components.SettingsItemsPaddings
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.math.roundToInt

private const val WALLPAPER_SAMPLE_COLUMNS = 6
private const val WALLPAPER_SAMPLE_ROWS = 10
private const val WALLPAPER_SAMPLE_MAX_DIMENSION = 64
private const val WALLPAPER_SAMPLE_CACHE_SIZE = 48

internal fun wallpaperOpacityPercent(value: Float): Int =
    value.roundToInt().coerceIn(0, 100)

internal fun resolveReaderThemeColors(
    theme: Theme,
    systemLightSepia: Boolean,
    isSystemDark: Boolean,
    customBackgroundColor: Int,
    customTextColor: Int,
): Pair<Int, Int> = when (theme) {
    Theme.LIGHT -> 0xFFFFFFFF.toInt() to 0xFF000000.toInt()
    Theme.DARK -> 0xFF121212.toInt() to 0xFFE0E0E0.toInt()
    Theme.SEPIA -> 0xFFF2E2C9.toInt() to 0xFF3C2C1C.toInt()
    Theme.PURE_BLACK -> 0xFF000000.toInt() to 0xFFE0E0E0.toInt()
    Theme.CUSTOM -> customBackgroundColor to customTextColor
    Theme.SYSTEM -> if (isSystemDark) {
        if (systemLightSepia) {
            0xFF1C140C.toInt() to 0xFFF2E2C9.toInt()
        } else {
            0xFF121212.toInt() to 0xFFE0E0E0.toInt()
        }
    } else {
        if (systemLightSepia) {
            0xFFF2E2C9.toInt() to 0xFF3C2C1C.toInt()
        } else {
            0xFFFFFFFF.toInt() to 0xFF000000.toInt()
        }
    }
}

/**
 * Worst-case (minimum) contrast ratio of the reader text over the sampled
 * wallpaper pixels at the given opacity. Using the minimum instead of an
 * average means a single bright or dark patch can't hide poor readability.
 */
internal fun worstCaseWallpaperContrast(
    sampledPixels: IntArray,
    themeBackgroundColor: Int,
    themeTextColor: Int,
    wallpaperOpacity: Float,
): Double {
    if (sampledPixels.isEmpty()) return 1.0
    val alpha = wallpaperOpacity.coerceIn(0f, 1f)
    val effectiveThemeBg = opaqueReaderBackground(Color(themeBackgroundColor))
    val themeText = Color(themeTextColor)
    var worst = Double.POSITIVE_INFINITY
    for (argb in sampledPixels) {
        val pixel = Color(argb)
        val compositedBg = pixel.copy(alpha = pixel.alpha * alpha).compositeOver(effectiveThemeBg)
        val effectiveFg = themeText.compositeOver(compositedBg)
        val ratio = contrastRatio(effectiveFg, compositedBg)
        if (ratio < worst) worst = ratio
    }
    return worst
}

private object WallpaperContrastSampler {
    private val lock = Any()
    private val cache = object : LinkedHashMap<String, IntArray>(WALLPAPER_SAMPLE_CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, IntArray>?): Boolean =
            size > WALLPAPER_SAMPLE_CACHE_SIZE
    }

    suspend fun sample(context: Context, fileName: String, uri: String): IntArray? = withContext(Dispatchers.IO) {
        synchronized(lock) { cache[fileName] }?.let { return@withContext it }
        val pixels = decodeSample(context, uri) ?: return@withContext null
        synchronized(lock) { cache[fileName] = pixels }
        pixels
    }

    fun evict(fileName: String) {
        synchronized(lock) { cache.remove(fileName) }
    }

    private fun decodeSample(context: Context, uri: String): IntArray? {
        return try {
            val parsed = Uri.parse(uri)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(parsed)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            } ?: return null
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val maxDimension = maxOf(bounds.outWidth, bounds.outHeight)
            var sampleSize = 1
            while (maxDimension / sampleSize > WALLPAPER_SAMPLE_MAX_DIMENSION) {
                sampleSize *= 2
            }
            val options = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bitmap = context.contentResolver.openInputStream(parsed)?.use {
                BitmapFactory.decodeStream(it, null, options)
            } ?: return null
            try {
                sampleFullImageGrid(bitmap)
            } finally {
                bitmap.recycle()
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun sampleFullImageGrid(bitmap: Bitmap): IntArray {
        val width = bitmap.width
        val height = bitmap.height
        if (width <= 0 || height <= 0) return IntArray(0)
        val pixels = IntArray(WALLPAPER_SAMPLE_COLUMNS * WALLPAPER_SAMPLE_ROWS)
        var index = 0
        for (row in 0 until WALLPAPER_SAMPLE_ROWS) {
            val y = ((row + 0.5f) * height / WALLPAPER_SAMPLE_ROWS)
                .toInt()
                .coerceIn(0, height - 1)
            for (column in 0 until WALLPAPER_SAMPLE_COLUMNS) {
                val x = ((column + 0.5f) * width / WALLPAPER_SAMPLE_COLUMNS)
                    .toInt()
                    .coerceIn(0, width - 1)
                pixels[index++] = bitmap.getPixel(x, y)
            }
        }
        return pixels
    }
}

@Composable
internal fun ReaderWallpaperControls(
    settings: NovelReaderSettings,
    themeBackgroundColor: Int,
    themeTextColor: Int,
    importScope: CoroutineScope,
    wallpaperFailed: Boolean = false,
    importing: Boolean = false,
    onImportingChange: (Boolean) -> Unit = {},
    onOpacityPreview: (Float?) -> Unit,
    onPreviewingChange: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val activeUri by settings.wallpaper.collectAsState(initial = "")
    val activeName by settings.wallpaperName.collectAsState(initial = "")
    val wallpapers by settings.wallpapers.collectAsState(initial = emptyList())
    val percent by settings.wallpaperOpacity.collectAsState(initial = 30)

    val importFailedMessage = stringResource(KMR.strings.novel_wallpaper_import_failed)
    val removeFailedMessage = stringResource(KMR.strings.novel_wallpaper_remove_failed)
    val tooLargeMessage = stringResource(KMR.strings.novel_wallpaper_too_large)
    val invalidImageMessage = stringResource(KMR.strings.novel_wallpaper_invalid)
    val loadFailedMessage = stringResource(KMR.strings.novel_wallpaper_load_failed)
    val limitReachedMessage = stringResource(
        KMR.strings.novel_wallpaper_limit_reached,
        MAX_SAVED_WALLPAPERS,
    )
    val selectFailedMessage = stringResource(KMR.strings.novel_wallpaper_select_failed)

    val currentOnImportingChange by rememberUpdatedState(onImportingChange)
    val currentOnOpacityPreview by rememberUpdatedState(onOpacityPreview)
    val currentOnPreviewingChange by rememberUpdatedState(onPreviewingChange)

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

    val choose = rememberLauncherForActivityResult(
        contract = object : ActivityResultContracts.GetMultipleContents() {
            override fun createIntent(context: Context, input: String): Intent =
                Intent.createChooser(super.createIntent(context, input), null)
        },
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            currentOnImportingChange(true)
            // Use the reader's scope so closing the Appearance sheet does not
            // cancel the internal copies halfway through.
            importScope.launch {
                try {
                    val result = try {
                        settings.importWallpapers(uris)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    if (result == null) {
                        Toast.makeText(context, importFailedMessage, Toast.LENGTH_SHORT).show()
                    } else {
                        if (result.importedCount > 0) currentOnOpacityPreview(null)
                        val total = result.totalCount
                        when {
                            result.importedCount > 0 && result.errorCount > 0 ->
                                Toast.makeText(
                                    context,
                                    context.contextStringResource(
                                        KMR.strings.novel_wallpaper_import_partial,
                                        result.importedCount,
                                        total,
                                    ),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            result.importedCount == 0 && total > 0 && result.limitReachedCount == total ->
                                Toast.makeText(context, limitReachedMessage, Toast.LENGTH_SHORT).show()
                            result.importedCount == 0 && total > 0 && result.tooLargeCount == total ->
                                Toast.makeText(context, tooLargeMessage, Toast.LENGTH_SHORT).show()
                            result.importedCount == 0 && total > 0 && result.invalidCount == total ->
                                Toast.makeText(context, invalidImageMessage, Toast.LENGTH_SHORT).show()
                            result.importedCount == 0 ->
                                Toast.makeText(context, importFailedMessage, Toast.LENGTH_SHORT).show()
                        }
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

    val selectWallpaper: (String) -> Unit = { fileName ->
        currentOnOpacityPreview(null)
        importScope.launch {
            try {
                settings.setActiveWallpaper(fileName)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Toast.makeText(context, selectFailedMessage, Toast.LENGTH_SHORT).show()
            }
        }
    }

    val deleteWallpaper: (String) -> Unit = { fileName ->
        currentOnOpacityPreview(null)
        importScope.launch {
            try {
                settings.removeWallpaper(fileName)
                WallpaperContrastSampler.evict(fileName)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Toast.makeText(context, removeFailedMessage, Toast.LENGTH_SHORT).show()
            }
        }
    }

    val hasStoredWallpaper = activeUri.isNotBlank()
    val hasWallpaper = hasStoredWallpaper && !wallpaperFailed
    val liveAlpha = (slider / 100f).coerceIn(0f, 1f)

    Column(modifier = Modifier.fillMaxWidth()) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = SettingsItemsPaddings.Horizontal, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "wallpaper_none") {
                WallpaperNoneCard(
                    label = stringResource(KMR.strings.novel_wallpaper_none),
                    themeBackgroundColor = themeBackgroundColor,
                    themeTextColor = themeTextColor,
                    selected = activeName.isBlank(),
                    onClick = { selectWallpaper("") },
                )
            }
            itemsIndexed(wallpapers, key = { _, fileName -> fileName }) { index, fileName ->
                WallpaperPreviewCard(
                    fileName = fileName,
                    label = stringResource(KMR.strings.novel_wallpaper_indexed, index + 1),
                    selected = activeName == fileName,
                    liveAlpha = liveAlpha,
                    themeBackgroundColor = themeBackgroundColor,
                    themeTextColor = themeTextColor,
                    onSelect = { selectWallpaper(fileName) },
                    onDelete = { deleteWallpaper(fileName) },
                )
            }
            item(key = "wallpaper_add") {
                AddWallpaperButton(
                    importing = importing,
                    onClick = { choose.launch("image/*") },
                )
            }
        }

        if (hasStoredWallpaper && wallpaperFailed) {
            Text(
                text = loadFailedMessage,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = SettingsItemsPaddings.Horizontal, vertical = 4.dp),
            )
        }

        if (hasWallpaper) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = SettingsItemsPaddings.Horizontal, vertical = 4.dp),
            ) {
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
}

@Composable
private fun WallpaperNoneCard(
    label: String,
    themeBackgroundColor: Int,
    themeTextColor: Int,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val effectiveBackground = remember(themeBackgroundColor) {
        opaqueReaderBackground(Color(themeBackgroundColor))
    }
    val effectiveTextColor = remember(themeTextColor) { Color(themeTextColor) }
    Column(
        modifier = Modifier.width(72.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(effectiveBackground)
                .border(
                    width = if (selected) 2.5.dp else 1.dp,
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                    shape = RoundedCornerShape(12.dp),
                )
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "Aa",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = effectiveTextColor,
                maxLines = 1,
            )
            if (selected) {
                Icon(
                    imageVector = Icons.Filled.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(16.dp)
                        .background(MaterialTheme.colorScheme.surface, CircleShape),
                )
            }
        }
        WallpaperCardLabel(text = label, selected = selected)
    }
}

@Composable
private fun WallpaperPreviewCard(
    fileName: String,
    label: String,
    selected: Boolean,
    liveAlpha: Float,
    themeBackgroundColor: Int,
    themeTextColor: Int,
    onSelect: () -> Unit,
    onDelete: () -> Unit,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val uri = remember(fileName) { ReaderWallpaperStore.uriFor(context, fileName) }
    val effectiveBackground = remember(themeBackgroundColor) {
        opaqueReaderBackground(Color(themeBackgroundColor))
    }
    var sampledPixels by remember(fileName, uri) { mutableStateOf<IntArray?>(null) }
    var cardFailed by remember(fileName, uri) { mutableStateOf(uri.isBlank()) }
    var showMenu by remember(fileName) { mutableStateOf(false) }

    LaunchedEffect(fileName, uri) {
        sampledPixels = if (uri.isBlank()) {
            null
        } else {
            WallpaperContrastSampler.sample(context, fileName, uri)
        }
    }

    val ratio = remember(sampledPixels, themeBackgroundColor, themeTextColor, liveAlpha) {
        sampledPixels?.let { pixels ->
            worstCaseWallpaperContrast(
                sampledPixels = pixels,
                themeBackgroundColor = themeBackgroundColor,
                themeTextColor = themeTextColor,
                wallpaperOpacity = liveAlpha,
            )
        }
    }
    val thumbnailAlpha = if (selected) liveAlpha else 1f

    Column(
        modifier = Modifier.width(72.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(effectiveBackground)
                .border(
                    width = if (selected) 2.5.dp else 1.dp,
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                    shape = RoundedCornerShape(12.dp),
                )
                .combinedClickable(
                    onClick = onSelect,
                    onLongClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        showMenu = true
                    },
                ),
        ) {
            if (uri.isNotBlank()) {
                AsyncImage(
                    model = Uri.parse(uri),
                    contentDescription = label,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = thumbnailAlpha },
                    onError = { cardFailed = true },
                    onSuccess = { cardFailed = false },
                )
            }
            if (uri.isBlank() || cardFailed) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.errorContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(KMR.strings.novel_wallpaper_card_error),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(2.dp),
                    )
                }
            }
            if (selected) {
                Icon(
                    imageVector = Icons.Filled.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(16.dp)
                        .background(MaterialTheme.colorScheme.surface, CircleShape),
                )
            }
            if (uri.isNotBlank() && !cardFailed) {
                ratio?.let { value ->
                    val goodContrast = value >= 4.5
                    Surface(
                        shape = CircleShape,
                        color = (if (goodContrast) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.errorContainer
                        }).copy(alpha = 1f),
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(3.dp),
                    ) {
                        Text(
                            text = "%.1f:1".format(value),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 9.sp,
                                lineHeight = 10.sp,
                            ),
                            color = (if (goodContrast) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onErrorContainer
                            }).copy(alpha = 1f),
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                            maxLines = 1,
                        )
                    }
                }
            }
            DropdownMenu(
                expanded = showMenu,
                onDismissRequest = { showMenu = false },
            ) {
                DropdownMenuItem(
                    text = {
                        Text(
                            stringResource(MR.strings.action_delete),
                            color = MaterialTheme.colorScheme.error,
                        )
                    },
                    onClick = {
                        showMenu = false
                        onDelete()
                    },
                )
            }
        }
        WallpaperCardLabel(text = label, selected = selected)
    }
}

@Composable
private fun WallpaperCardLabel(text: String, selected: Boolean) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun AddWallpaperButton(
    importing: Boolean,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier.width(64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                .clickable(enabled = !importing, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            if (importing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                )
            } else {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = stringResource(KMR.strings.novel_wallpaper_add),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
        Text(
            text = stringResource(KMR.strings.novel_wallpaper_add),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}
