package chimahon.novel.ui.reader

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import chimahon.novel.data.CustomReaderTheme
import chimahon.novel.data.FontManager
import chimahon.novel.data.NovelProgressFormat
import chimahon.novel.data.NovelTapHudZone
import chimahon.novel.data.StatisticsAutostartMode
import chimahon.novel.data.Theme
import com.github.skydoves.colorpicker.compose.AlphaSlider
import com.github.skydoves.colorpicker.compose.BrightnessSlider
import com.github.skydoves.colorpicker.compose.HsvColorPicker
import com.github.skydoves.colorpicker.compose.rememberColorPickerController
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.components.TabbedDialog
import eu.kanade.presentation.components.TabbedDialogPaddings
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.components.CheckboxItem
import tachiyomi.presentation.core.components.HeadingItem
import tachiyomi.presentation.core.components.SelectItem
import tachiyomi.presentation.core.components.SettingsChipRow
import tachiyomi.presentation.core.components.SettingsItemsPaddings
import tachiyomi.presentation.core.components.Pill
import tachiyomi.presentation.core.components.SliderItem
import tachiyomi.presentation.core.components.material.Slider
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.math.roundToInt

internal enum class PreviewSlider {
    FONT_SIZE,
    LINE_HEIGHT,
    WALLPAPER_OPACITY,
    HORIZONTAL_PADDING,
    VERTICAL_PADDING,
    CHARACTER_SPACING,
    PARAGRAPH_SPACING,
    TAP_ZONE,
}

@Composable
fun AppearanceSheet(
    viewModel: ReaderViewModel,
    additionalSettings: @Composable ColumnScope.() -> Unit = {},
    onPreviewStateChanged: (hideHud: Boolean, showTapZones: Boolean) -> Unit = { _, _ -> },
    onWallpaperOpacityPreview: (Float?) -> Unit = {},
    onDismiss: () -> Unit,
    wallpaperFailed: Boolean = false,
    wallpaperImporting: Boolean = false,
    onWallpaperImportingChange: (Boolean) -> Unit = {},
    wallpaperImportScope: CoroutineScope? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val wallpaperScope = wallpaperImportScope ?: scope

    var importedFonts by remember { mutableStateOf(FontManager.getImportedFonts(context)) }
    val allFonts = remember(importedFonts) { FontManager.defaultFonts + importedFonts }

    var activePreviewSlider by remember { mutableStateOf<PreviewSlider?>(null) }
    val isPreviewing = activePreviewSlider != null
    val isAdjustingTapZone = activePreviewSlider == PreviewSlider.TAP_ZONE
    val onPreviewChange: (PreviewSlider, Boolean) -> Unit = { slider, active ->
        activePreviewSlider = when {
            active -> slider
            activePreviewSlider == slider -> null
            else -> activePreviewSlider
        }
    }
    LaunchedEffect(isPreviewing, isAdjustingTapZone) {
        onPreviewStateChanged(isPreviewing, isAdjustingTapZone)
    }
    DisposableEffect(Unit) {
        onDispose { onPreviewStateChanged(false, false) }
    }
    val chromeAlpha by animateFloatAsState(
        targetValue = if (isPreviewing) 0f else 1f,
        animationSpec = tween(durationMillis = 150),
        label = "sheetChromeAlpha",
    )

    var isImporting by remember { mutableStateOf(false) }
    var showCustomThemeDialog by remember { mutableStateOf(false) }
    var draftThemeName by remember { mutableStateOf("") }
    var draftBackgroundColor by remember { mutableIntStateOf(viewModel.customBackgroundColor) }
    var draftTextColor by remember { mutableIntStateOf(viewModel.customTextColor) }
    var draftBackgroundInput by remember { mutableStateOf(colorToHex(viewModel.customBackgroundColor)) }
    var draftTextInput by remember { mutableStateOf(colorToHex(viewModel.customTextColor)) }
    var renameTarget by remember { mutableStateOf<CustomReaderTheme?>(null) }
    var deleteTarget by remember { mutableStateOf<CustomReaderTheme?>(null) }
    var renameInput by remember { mutableStateOf("") }

    val fontPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        uri?.let {
            isImporting = true
            scope.launch {
                val success = FontManager.importFont(context, it)
                if (success) {
                    importedFonts = FontManager.getImportedFonts(context)
                }
                isImporting = false
            }
        }
    }

    val tabTitles = persistentListOf(
        stringResource(KMR.strings.novel_tab_appearance),
        stringResource(KMR.strings.novel_tab_layout),
        stringResource(KMR.strings.novel_tab_general),
    )
    val pagerState = rememberPagerState { tabTitles.size }

    BoxWithConstraints {
        TabbedDialog(
            modifier = Modifier.heightIn(max = maxHeight * 0.78f),
            onDismissRequest = onDismiss,
            tabTitles = tabTitles,
            pagerState = pagerState,
            enableSwipeDismiss = !isPreviewing,
            chromeAlpha = chromeAlpha,
        ) { page ->
            val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
            LaunchedEffect(isPreviewing) {
                dialogWindow?.setDimAmount(if (isPreviewing) 0f else 0.5f)
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState(), enabled = !isPreviewing)
                    .padding(vertical = TabbedDialogPaddings.Vertical),
            ) {
                when (page) {
                    0 -> AppearanceTab(
                        viewModel = viewModel,
                        allFonts = allFonts,
                        importedFonts = importedFonts,
                        isImporting = isImporting,
                        activePreviewSlider = activePreviewSlider,
                        chromeAlpha = chromeAlpha,
                        onPreviewChange = onPreviewChange,
                        onImportFont = {
                            fontPickerLauncher.launch(
                                arrayOf("application/font-ttf", "application/x-font-ttf", "font/ttf", "application/octet-stream"),
                            )
                        },
                        onDeleteFont = { font ->
                            FontManager.deleteFont(context, font)
                            importedFonts = FontManager.getImportedFonts(context)
                            viewModel.updateSelectedFont(FontManager.defaultFonts.first())
                        },
                        onAddTheme = {
                            draftThemeName = ""
                            draftBackgroundColor = viewModel.customBackgroundColor
                            draftTextColor = viewModel.customTextColor
                            draftBackgroundInput = colorToHex(viewModel.customBackgroundColor)
                            draftTextInput = colorToHex(viewModel.customTextColor)
                            showCustomThemeDialog = true
                        },
                        onRenameTheme = { theme ->
                            renameTarget = theme
                            renameInput = theme.name
                        },
                        onDeleteTheme = { theme -> deleteTarget = theme },
                        onWallpaperOpacityPreview = onWallpaperOpacityPreview,
                        wallpaperFailed = wallpaperFailed,
                        wallpaperImporting = wallpaperImporting,
                        onWallpaperImportingChange = onWallpaperImportingChange,
                        wallpaperImportScope = wallpaperScope,
                    )

                    1 -> LayoutTab(
                        viewModel = viewModel,
                        activePreviewSlider = activePreviewSlider,
                        chromeAlpha = chromeAlpha,
                        onPreviewChange = onPreviewChange,
                    )

                    2 -> GeneralTab(
                        viewModel = viewModel,
                        activePreviewSlider = activePreviewSlider,
                        chromeAlpha = chromeAlpha,
                        onPreviewChange = onPreviewChange,
                        additionalSettings = additionalSettings,
                    )
                }
            }
        }
    }

    if (showCustomThemeDialog) {
        CustomThemeDialog(
            themeName = draftThemeName,
            backgroundColor = draftBackgroundColor,
            textColor = draftTextColor,
            backgroundColorInput = draftBackgroundInput,
            textColorInput = draftTextInput,
            onThemeNameChange = { draftThemeName = it },
            onBackgroundColorInputChange = { input ->
                draftBackgroundInput = input
                parseColorInput(input)?.let { draftBackgroundColor = it }
            },
            onTextColorInputChange = { input ->
                draftTextInput = input
                parseColorInput(input)?.let { draftTextColor = it }
            },
            onDismiss = { showCustomThemeDialog = false },
            onConfirm = {
                viewModel.addCustomTheme(
                    CustomReaderTheme(
                        name = draftThemeName,
                        backgroundColor = draftBackgroundColor,
                        textColor = draftTextColor,
                    ),
                )
                showCustomThemeDialog = false
            },
        )
    }

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text(stringResource(KMR.strings.novel_theme_rename_title)) },
            text = {
                OutlinedTextField(
                    value = renameInput,
                    onValueChange = { renameInput = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(stringResource(KMR.strings.novel_theme_name_label)) },
                    placeholder = { Text(stringResource(KMR.strings.novel_theme_name_placeholder)) },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.renameCustomTheme(target, renameInput)
                        renameTarget = null
                    },
                    enabled = renameInput.isNotBlank(),
                ) { Text(stringResource(KMR.strings.novel_action_rename)) }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text(stringResource(MR.strings.action_cancel)) }
            },
        )
    }

    deleteTarget?.let { target ->
        val displayName = target.name.ifBlank { stringResource(KMR.strings.novel_theme_custom) }
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(KMR.strings.novel_theme_delete_title)) },
            text = { Text(stringResource(KMR.strings.novel_theme_delete_confirm, displayName)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteCustomTheme(target)
                        deleteTarget = null
                    },
                ) { Text(stringResource(MR.strings.action_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text(stringResource(MR.strings.action_cancel)) }
            },
        )
    }
}

