package eu.kanade.tachiyomi.ui.dictionary

import android.graphics.Bitmap
import android.util.TypedValue
import android.widget.TextView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import chimahon.ocr.OcrHitTester
import chimahon.ocr.OcrNormalizedBounds
import eu.kanade.tachiyomi.ui.dictionary.compose.launchProcessTextAction
import eu.kanade.tachiyomi.ui.dictionary.compose.launchShareText
import eu.kanade.tachiyomi.ui.dictionary.compose.queryProcessTextActions
import eu.kanade.tachiyomi.ui.reader.viewer.OcrTextBlock
import eu.kanade.tachiyomi.ui.reader.viewer.orderedLineIndices

data class OcrSelection(
    val block: OcrTextBlock,
    val lookupString: String,
    val sentence: String,
    val sentenceOffset: Int,
    val anchorX: Float,
    val anchorY: Float,
    val anchorWidth: Float,
    val anchorHeight: Float,
)

data class OcrSelectionPanelState(
    val text: String,
    val anchorX: Float,
    val anchorY: Float,
    val anchorWidth: Float,
    val anchorHeight: Float,
)

private val borderColor = Color(0, 170, 255, 180)

@Composable
fun OcrBlockCanvas(
    blocks: List<OcrTextBlock>,
    boxScaleX: Float,
    boxScaleY: Float,
    activeBlock: OcrTextBlock?,
    activeMatchCount: Int,
    activeMatchOffset: Int,
    selection: OcrSelection?,
    onBlockTapped: (OcrTextBlock, Float, Float) -> Unit,
    onEmptyTap: () -> Unit,
    modifier: Modifier = Modifier,
    showBoxes: Boolean = true,
    onBlockLongPressed: ((OcrTextBlock, Float, Float, Float, Float) -> Unit)? = null,
) {
    val highlightColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
    val currentOnBlockTapped by rememberUpdatedState(onBlockTapped)
    val currentOnEmptyTap by rememberUpdatedState(onEmptyTap)
    val currentOnBlockLongPressed by rememberUpdatedState(onBlockLongPressed)

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(blocks, boxScaleX, boxScaleY, onBlockLongPressed != null) {
                fun hitBlock(offset: Offset): OcrTextBlock? {
                    val x = offset.x / size.width
                    val y = offset.y / size.height
                    return blocks.mapNotNull { block ->
                        block.screenLookupLineHit(x, y, size.width.toFloat(), size.height.toFloat())
                            ?.let { block to it.distance }
                    }.minByOrNull { it.second }?.first ?: OcrHitTester.findBlock(blocks, x, y, boxScaleX, boxScaleY) {
                        OcrNormalizedBounds(it.xmin, it.ymin, it.xmax, it.ymax)
                    }
                }

                detectTapGestures(
                    onLongPress = if (onBlockLongPressed != null) {
                        { offset ->
                            val tapped = hitBlock(offset)
                            if (tapped != null) {
                                currentOnBlockLongPressed?.invoke(
                                    tapped,
                                    tapped.xmin * size.width,
                                    tapped.ymin * size.height,
                                    (tapped.xmax - tapped.xmin) * size.width,
                                    (tapped.ymax - tapped.ymin) * size.height,
                                )
                            }
                        }
                    } else {
                        null
                    },
                    onTap = { offset ->
                        val tapped = hitBlock(offset)
                        if (tapped == null) {
                            currentOnEmptyTap()
                        } else {
                            val tapX = (offset.x / size.width).coerceIn(0f, 1f)
                            val tapY = (offset.y / size.height).coerceIn(0f, 1f)
                            currentOnBlockTapped(tapped, tapX, tapY)
                        }
                    },
                )
            },
    ) {
        blocks.forEach { block ->
            val isActive = block == activeBlock
            val geometries = block.lineGeometries

            if (geometries != null && geometries.size == block.lines.size) {
                geometries.forEachIndexed { geoIndex, geo ->
                    rotate(
                        geo.rotation,
                        Offset((geo.xmin + geo.xmax) / 2f * size.width, (geo.ymin + geo.ymax) / 2f * size.height),
                    ) {
                        if (showBoxes) drawBlockLine(geo, isActive, boxScaleX, boxScaleY)
                        if (isActive && activeMatchCount > 0 && selection != null) {
                            drawMatchHighlight(
                                block = block,
                                geo = geo,
                                geoIndex = geoIndex,
                                activeMatchCount = activeMatchCount,
                                activeMatchOffset = activeMatchOffset,
                                selection = selection,
                                boxScaleX = boxScaleX,
                                boxScaleY = boxScaleY,
                                highlightColor = highlightColor,
                            )
                        }
                    }
                }
            } else {
                if (showBoxes) drawBlockRect(block, isActive)
            }
        }
    }
}

