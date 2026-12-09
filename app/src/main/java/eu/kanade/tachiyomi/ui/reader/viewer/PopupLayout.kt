package eu.kanade.tachiyomi.ui.reader.viewer

internal data class PopupLayoutResult(
    val x: Float,
    val y: Float,
    val widthPx: Float,
    val heightPx: Float,
)

/**
 * Pure popup placement calculator shared by [OcrLookupPopup] (manga, webtoon, novel, anime,
 * camera, screen lookup, and recursive child popups).
 */
internal fun computePopupLayout(
    anchorX: Float,
    anchorY: Float,
    anchorWidth: Float,
    anchorHeight: Float,
    screenWidthPx: Float,
    screenHeightPx: Float,
    popupWidthPx: Float,
    popupHeightPx: Float,
    isVertical: Boolean,
    popupMode: String,
    paddingPx: Float,
    gapPx: Float,
    minShrinkWidthPx: Float,
    minShrinkHeightPx: Float,
    avoidCoveringText: Boolean,
    isRecursiveChild: Boolean,
): PopupLayoutResult {
    val hasAnchor = anchorWidth > 0f && anchorHeight > 0f

    return when (if (isRecursiveChild) "floating" else popupMode) {
        "full_width" -> {
            val w = screenWidthPx
            val bestX = 0f
            val preferredH = minOf(popupHeightPx, screenHeightPx)
            if (avoidCoveringText && hasAnchor) {
                val spaceAbove = (anchorY - gapPx).coerceAtLeast(0f)
                val spaceBelow = (screenHeightPx - (anchorY + anchorHeight) - gapPx).coerceAtLeast(0f)
                when {
                    spaceBelow >= preferredH -> PopupLayoutResult(bestX, screenHeightPx - preferredH, w, preferredH)
                    spaceAbove >= preferredH -> PopupLayoutResult(bestX, 0f, w, preferredH)
                    maxOf(spaceBelow, spaceAbove) >= minShrinkHeightPx -> {
                        if (spaceBelow >= spaceAbove) {
                            val h = minOf(preferredH, spaceBelow)
                            PopupLayoutResult(bestX, screenHeightPx - h, w, h)
                        } else {
                            val h = minOf(preferredH, spaceAbove)
                            PopupLayoutResult(bestX, 0f, w, h)
                        }
                    }
                    else -> {
                        val bestY = if (spaceBelow >= spaceAbove) screenHeightPx - preferredH else 0f
                        PopupLayoutResult(bestX, bestY, w, preferredH)
                    }
                }
            } else {
                val bottomY = screenHeightPx - preferredH
                val overlapsWord = hasAnchor && bottomY < anchorY + anchorHeight
                val bestY = if (overlapsWord) 0f else bottomY
                PopupLayoutResult(bestX, bestY, w, preferredH)
            }
        }

        "full_height" -> {
            val h = (screenHeightPx - paddingPx * 2).coerceAtLeast(0f)
            val bestY = paddingPx
            val baseW = minOf(popupWidthPx, screenWidthPx * 0.5f, screenWidthPx - paddingPx * 2).coerceAtLeast(0f)
            val acx = anchorX + anchorWidth / 2f
            if (avoidCoveringText && hasAnchor) {
                val spaceLeft = (anchorX - paddingPx - gapPx).coerceAtLeast(0f)
                val spaceRight = (screenWidthPx - (anchorX + anchorWidth) - paddingPx - gapPx).coerceAtLeast(0f)
                val preferRight = acx < screenWidthPx / 2f
                val placeRight = if (preferRight) {
                    spaceRight >= baseW || spaceRight >= spaceLeft
                } else {
                    spaceLeft < baseW && spaceRight > spaceLeft
                }
                val chosenSpace = if (placeRight) spaceRight else spaceLeft
                val w = when {
                    chosenSpace >= baseW -> baseW
                    chosenSpace >= minShrinkWidthPx -> minOf(baseW, chosenSpace)
                    else -> baseW
                }
                val bestX = if (placeRight) {
                    (screenWidthPx - w - paddingPx).coerceAtLeast(paddingPx)
                } else {
                    paddingPx
                }
                PopupLayoutResult(bestX, bestY, w, h)
            } else {
                val bestX = if (acx < screenWidthPx / 2f) {
                    (screenWidthPx - baseW - paddingPx).coerceAtLeast(paddingPx)
                } else {
                    paddingPx
                }
                PopupLayoutResult(bestX, bestY, baseW, h)
            }
        }

        else -> {
            val prefW = minOf(popupWidthPx, screenWidthPx)
            val prefH = minOf(popupHeightPx, screenHeightPx)

            val ax = anchorX
            val ay = anchorY
            val expW = maxOf(anchorWidth, 1f)
            val expH = maxOf(anchorHeight, 1f)
            val acx = ax + expW / 2f
            val acy = ay + expH / 2f

            data class Pos(val x: Float, val y: Float)

            val right = Pos(ax + expW + gapPx, acy - prefH / 2f)
            val left = Pos(ax - prefW - gapPx, acy - prefH / 2f)
            val below = Pos(acx - prefW / 2f, ay + expH + gapPx)
            val above = Pos(acx - prefW / 2f, ay - prefH - gapPx)
            val all = listOf(right, left, below, above)

            val maxCx = (screenWidthPx - prefW - paddingPx).coerceAtLeast(paddingPx)
            val maxCy = (screenHeightPx - prefH - paddingPx).coerceAtLeast(paddingPx)

            fun overlapArea(cx: Float, cy: Float, w: Float, h: Float): Float {
                val ox = (minOf(cx + w, ax + expW) - maxOf(cx, ax)).coerceAtLeast(0f)
                val oy = (minOf(cy + h, ay + expH) - maxOf(cy, ay)).coerceAtLeast(0f)
                return ox * oy
            }

            // Priority order: 0=Right, 1=Left, 2=Below, 3=Above.
            // For vertical text, keep right/left first when they fit cleanly, then prefer whichever
            // vertical side (below vs above) has more space so we never leave the popup covering the
            // word when room exists below/above.
            val spaceBelow = (screenHeightPx - (ay + expH) - gapPx - paddingPx).coerceAtLeast(0f)
            val spaceAbove = (ay - gapPx - paddingPx).coerceAtLeast(0f)
            val spaceRight = (screenWidthPx - (ax + expW) - gapPx - paddingPx).coerceAtLeast(0f)
            val spaceLeft = (ax - gapPx - paddingPx).coerceAtLeast(0f)

            val order = if (isRecursiveChild) {
                if (acy < screenHeightPx / 2f) listOf(2, 3, 0, 1) else listOf(3, 2, 0, 1)
            } else if (isVertical) {
                val horizOrder = if (acx < screenWidthPx / 2f) listOf(0, 1) else listOf(1, 0)
                val vertOrder = if (spaceBelow >= spaceAbove) listOf(2, 3) else listOf(3, 2)
                horizOrder + vertOrder
            } else {
                if (acy < screenHeightPx / 2f) listOf(2, 3, 0, 1) else listOf(3, 2, 0, 1)
            }

            for (idx in order) {
                val p = all[idx]
                val cx = p.x.coerceIn(paddingPx, maxCx)
                val cy = p.y.coerceIn(paddingPx, maxCy)
                if (overlapArea(cx, cy, prefW, prefH) <= 0f) {
                    return PopupLayoutResult(cx, cy, prefW, prefH)
                }
            }

            if (avoidCoveringText && hasAnchor) {
                fun tryVerticalShrink(): PopupLayoutResult? {
                    val useBelow = spaceBelow >= spaceAbove
                    val avail = if (useBelow) spaceBelow else spaceAbove
                    if (avail < minShrinkHeightPx) return null
                    val fitW = prefW
                    val fitH = minOf(prefH, avail)
                    val fitMaxX = (screenWidthPx - fitW - paddingPx).coerceAtLeast(paddingPx)
                    val fitMaxY = (screenHeightPx - fitH - paddingPx).coerceAtLeast(paddingPx)
                    val fitX = (acx - fitW / 2f).coerceIn(paddingPx, fitMaxX)
                    val fitY = if (useBelow) {
                        (ay + expH + gapPx).coerceIn(paddingPx, fitMaxY)
                    } else {
                        (ay - gapPx - fitH).coerceIn(paddingPx, fitMaxY)
                    }
                    return PopupLayoutResult(fitX, fitY, fitW, fitH)
                }

                fun tryHorizontalShrink(): PopupLayoutResult? {
                    val useRight = spaceRight >= spaceLeft
                    val avail = if (useRight) spaceRight else spaceLeft
                    if (avail < minShrinkWidthPx) return null
                    val fitW = minOf(prefW, avail)
                    val fitH = prefH
                    val fitMaxX = (screenWidthPx - fitW - paddingPx).coerceAtLeast(paddingPx)
                    val fitMaxY = (screenHeightPx - fitH - paddingPx).coerceAtLeast(paddingPx)
                    val fitX = if (useRight) {
                        (ax + expW + gapPx).coerceIn(paddingPx, fitMaxX)
                    } else {
                        (ax - gapPx - fitW).coerceIn(paddingPx, fitMaxX)
                    }
                    val fitY = (acy - fitH / 2f).coerceIn(paddingPx, fitMaxY)
                    return PopupLayoutResult(fitX, fitY, fitW, fitH)
                }

                val vShrink = tryVerticalShrink()
                val hShrink = tryHorizontalShrink()
                val shrunk = if (isVertical && !isRecursiveChild) {
                    // Prefer whichever shrunk box preserves a larger area (prevents squeezing into a
                    // narrow side strip when full-width vertical room is available below/above).
                    when {
                        vShrink != null && hShrink != null ->
                            if (vShrink.widthPx * vShrink.heightPx >= hShrink.widthPx * hShrink.heightPx) vShrink else hShrink
                        else -> hShrink ?: vShrink
                    }
                } else {
                    vShrink ?: hShrink
                }
                if (shrunk != null) return shrunk
            }

            // Fallback when all 4 directions overlap at preferred size: choose the clamped candidate
            // with minimum overlap area over the matched word (tie-broken by priority order) instead
            // of blindly clamping right/left onto the center of a vertical word.
            val bestIdx = order.minBy { idx ->
                val p = all[idx]
                overlapArea(p.x.coerceIn(paddingPx, maxCx), p.y.coerceIn(paddingPx, maxCy), prefW, prefH)
            }
            val pref = all[bestIdx]
            PopupLayoutResult(
                x = pref.x.coerceIn(paddingPx, maxCx),
                y = pref.y.coerceIn(paddingPx, maxCy),
                widthPx = prefW,
                heightPx = prefH,
            )
        }
    }
}