@Composable
private fun AppearanceTab(
    viewModel: ReaderViewModel,
    allFonts: List<String>,
    importedFonts: List<String>,
    isImporting: Boolean,
    activePreviewSlider: PreviewSlider?,
    chromeAlpha: Float,
    onPreviewChange: (PreviewSlider, Boolean) -> Unit,
    onImportFont: () -> Unit,
    onDeleteFont: (String) -> Unit,
    onAddTheme: () -> Unit,
    onRenameTheme: (CustomReaderTheme) -> Unit,
    onDeleteTheme: (CustomReaderTheme) -> Unit,
    onWallpaperOpacityPreview: (Float?) -> Unit,
    wallpaperFailed: Boolean,
    wallpaperImporting: Boolean,
    onWallpaperImportingChange: (Boolean) -> Unit,
    wallpaperImportScope: CoroutineScope,
) {
    val isSystemDark = isSystemInDarkTheme()
    val (wallpaperThemeBackground, wallpaperThemeText) = remember(
        viewModel.theme,
        viewModel.systemLightSepia,
        viewModel.customBackgroundColor,
        viewModel.customTextColor,
        isSystemDark,
    ) {
        resolveReaderThemeColors(
            theme = viewModel.theme,
            systemLightSepia = viewModel.systemLightSepia,
            isSystemDark = isSystemDark,
            customBackgroundColor = viewModel.customBackgroundColor,
            customTextColor = viewModel.customTextColor,
        )
    }

    Column(modifier = Modifier.graphicsLayer { alpha = chromeAlpha }) {
        HeadingItem(MR.strings.pref_reader_theme)

        val currentCustomTheme = viewModel.customThemes.find {
            it.backgroundColor == viewModel.customBackgroundColor && it.textColor == viewModel.customTextColor
        } ?: CustomReaderTheme(
            backgroundColor = viewModel.customBackgroundColor,
            textColor = viewModel.customTextColor,
        )
        val customThemeChoices = remember(
            viewModel.customThemes,
            viewModel.theme,
            viewModel.customBackgroundColor,
            viewModel.customTextColor,
        ) {
            if (viewModel.theme == Theme.CUSTOM && currentCustomTheme !in viewModel.customThemes) {
                listOf(currentCustomTheme) + viewModel.customThemes
            } else {
                viewModel.customThemes
            }
        }

        LazyRow(
            contentPadding = PaddingValues(horizontal = SettingsItemsPaddings.Horizontal, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            itemsIndexed(readerThemeOptions) { _, option ->
                ReaderThemeSwatchButton(
                    label = stringResource(option.labelRes),
                    backgroundColor = option.backgroundColor,
                    textColor = option.textColor,
                    splitBackgroundColor = option.splitBackgroundColor,
                    selected = viewModel.theme == option.theme,
                    onClick = { viewModel.updateTheme(option.theme) },
                )
            }
            itemsIndexed(customThemeChoices) { index, customTheme ->
                ReaderThemeSwatchButton(
                    label = customTheme.name.ifBlank {
                        stringResource(KMR.strings.novel_theme_custom_indexed, index + 1)
                    },
                    backgroundColor = customTheme.backgroundColor,
                    textColor = customTheme.textColor,
                    selected = viewModel.theme == Theme.CUSTOM &&
                        viewModel.customBackgroundColor == customTheme.backgroundColor &&
                        viewModel.customTextColor == customTheme.textColor,
                    onClick = { viewModel.applyCustomTheme(customTheme) },
                    onLongClick = { onRenameTheme(customTheme) },
                    onDeleteClick = { onDeleteTheme(customTheme) },
                )
            }
            item {
                AddThemeButton(onClick = onAddTheme)
            }
        }

        if (viewModel.theme == Theme.SYSTEM) {
            CheckboxItem(
                label = stringResource(KMR.strings.novel_system_uses_sepia),
                checked = viewModel.systemLightSepia,
                onClick = { viewModel.updateSystemLightSepia(!viewModel.systemLightSepia) },
            )
        }

        HeadingItem(KMR.strings.novel_wallpaper_title)
    }

    ReaderWallpaperControls(
        settings = viewModel.settings,
        themeBackgroundColor = wallpaperThemeBackground,
        themeTextColor = wallpaperThemeText,
        importScope = wallpaperImportScope,
        activePreviewSlider = activePreviewSlider,
        chromeAlpha = chromeAlpha,
        onPreviewChange = onPreviewChange,
        wallpaperFailed = wallpaperFailed,
        importing = wallpaperImporting,
        onImportingChange = onWallpaperImportingChange,
        onOpacityPreview = onWallpaperOpacityPreview,
    )

    Column(modifier = Modifier.graphicsLayer { alpha = chromeAlpha }) {
        HeadingItem(KMR.strings.novel_typography)

        val selectedFontIndex = allFonts.indexOf(viewModel.selectedFont).coerceAtLeast(0)
        SelectItem(
            label = stringResource(KMR.strings.novel_font_family),
            options = allFonts.toTypedArray(),
            selectedIndex = selectedFontIndex,
            onSelect = { index -> viewModel.updateSelectedFont(allFonts[index]) },
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = SettingsItemsPaddings.Horizontal, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = onImportFont,
                modifier = Modifier.weight(1f),
                enabled = !isImporting,
            ) {
                if (isImporting) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Text(stringResource(KMR.strings.novel_import_font))
                }
            }
            if (importedFonts.contains(viewModel.selectedFont)) {
                OutlinedButton(
                    onClick = { onDeleteFont(viewModel.selectedFont) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Text(stringResource(KMR.strings.novel_delete_font))
                }
            }
        }
    }

    val fontSizeHalfSteps = (viewModel.fontSize * 2.0).roundToInt().coerceIn(24, 144)
    PreviewSliderItem(
        id = PreviewSlider.FONT_SIZE,
        activePreviewSlider = activePreviewSlider,
        chromeAlpha = chromeAlpha,
        value = fontSizeHalfSteps,
        valueRange = 24..144,
        label = stringResource(KMR.strings.novel_font_size),
        valueString = if (fontSizeHalfSteps % 2 == 0) "${fontSizeHalfSteps / 2}px" else "${fontSizeHalfSteps / 2.0}px",
        onChange = { viewModel.updateFontSize(it / 2.0) },
        onPreviewChange = onPreviewChange,
    )

    val lineHeightSteps = (viewModel.lineHeight * 20.0).roundToInt().coerceIn(20, 50)
    PreviewSliderItem(
        id = PreviewSlider.LINE_HEIGHT,
        activePreviewSlider = activePreviewSlider,
        chromeAlpha = chromeAlpha,
        value = lineHeightSteps,
        valueRange = 20..50,
        label = stringResource(KMR.strings.novel_line_height),
        valueString = "%.2f".format(lineHeightSteps / 20.0),
        onChange = { viewModel.updateLineHeight(it / 20.0) },
        onPreviewChange = onPreviewChange,
    )

    Box(modifier = Modifier.graphicsLayer { alpha = chromeAlpha }) {
        CheckboxItem(
            label = stringResource(KMR.strings.novel_hide_furigana),
            checked = viewModel.hideFurigana,
            onClick = { viewModel.updateHideFurigana(!viewModel.hideFurigana) },
        )
    }
}