private fun DrawScope.drawBlockLine(
    geo: eu.kanade.tachiyomi.ui.reader.viewer.OcrLineGeometry,
    isActive: Boolean,
    boxScaleX: Float,
    boxScaleY: Float,
) {
    val centerX = (geo.xmin + geo.xmax) / 2f
    val centerY = (geo.ymin + geo.ymax) / 2f
    val tightW = (geo.xmax - geo.xmin).coerceAtLeast(0.001f)
    val tightH = (geo.ymax - geo.ymin).coerceAtLeast(0.001f)

    val scaledW = tightW * boxScaleX
    val scaledH = tightH * boxScaleY
    val left = (centerX - scaledW / 2f) * size.width
    val top = (centerY - scaledH / 2f) * size.height
    val w = scaledW * size.width
    val h = scaledH * size.height

    drawRect(
        color = if (isActive) Color.White.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.10f),
        topLeft = Offset(left, top),
        size = Size(w, h),
    )
    drawRect(
        color = borderColor,
        topLeft = Offset(left, top),
        size = Size(w, h),
        style = Stroke(width = if (isActive) 2.dp.toPx() else 1.dp.toPx()),
    )
}

private fun DrawScope.drawBlockRect(
    block: OcrTextBlock,
    isActive: Boolean,
) {
    val blockLeft = block.xmin * size.width
    val blockTop = block.ymin * size.height
    val blockSize = Size(
        width = (block.xmax - block.xmin) * size.width,
        height = (block.ymax - block.ymin) * size.height,
    )
    drawRect(
        color = if (isActive) Color.White.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.10f),
        topLeft = Offset(blockLeft, blockTop),
        size = blockSize,
    )
    drawRect(
        color = borderColor,
        topLeft = Offset(blockLeft, blockTop),
        size = blockSize,
        style = Stroke(width = if (isActive) 2.dp.toPx() else 1.dp.toPx()),
    )
}

private fun DrawScope.drawMatchHighlight(
    block: OcrTextBlock,
    geo: eu.kanade.tachiyomi.ui.reader.viewer.OcrLineGeometry,
    geoIndex: Int,
    activeMatchCount: Int,
    activeMatchOffset: Int,
    selection: OcrSelection,
    boxScaleX: Float,
    boxScaleY: Float,
    highlightColor: Color,
) {
    val orderedIndices = block.orderedLineIndices()
    val orderedSentence = orderedIndices.joinToString("") { block.lines[it] }
    val lineOrder = if (selection.sentence == orderedSentence) orderedIndices else block.lines.indices.toList()

    var accumulated = 0
    for (i in lineOrder) {
        val lineLen = block.lines[i].length
        val lineEnd = accumulated + lineLen
        val absStart = selection.sentenceOffset + activeMatchOffset
        val absEnd = absStart + activeMatchCount
        if (absStart < lineEnd && absEnd > accumulated && i == geoIndex) {
            val overlapL = maxOf(absStart, accumulated)
            val overlapR = minOf(absEnd, lineEnd)
            val lineIsVertical = OcrHitTester.isLineVertical(
                block.vertical,
                geo.xmin * size.width,
                geo.ymin * size.height,
                geo.xmax * size.width,
                geo.ymax * size.height,
            )
            val (startFrac, endFrac) = OcrHitTester.rangeSpan(
                text = block.lines[i],
                start = overlapL - accumulated,
                end = overlapR - accumulated,
                vertical = lineIsVertical,
                charSpans = geo.charSpans,
            )

            val lCx = (geo.xmin + geo.xmax) / 2f
            val lCy = (geo.ymin + geo.ymax) / 2f
            val lTw = (geo.xmax - geo.xmin).coerceAtLeast(0.001f)
            val lTh = (geo.ymax - geo.ymin).coerceAtLeast(0.001f)
            val lSw = lTw * boxScaleX
            val lSh = lTh * boxScaleY
            val lLeft = (lCx - lSw / 2f) * size.width
            val lTop = (lCy - lSh / 2f) * size.height
            val lW = lSw * size.width
            val lH = lSh * size.height

            val origW = lW / boxScaleX
            val origH = lH / boxScaleY
            val padX = (lW - origW) / 2f
            val padY = (lH - origH) / 2f

            if (lineIsVertical) {
                drawRect(
                    color = highlightColor,
                    topLeft = Offset(lLeft, lTop + padY + origH * startFrac),
                    size = Size(lW, origH * (endFrac - startFrac)),
                )
            } else {
                drawRect(
                    color = highlightColor,
                    topLeft = Offset(lLeft + padX + origW * startFrac, lTop),
                    size = Size(origW * (endFrac - startFrac), lH),
                )
            }
            return
        }
        accumulated = lineEnd
    }
}