@Composable
private fun LayoutTab(
    viewModel: ReaderViewModel,
    activePreviewSlider: PreviewSlider?,
    chromeAlpha: Float,
    onPreviewChange: (PreviewSlider, Boolean) -> Unit,
) {
    Column(modifier = Modifier.graphicsLayer { alpha = chromeAlpha }) {
        SettingsChipRow(KMR.strings.novel_mode) {
            FilterChip(
                selected = !viewModel.continuousMode,
                onClick = { viewModel.updateContinuousMode(false) },
                label = { Text(stringResource(KMR.strings.novel_mode_paginated)) },
            )
            FilterChip(
                selected = viewModel.continuousMode,
                onClick = { viewModel.updateContinuousMode(true) },
                label = { Text(stringResource(KMR.strings.novel_mode_continuous)) },
            )
        }

        SettingsChipRow(KMR.strings.novel_writing_mode) {
            FilterChip(
                selected = viewModel.verticalWriting,
                onClick = { viewModel.updateVerticalWriting(true) },
                label = { Text(stringResource(KMR.strings.novel_writing_vertical)) },
            )
            FilterChip(
                selected = !viewModel.verticalWriting && !viewModel.rtlReading,
                onClick = {
                    viewModel.updateVerticalWriting(false)
                    viewModel.updateRtlReading(false)
                },
                label = { Text(stringResource(KMR.strings.novel_writing_horizontal)) },
            )
            FilterChip(
                selected = !viewModel.verticalWriting && viewModel.rtlReading,
                onClick = { viewModel.updateRtlReading(true) },
                label = { Text("RTL") },
            )
        }

        HeadingItem(KMR.strings.novel_margins)
    }

    val hPadSteps = (viewModel.horizontalPadding * 2.0).roundToInt().coerceIn(0, 100)
    PreviewSliderItem(
        id = PreviewSlider.HORIZONTAL_PADDING,
        activePreviewSlider = activePreviewSlider,
        chromeAlpha = chromeAlpha,
        value = hPadSteps,
        valueRange = 0..100,
        label = stringResource(KMR.strings.novel_horizontal_padding),
        valueString = if (hPadSteps % 2 == 0) "${hPadSteps / 2}%" else "${hPadSteps / 2.0}%",
        onChange = { viewModel.updateHorizontalPadding(it / 2.0) },
        onPreviewChange = onPreviewChange,
    )

    val vPadSteps = (viewModel.verticalPadding * 2.0).roundToInt().coerceIn(0, 100)
    PreviewSliderItem(
        id = PreviewSlider.VERTICAL_PADDING,
        activePreviewSlider = activePreviewSlider,
        chromeAlpha = chromeAlpha,
        value = vPadSteps,
        valueRange = 0..100,
        label = stringResource(KMR.strings.novel_vertical_padding),
        valueString = if (vPadSteps % 2 == 0) "${vPadSteps / 2}%" else "${vPadSteps / 2.0}%",
        onChange = { viewModel.updateVerticalPadding(it / 2.0) },
        onPreviewChange = onPreviewChange,
    )

    Column(modifier = Modifier.graphicsLayer { alpha = chromeAlpha }) {
        CheckboxItem(
            label = stringResource(KMR.strings.novel_advanced),
            checked = viewModel.layoutAdvanced,
            onClick = { viewModel.updateLayoutAdvanced(!viewModel.layoutAdvanced) },
        )

        if (viewModel.layoutAdvanced) {
            CheckboxItem(
                label = stringResource(KMR.strings.novel_avoid_page_break),
                checked = viewModel.avoidPageBreak,
                onClick = { viewModel.updateAvoidPageBreak(!viewModel.avoidPageBreak) },
            )
            CheckboxItem(
                label = stringResource(KMR.strings.novel_justify_text),
                checked = viewModel.justifyText,
                onClick = { viewModel.updateJustifyText(!viewModel.justifyText) },
            )
        }
    }

    if (viewModel.layoutAdvanced) {
        val charSteps = (viewModel.characterSpacing * 20.0).roundToInt().coerceIn(0, 10)
        PreviewSliderItem(
            id = PreviewSlider.CHARACTER_SPACING,
            activePreviewSlider = activePreviewSlider,
            chromeAlpha = chromeAlpha,
            value = charSteps,
            valueRange = 0..10,
            label = stringResource(KMR.strings.novel_character_spacing),
            valueString = "%.2f".format(charSteps / 20.0),
            onChange = { viewModel.updateCharacterSpacing(it / 20.0) },
            onPreviewChange = onPreviewChange,
        )

        val paraSteps = (viewModel.paragraphSpacing * 20.0).roundToInt().coerceIn(0, 40)
        PreviewSliderItem(
            id = PreviewSlider.PARAGRAPH_SPACING,
            activePreviewSlider = activePreviewSlider,
            chromeAlpha = chromeAlpha,
            value = paraSteps,
            valueRange = 0..40,
            label = stringResource(KMR.strings.novel_paragraph_spacing),
            valueString = "%.2f em".format(paraSteps / 20.0),
            onChange = { viewModel.updateParagraphSpacing(it / 20.0) },
            onPreviewChange = onPreviewChange,
        )
    }
}

@Composable
private fun GeneralTab(
    viewModel: ReaderViewModel,
    activePreviewSlider: PreviewSlider?,
    chromeAlpha: Float,
    onPreviewChange: (PreviewSlider, Boolean) -> Unit,
    additionalSettings: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = Modifier.graphicsLayer { alpha = chromeAlpha }) {
        HeadingItem(KMR.strings.novel_controls)

        CheckboxItem(
            label = stringResource(KMR.strings.novel_keep_screen_on),
            checked = viewModel.keepScreenOn,
            onClick = { viewModel.updateKeepScreenOn(!viewModel.keepScreenOn) },
        )

        SettingsChipRow(KMR.strings.novel_tap_hud_zone) {
            listOf(
                NovelTapHudZone.EDGES to KMR.strings.novel_tap_hud_edges,
                NovelTapHudZone.CENTER to KMR.strings.novel_tap_hud_center,
                NovelTapHudZone.BOTH to KMR.strings.novel_tap_hud_both,
            ).forEach { (zone, labelRes) ->
                FilterChip(
                    selected = viewModel.tapHudZone == zone,
                    onClick = { viewModel.updateTapHudZone(zone) },
                    label = { Text(stringResource(labelRes)) },
                )
            }
        }
    }

    PreviewSliderItem(
        id = PreviewSlider.TAP_ZONE,
        activePreviewSlider = activePreviewSlider,
        chromeAlpha = chromeAlpha,
        value = viewModel.tapZonePercent.coerceIn(0, 40),
        valueRange = 0..40,
        label = stringResource(KMR.strings.novel_tap_zone_size),
        valueString = "${viewModel.tapZonePercent}%",
        onChange = { viewModel.updateTapZonePercent(it) },
        onPreviewChange = onPreviewChange,
    )

    Column(modifier = Modifier.graphicsLayer { alpha = chromeAlpha }) {
        CheckboxItem(
            label = stringResource(KMR.strings.novel_invert_tap_zones),
            checked = viewModel.invertTapZones,
            onClick = { viewModel.updateInvertTapZones(!viewModel.invertTapZones) },
        )

        HeadingItem(KMR.strings.novel_progress_bar)

        CheckboxItem(
            label = stringResource(KMR.strings.novel_show_progress_bar),
            checked = viewModel.showPageNumber,
            onClick = { viewModel.updateShowPageNumber(!viewModel.showPageNumber) },
        )

        if (viewModel.showPageNumber) {
            FlowRow(
                modifier = Modifier.padding(
                    horizontal = SettingsItemsPaddings.Horizontal,
                    vertical = 2.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = viewModel.progressFormat == NovelProgressFormat.PAGES,
                    onClick = { viewModel.updateProgressFormat(NovelProgressFormat.PAGES) },
                    label = { Text(stringResource(KMR.strings.novel_progress_pages)) },
                )
                FilterChip(
                    selected = viewModel.progressFormat == NovelProgressFormat.CHARACTERS,
                    onClick = { viewModel.updateProgressFormat(NovelProgressFormat.CHARACTERS) },
                    label = { Text(stringResource(KMR.strings.novel_progress_characters)) },
                )
            }
            FlowRow(
                modifier = Modifier.padding(
                    start = SettingsItemsPaddings.Horizontal,
                    end = SettingsItemsPaddings.Horizontal,
                    bottom = SettingsItemsPaddings.Vertical,
                ),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = viewModel.showProgressPercentage,
                    onClick = { viewModel.updateShowProgressPercentage(!viewModel.showProgressPercentage) },
                    label = { Text(stringResource(KMR.strings.novel_progress_percentage)) },
                )
                FilterChip(
                    selected = viewModel.showProgressSpeed,
                    onClick = { viewModel.updateShowProgressSpeed(!viewModel.showProgressSpeed) },
                    label = { Text(stringResource(KMR.strings.novel_progress_speed)) },
                )
                FilterChip(
                    selected = viewModel.showProgressTimeLeft,
                    onClick = { viewModel.updateShowProgressTimeLeft(!viewModel.showProgressTimeLeft) },
                    label = { Text(stringResource(KMR.strings.novel_progress_time_left)) },
                )
            }
        }

        Column(content = additionalSettings)

        HeadingItem(KMR.strings.novel_eink)

        CheckboxItem(
            label = stringResource(KMR.strings.novel_eink_refresh_page),
            checked = viewModel.einkRefreshOnPageTurn,
            onClick = { viewModel.updateEinkRefreshOnPageTurn(!viewModel.einkRefreshOnPageTurn) },
        )
        CheckboxItem(
            label = stringResource(KMR.strings.novel_eink_refresh_scroll),
            checked = viewModel.einkRefreshOnScroll,
            onClick = { viewModel.updateEinkRefreshOnScroll(!viewModel.einkRefreshOnScroll) },
        )

        if (viewModel.einkRefreshOnPageTurn) {
            val durationSteps = (viewModel.einkRefreshDurationMillis / 100).coerceIn(1, 15)
            SliderItem(
                value = durationSteps,
                valueRange = 1..15,
                label = stringResource(KMR.strings.novel_eink_duration),
                valueString = "${durationSteps * 100} ms",
                onChange = { viewModel.updateEinkRefreshDurationMillis(it * 100) },
            )

            val delaySteps = (viewModel.einkRefreshDelayMillis / 100).coerceIn(0, 10)
            SliderItem(
                value = delaySteps,
                valueRange = 0..10,
                label = stringResource(KMR.strings.novel_eink_delay),
                valueString = "${delaySteps * 100} ms",
                onChange = { viewModel.updateEinkRefreshDelayMillis(it * 100) },
            )

            SliderItem(
                value = viewModel.einkRefreshPageInterval.coerceIn(1, 10),
                valueRange = 1..10,
                label = stringResource(KMR.strings.novel_eink_interval),
                valueString = "${viewModel.einkRefreshPageInterval}",
                onChange = { viewModel.updateEinkRefreshPageInterval(it) },
            )

            val einkColor = runCatching { EinkRefreshColor.valueOf(viewModel.einkRefreshColor) }
                .getOrDefault(EinkRefreshColor.BLACK)
            SettingsChipRow(KMR.strings.novel_eink_color) {
                listOf(
                    EinkRefreshColor.BLACK to KMR.strings.novel_eink_color_black,
                    EinkRefreshColor.WHITE to KMR.strings.novel_eink_color_white,
                    EinkRefreshColor.WHITE_BLACK to KMR.strings.novel_eink_color_white_black,
                ).forEach { (value, labelRes) ->
                    FilterChip(
                        selected = einkColor == value,
                        onClick = { viewModel.updateEinkRefreshColor(value.name) },
                        label = { Text(stringResource(labelRes)) },
                    )
                }
            }
        }

        HeadingItem(KMR.strings.novel_storage)

        val cacheSteps = (viewModel.chapterCacheSizeMb / 10).coerceIn(1, 100)
        SliderItem(
            value = cacheSteps,
            valueRange = 1..100,
            label = stringResource(KMR.strings.novel_chapter_cache_size),
            valueString = "${cacheSteps * 10} MB",
            onChange = { viewModel.updateChapterCacheSizeMb(it * 10) },
        )

        SettingsChipRow(KMR.strings.novel_stats_autostart) {
            listOf(
                StatisticsAutostartMode.OFF to KMR.strings.novel_stats_off,
                StatisticsAutostartMode.ON to KMR.strings.novel_stats_on_open,
                StatisticsAutostartMode.PAGETURN to KMR.strings.novel_stats_on_page_turn,
            ).forEach { (mode, labelRes) ->
                FilterChip(
                    selected = viewModel.statisticsAutostartMode == mode,
                    onClick = { viewModel.updateStatisticsAutostartMode(mode) },
                    label = { Text(stringResource(labelRes)) },
                )
            }
        }
    }
}