@Composable
fun BoxScope.OcrSelectionPanel(
    state: OcrSelectionPanelState,
    onDismiss: () -> Unit,
    onLookup: ((String) -> Unit)? = null,
    isScreenCoordinates: Boolean = false,
) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(10f),
    ) {
        val density = LocalDensity.current
        val clipboardManager = LocalClipboardManager.current
        val rootLocation = remember { IntArray(2) }
        if (isScreenCoordinates) {
            LocalView.current.getLocationOnScreen(rootLocation)
        } else {
            rootLocation[0] = 0
            rootLocation[1] = 0
        }

        val margin = 16.dp
        val availableWidth = (maxWidth - 32.dp).coerceAtLeast(1.dp)
        val panelWidth = minOf(availableWidth, 360.dp)
        val availableHeight = (maxHeight - 32.dp).coerceAtLeast(1.dp)
        val panelMaxHeight = minOf(availableHeight, 280.dp)

        val anchorCenterX = with(density) {
            (state.anchorX + state.anchorWidth / 2f - rootLocation[0]).toDp()
        }
        val anchorTop = with(density) {
            (state.anchorY - rootLocation[1]).toDp()
        }
        val anchorHeight = with(density) {
            state.anchorHeight.toDp()
        }

        val xUpperBound = (maxWidth - panelWidth - margin).let {
            if (it > margin) it else margin
        }
        val requestedX = anchorCenterX - panelWidth / 2
        val panelX = requestedX.coerceIn(margin, xUpperBound)

        val belowY = anchorTop + anchorHeight + 8.dp
        val aboveY = anchorTop - panelMaxHeight - 8.dp
        val fitsBelow = belowY + panelMaxHeight + margin <= maxHeight
        val requestedY = if (fitsBelow) belowY else aboveY
        val yUpperBound = (maxHeight - panelMaxHeight - margin).let {
            if (it > margin) it else margin
        }
        val panelY = requestedY.coerceIn(margin, yUpperBound)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        )

        Surface(
            modifier = Modifier
                .offset(x = panelX, y = panelY)
                .width(panelWidth)
                .heightIn(max = panelMaxHeight),
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.98f),
            contentColor = MaterialTheme.colorScheme.onSurface,
            shadowElevation = 8.dp,
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                val context = LocalContext.current
                val textColorArgb = MaterialTheme.colorScheme.onSurface.toArgb()
                var selectionView by remember { mutableStateOf<TextView?>(null) }
                val processTextActions = remember(context) { queryProcessTextActions(context) }
                var moreExpanded by remember { mutableStateOf(false) }
                fun activeSelectionText(): String {
                    val tv = selectionView
                    if (tv != null && tv.hasSelection()) {
                        val start = tv.selectionStart.coerceIn(0, tv.text.length)
                        val end = tv.selectionEnd.coerceIn(0, tv.text.length)
                        if (start != end) {
                            val lo = minOf(start, end)
                            val hi = maxOf(start, end)
                            return tv.text.subSequence(lo, hi).toString()
                        }
                    }
                    return state.text
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp),
                ) {
                    // Use a native selectable TextView so Android's platform FloatingActionMode
                    // provides ACTION_PROCESS_TEXT items (with <queries> visibility in the
                    // manifest) and preserves Translate even after "Select All".
                    AndroidView(
                        modifier = Modifier.fillMaxWidth(),
                        factory = { ctx ->
                            TextView(ctx).apply {
                                setTextIsSelectable(true)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                                setLineSpacing(
                                    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 4f, resources.displayMetrics),
                                    1f,
                                )
                                setTextColor(textColorArgb)
                                text = state.text
                                selectionView = this
                            }
                        },
                        update = { tv ->
                            selectionView = tv
                            tv.setTextColor(textColorArgb)
                            if (tv.text.toString() != state.text) {
                                tv.text = state.text
                            }
                        },
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = {
                            clipboardManager.setText(AnnotatedString(activeSelectionText()))
                            onDismiss()
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text("Copy", style = MaterialTheme.typography.labelMedium)
                    }
                    if (onLookup != null) {
                        TextButton(
                            onClick = {
                                val target = activeSelectionText()
                                onDismiss()
                                onLookup(target)
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text("Lookup", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    Box {
                        TextButton(
                            onClick = { moreExpanded = true },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text("More", style = MaterialTheme.typography.labelMedium)
                        }
                        DropdownMenu(
                            expanded = moreExpanded,
                            onDismissRequest = { moreExpanded = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("Share") },
                                onClick = {
                                    moreExpanded = false
                                    launchShareText(context, activeSelectionText())
                                },
                            )
                            processTextActions.forEach { action ->
                                DropdownMenuItem(
                                    text = { Text(action.label) },
                                    onClick = {
                                        moreExpanded = false
                                        launchProcessTextAction(context, action, activeSelectionText())
                                    },
                                )
                            }
                        }
                    }
                    TextButton(
                        onClick = onDismiss,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text("Close", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

@Composable
fun OcrStatusOverlay(
    isLoading: Boolean,
    error: String?,
    loadingText: String,
    modifier: Modifier = Modifier,
) {
    if (!isLoading && error == null) return
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
        tonalElevation = 3.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isLoading) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                Text(loadingText)
            } else {
                Text(error.orEmpty())
            }
        }
    }
}

fun cropBitmap(bitmap: Bitmap, left: Float, top: Float, right: Float, bottom: Float): Bitmap {
    val w = bitmap.width; val h = bitmap.height
    val x = (left * w).toInt().coerceIn(0, w)
    val y = (top * h).toInt().coerceIn(0, h)
    val r = (right * w).toInt().coerceIn(x + 1, w)
    val b = (bottom * h).toInt().coerceIn(y + 1, h)
    return Bitmap.createBitmap(bitmap, x, y, r - x, b - y)
}

fun cropAroundAnchor(
    bitmap: Bitmap,
    anchorX: Float, anchorY: Float,
    anchorWidth: Float, anchorHeight: Float,
    aspectX: Int, aspectY: Int,
    paddingFactor: Float = 1.5f,
): Bitmap {
    val bounds = anchorBounds(
        bitmap.width, bitmap.height, anchorX, anchorY, anchorWidth, anchorHeight, aspectX, aspectY, paddingFactor,
    )
    return Bitmap.createBitmap(bitmap, bounds.left, bounds.top, bounds.width(), bounds.height())
}

internal fun anchorBounds(
    width: Int, height: Int, anchorX: Float, anchorY: Float, anchorWidth: Float, anchorHeight: Float,
    aspectX: Int, aspectY: Int, paddingFactor: Float = 1.5f,
): android.graphics.Rect {
    val bw = width.toFloat()
    val bh = height.toFloat()
    val cx = ((anchorX + anchorWidth / 2f) / bw).coerceIn(0f, 1f)
    val cy = ((anchorY + anchorHeight / 2f) / bh).coerceIn(0f, 1f)
    val textW = (anchorWidth / bw * paddingFactor).coerceAtLeast(0.01f)
    val textH = (anchorHeight / bh * paddingFactor).coerceAtLeast(0.01f)
    // Presets are pixel-space ratios; convert to normalized space so the final
    // PIXEL dimensions match aspectX:aspectY regardless of bitmap orientation.
    val pixelRatio = if (aspectY > 0) aspectX.toFloat() / aspectY.toFloat() else 1f
    val normRatio = pixelRatio * bh / bw
    var cropW: Float; var cropH: Float
    if (textW / textH > normRatio) {
        cropH = textH; cropW = textH * normRatio
    } else {
        cropW = textW; cropH = textW / normRatio
    }
    // Sensible size bounds while preserving ratio
    val minSize = 0.20f
    val maxSize = 0.80f
    if (cropW < minSize || cropH < minSize) {
        val scale = minSize / minOf(cropW, cropH).coerceAtLeast(0.001f)
        cropW *= scale; cropH *= scale
    }
    if (cropW > maxSize || cropH > maxSize) {
        val scale = maxSize / maxOf(cropW, cropH)
        cropW *= scale; cropH *= scale
    }
    // Edge clamp preserving ratio (joint, not independent)
    val maxHalfW = minOf(cx, 1f - cx)
    val maxHalfH = minOf(cy, 1f - cy)
    var halfW = cropW / 2f
    var halfH = cropH / 2f
    if (halfW > maxHalfW) {
        halfW = maxHalfW
        halfH = halfW / normRatio
    }
    if (halfH > maxHalfH) {
        halfH = maxHalfH
        halfW = halfH * normRatio
    }
    halfW = halfW.coerceAtMost(maxHalfW)
    halfH = halfH.coerceAtMost(maxHalfH)
    val left = (cx - halfW).coerceAtLeast(0f)
    val top = (cy - halfH).coerceAtLeast(0f)
    val right = (cx + halfW).coerceAtMost(1f)
    val bottom = (cy + halfH).coerceAtMost(1f)
    val x = (left * width).toInt().coerceIn(0, width - 1)
    val y = (top * height).toInt().coerceIn(0, height - 1)
    return android.graphics.Rect(
        x, y, (right * width).toInt().coerceIn(x + 1, width), (bottom * height).toInt().coerceIn(y + 1, height),
    )
}