@Composable
internal fun PreviewSliderItem(
    id: PreviewSlider,
    activePreviewSlider: PreviewSlider?,
    chromeAlpha: Float,
    value: Int,
    valueRange: IntProgression,
    label: String,
    valueString: String,
    onChange: (Int) -> Unit,
    onPreviewChange: (PreviewSlider, Boolean) -> Unit,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val isDragged by interactionSource.collectIsDraggedAsState()
    val isAdjusting = isPressed || isDragged
    val isThisActive = activePreviewSlider == id
    val itemAlpha = if (isThisActive) 1f else chromeAlpha
    val pillAlpha = if (isThisActive) 1f - chromeAlpha else 0f
    val currentOnPreviewChange by rememberUpdatedState(onPreviewChange)

    LaunchedEffect(isAdjusting) {
        onPreviewChange(id, isAdjusting)
    }

    DisposableEffect(id) {
        onDispose {
            currentOnPreviewChange(id, false)
        }
    }

    val pillColor = MaterialTheme.colorScheme.surfaceContainerHigh
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { alpha = itemAlpha }
            .padding(horizontal = (SettingsItemsPaddings.Horizontal - 12.dp).coerceAtLeast(0.dp)),
    ) {
        // Floating pill appears behind the active slider while dragging so the rest
        // of the sheet and backdrop dim can fade out without interrupting the gesture.
        Surface(
            modifier = Modifier
                .matchParentSize()
                .graphicsLayer { alpha = pillAlpha },
            shape = RoundedCornerShape(24.dp),
            color = pillColor.copy(alpha = 0.94f),
            tonalElevation = 4.dp,
        ) {}
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = SettingsItemsPaddings.Vertical),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Pill(
                    text = valueString,
                    style = MaterialTheme.typography.bodyMedium,
                    color = pillColor,
                )
            }
            Slider(
                value = value,
                onValueChange = {
                    if (it != value) {
                        onChange(it)
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                },
                valueRange = valueRange,
                interactionSource = interactionSource,
                onValueChangeFinished = onValueChangeFinished,
            )
        }
    }
}

private data class ReaderThemeOption(
    val theme: Theme,
    val labelRes: StringResource,
    val backgroundColor: Int,
    val textColor: Int,
    val splitBackgroundColor: Int? = null,
)

private val readerThemeOptions = listOf(
    ReaderThemeOption(
        theme = Theme.SYSTEM,
        labelRes = KMR.strings.novel_theme_system,
        backgroundColor = 0xFFFFFFFF.toInt(),
        textColor = 0xFF111111.toInt(),
        splitBackgroundColor = 0xFF121212.toInt(),
    ),
    ReaderThemeOption(
        theme = Theme.LIGHT,
        labelRes = KMR.strings.novel_theme_light,
        backgroundColor = 0xFFFFFFFF.toInt(),
        textColor = 0xFF111111.toInt(),
    ),
    ReaderThemeOption(
        theme = Theme.SEPIA,
        labelRes = KMR.strings.novel_theme_sepia,
        backgroundColor = 0xFFF2E2C9.toInt(),
        textColor = 0xFF3C2C1C.toInt(),
    ),
    ReaderThemeOption(
        theme = Theme.DARK,
        labelRes = KMR.strings.novel_theme_dark,
        backgroundColor = 0xFF121212.toInt(),
        textColor = 0xFFE0E0E0.toInt(),
    ),
    ReaderThemeOption(
        theme = Theme.PURE_BLACK,
        labelRes = KMR.strings.novel_theme_amoled,
        backgroundColor = 0xFF000000.toInt(),
        textColor = 0xFFE0E0E0.toInt(),
    ),
)

internal fun colorToHex(color: Int): String = "#%08X".format(color)

internal fun parseColorInput(value: String): Int? {
    val input = value.trim()
    if (input.isEmpty()) return null
    return parseHexColor(input) ?: parseRgbColor(input)
}

internal fun parseHexColor(input: String): Int? {
    val trimmed = input.trim()
    if (trimmed.isEmpty()) return null
    val rawHex = trimmed.removePrefix("#")
    val hex = when (rawHex.length) {
        3 -> rawHex.map { "$it$it" }.joinToString("")
        6, 8 -> rawHex
        else -> return null
    }
    if (!hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
    val parsed = hex.toLongOrNull(radix = 16) ?: return null
    return when (hex.length) {
        6 -> (0xFF000000 or parsed).toInt()
        8 -> parsed.toInt()
        else -> null
    }
}

private val rgbColorRegex = Regex(
    """rgb\s*\(\s*(\d{1,3})\s*,\s*(\d{1,3})\s*,\s*(\d{1,3})\s*\)""",
    RegexOption.IGNORE_CASE,
)
private val rgbaColorRegex = Regex(
    """rgba\s*\(\s*(\d{1,3})\s*,\s*(\d{1,3})\s*,\s*(\d{1,3})\s*,\s*(\d{1,3})\s*\)""",
    RegexOption.IGNORE_CASE,
)

internal fun parseRgbColor(input: String): Int? {
    val trimmed = input.trim()
    val match = rgbColorRegex.matchEntire(trimmed) ?: rgbaColorRegex.matchEntire(trimmed) ?: return null
    val channels = match.groupValues.drop(1).map { it.toIntOrNull() ?: return null }
    if (channels.any { it !in 0..255 }) return null
    val red = channels[0]
    val green = channels[1]
    val blue = channels[2]
    val alpha = if (channels.size == 4) channels[3] else 255
    return (alpha shl 24) or (red shl 16) or (green shl 8) or blue
}

@Composable
private fun ReaderThemeSwatchButton(
    label: String,
    backgroundColor: Int,
    textColor: Int,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    onDeleteClick: (() -> Unit)? = null,
    splitBackgroundColor: Int? = null,
) {
    val haptic = LocalHapticFeedback.current
    var showMenu by remember { mutableStateOf(false) }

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
                .background(Color(backgroundColor))
                .border(
                    width = if (selected) 2.5.dp else 1.dp,
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                    shape = RoundedCornerShape(12.dp),
                )
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = if (onLongClick != null) {
                        {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            showMenu = true
                        }
                    } else null,
                ),
        ) {
            if (splitBackgroundColor != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .fillMaxHeight()
                        .fillMaxWidth(0.5f)
                        .background(Color(splitBackgroundColor)),
                )
            }
            Text(
                text = "Aa",
                modifier = Modifier.align(Alignment.Center),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium),
                color = if (splitBackgroundColor != null) {
                    MaterialTheme.colorScheme.primary
                } else {
                    Color(textColor)
                },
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
            DropdownMenu(
                expanded = showMenu,
                onDismissRequest = { showMenu = false },
            ) {
                DropdownMenuItem(
                    text = { Text(stringResource(KMR.strings.novel_action_rename)) },
                    onClick = {
                        showMenu = false
                        onLongClick?.invoke()
                    },
                )
                if (onDeleteClick != null) {
                    DropdownMenuItem(
                        text = { Text(stringResource(MR.strings.action_delete), color = MaterialTheme.colorScheme.error) },
                        onClick = {
                            showMenu = false
                            onDeleteClick()
                        },
                    )
                }
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AddThemeButton(onClick: () -> Unit) {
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
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Default.Add,
                contentDescription = stringResource(KMR.strings.novel_theme_new_title),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        Text(
            text = stringResource(KMR.strings.novel_theme_new),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

private val paperPresetColors = listOf(
    0xFFFFFFFF.toInt(),
    0xFFFBF7F0.toInt(),
    0xFFF2E2C9.toInt(),
    0xFFE8DCC4.toInt(),
    0xFFE3ECDF.toInt(),
    0xFFE2EBF2.toInt(),
    0xFF23272E.toInt(),
    0xFF1A1612.toInt(),
    0xFF121212.toInt(),
    0xFF000000.toInt(),
)

private val inkPresetColors = listOf(
    0xFF111111.toInt(),
    0xFF2C2C2E.toInt(),
    0xFF3C2C1C.toInt(),
    0xFF2B3A2E.toInt(),
    0xFF1F2D3D.toInt(),
    0xFFB8B2A6.toInt(),
    0xFFD8D8DC.toInt(),
    0xFFE0E0E0.toInt(),
    0xFFF2E2C9.toInt(),
    0xFFFFFFFF.toInt(),
)

internal fun contrastRatio(foreground: Color, background: Color): Double {
    // Judge the colors as actually painted: an opaque base behind the
    // background, then the foreground (including its alpha) over that.
    val effectiveBg = opaqueReaderBackground(background)
    val effectiveFg = foreground.compositeOver(effectiveBg)
    val l1 = maxOf(effectiveFg.luminance(), effectiveBg.luminance()).toDouble()
    val l2 = minOf(effectiveFg.luminance(), effectiveBg.luminance()).toDouble()
    return (l1 + 0.05) / (l2 + 0.05)
}

@Composable
private fun CustomThemeDialog(
    themeName: String,
    backgroundColor: Int,
    textColor: Int,
    backgroundColorInput: String,
    textColorInput: String,
    onThemeNameChange: (String) -> Unit,
    onBackgroundColorInputChange: (String) -> Unit,
    onTextColorInputChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val parsedBackgroundColor = parseColorInput(backgroundColorInput)
    val parsedTextColor = parseColorInput(textColorInput)
    val backgroundColorValid = parsedBackgroundColor != null
    val textColorValid = parsedTextColor != null
    val previewBgInt = parsedBackgroundColor ?: backgroundColor
    val previewTxtInt = parsedTextColor ?: textColor
    val previewBg = Color(previewBgInt)
    val previewTxt = Color(previewTxtInt)

    var editingTarget by remember { mutableIntStateOf(0) }
    val activeColorInt = if (editingTarget == 0) previewBgInt else previewTxtInt
    val activeInput = if (editingTarget == 0) backgroundColorInput else textColorInput
    val activeValid = if (editingTarget == 0) backgroundColorValid else textColorValid
    val onActiveInput: (String) -> Unit = { value ->
        if (editingTarget == 0) onBackgroundColorInputChange(value) else onTextColorInputChange(value)
    }

    val controller = rememberColorPickerController()
    var syncingFromInput by remember { mutableStateOf(false) }

    LaunchedEffect(editingTarget) {
        syncingFromInput = true
        controller.selectByColor(Color(activeColorInt), fromUser = false)
        syncingFromInput = false
    }

    val effectivePreviewBg = remember(previewBg) { opaqueReaderBackground(previewBg) }
    val ratio = remember(effectivePreviewBg, previewTxt) { contrastRatio(previewTxt, effectivePreviewBg) }
    val contrastGood = ratio >= 4.5
    val presets = if (editingTarget == 0) paperPresetColors else inkPresetColors

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(KMR.strings.novel_theme_new_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = effectivePreviewBg,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = themeName.ifBlank { stringResource(KMR.strings.novel_theme_custom) },
                                style = MaterialTheme.typography.titleSmall,
                                color = previewTxt,
                                maxLines = 1,
                            )
                            Surface(
                                shape = CircleShape,
                                color = if (contrastGood) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.errorContainer
                                },
                            ) {
                                Text(
                                    text = "%.1f:1".format(ratio),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (contrastGood) {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onErrorContainer
                                    },
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }
                        Text(
                            text = "吾輩は猫である。名前はまだ無い。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = previewTxt,
                        )
                        Text(
                            text = stringResource(KMR.strings.novel_theme_sample_text),
                            style = MaterialTheme.typography.bodySmall,
                            color = previewTxt.copy(alpha = previewTxt.alpha * 0.78f),
                        )
                    }
                }

                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    listOf(
                        stringResource(KMR.strings.novel_theme_background) to previewBg,
                        stringResource(KMR.strings.novel_theme_text) to previewTxt,
                    ).forEachIndexed { index, (label, swatch) ->
                        SegmentedButton(
                            selected = editingTarget == index,
                            onClick = { editingTarget = index },
                            shape = SegmentedButtonDefaults.itemShape(index = index, count = 2),
                            icon = {
                                Box(
                                    modifier = Modifier
                                        .size(14.dp)
                                        .clip(CircleShape)
                                        .background(swatch)
                                        .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
                                )
                            },
                        ) {
                            Text(label)
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    presets.forEach { preset ->
                        val selected = (activeColorInt and 0x00FFFFFF) == (preset and 0x00FFFFFF)
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(Color(preset))
                                .border(
                                    width = if (selected) 2.5.dp else 1.dp,
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                    shape = CircleShape,
                                )
                                .clickable {
                                    syncingFromInput = true
                                    onActiveInput(colorToHex(preset))
                                    controller.selectByColor(Color(preset), fromUser = false)
                                    syncingFromInput = false
                                },
                        )
                    }
                }

                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    HsvColorPicker(
                        modifier = Modifier.size(190.dp),
                        controller = controller,
                        initialColor = Color(activeColorInt),
                        onColorChanged = { envelope ->
                            if (envelope.fromUser && !syncingFromInput) {
                                onActiveInput(colorToHex(envelope.color.toArgb()))
                            }
                        },
                    )
                }

                BrightnessSlider(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(24.dp),
                    controller = controller,
                    borderRadius = 12.dp,
                    initialColor = Color(activeColorInt),
                )

                AlphaSlider(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(24.dp),
                    controller = controller,
                    borderRadius = 12.dp,
                    initialColor = Color(activeColorInt),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = themeName,
                        onValueChange = onThemeNameChange,
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        label = { Text(stringResource(KMR.strings.novel_theme_name_label)) },
                    )
                    OutlinedTextField(
                        value = activeInput,
                        onValueChange = { value ->
                            onActiveInput(value)
                            parseColorInput(value)?.let { parsed ->
                                syncingFromInput = true
                                controller.selectByColor(Color(parsed), fromUser = false)
                                syncingFromInput = false
                            }
                        },
                        modifier = Modifier.width(146.dp),
                        singleLine = true,
                        label = { Text(stringResource(KMR.strings.novel_theme_hex)) },
                        placeholder = { Text("#AARRGGBB") },
                        isError = !activeValid,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                enabled = backgroundColorValid && textColorValid,
            ) {
                Text(stringResource(MR.strings.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(MR.strings.action_cancel))
            }
        },
    )
}
