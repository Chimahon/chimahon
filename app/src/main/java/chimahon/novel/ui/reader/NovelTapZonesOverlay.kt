package chimahon.novel.ui.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import chimahon.novel.data.NovelTapHudZone
import eu.kanade.tachiyomi.ui.reader.viewer.ViewerNavigation.NavigationRegion
import kotlinx.coroutines.delay
import tachiyomi.presentation.core.i18n.stringResource

/**
 * Mirrors the Manga Reader's NavigationOverlayView using the exact same
 * [NavigationRegion] colors and labels whenever novel tap-zone settings change.
 */
@Composable
fun NovelTapZonesOverlay(
    tapZonePercent: Int,
    tapHudZone: NovelTapHudZone,
    invertTapZones: Boolean,
    verticalWriting: Boolean,
    modifier: Modifier = Modifier,
    forceVisible: Boolean = false,
) {
    var initialized by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(false) }

    LaunchedEffect(tapZonePercent, tapHudZone, invertTapZones, forceVisible) {
        if (!initialized) {
            initialized = true
            if (!forceVisible) return@LaunchedEffect
        }
        visible = true
        if (!forceVisible) {
            delay(1500L)
            visible = false
        }
    }

    val eInkMode = tachiyomi.presentation.core.theme.LocalEInkMode.current
    AnimatedVisibility(
        visible = visible,
        enter = if (eInkMode) EnterTransition.None else fadeIn(tween(180)),
        exit = if (eInkMode) ExitTransition.None else fadeOut(tween(500)),
        modifier = modifier,
    ) {
        val leftIsNext = if (verticalWriting) !invertTapZones else invertTapZones
        val leftRegion = if (leftIsNext) NavigationRegion.NEXT else NavigationRegion.PREV
        val rightRegion = if (leftIsNext) NavigationRegion.PREV else NavigationRegion.NEXT
        val allowEdges = tapHudZone == NovelTapHudZone.EDGES || tapHudZone == NovelTapHudZone.BOTH
        val allowCenter = tapHudZone == NovelTapHudZone.CENTER || tapHudZone == NovelTapHudZone.BOTH
        val edgeFraction = (tapZonePercent / 100f).coerceIn(0f, 0.4f)
        val centerFraction = (1f - edgeFraction * 2f).coerceAtLeast(0f)

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val sideWidth = maxWidth * edgeFraction
            val centerWidth = maxWidth * centerFraction
            val topBottomHeight = 64.dp
            val sideTopOffset = if (allowEdges) topBottomHeight else 0.dp
            val sideHeight = (maxHeight - sideTopOffset * 2).coerceAtLeast(0.dp)

            if (sideWidth > 0.dp && sideHeight > 0.dp) {
                TapZoneBox(
                    region = leftRegion,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset(y = sideTopOffset)
                        .width(sideWidth)
                        .height(sideHeight),
                )
                TapZoneBox(
                    region = rightRegion,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(y = sideTopOffset)
                        .width(sideWidth)
                        .height(sideHeight),
                )
            }

            if (allowEdges) {
                TapZoneBox(
                    region = NavigationRegion.MENU,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .fillMaxWidth()
                        .height(topBottomHeight),
                )
                TapZoneBox(
                    region = NavigationRegion.MENU,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(topBottomHeight),
                )
            }

            if (allowCenter && centerWidth > 0.dp && sideHeight > 0.dp) {
                TapZoneBox(
                    region = NavigationRegion.MENU,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset(x = sideWidth, y = sideTopOffset)
                        .width(centerWidth)
                        .height(sideHeight),
                )
            }
        }
    }
}

@Composable
private fun TapZoneBox(
    region: NavigationRegion,
    modifier: Modifier = Modifier,
) {
    val eInkMode = tachiyomi.presentation.core.theme.LocalEInkMode.current
    if (eInkMode) {
        Box(
            modifier = modifier
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, MaterialTheme.colorScheme.outline),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(region.nameRes),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        return
    }
    Box(
        modifier = modifier.background(Color(region.color).copy(alpha = 0.45f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(region.nameRes),
            style = MaterialTheme.typography.titleMedium.copy(
                fontWeight = FontWeight.Bold,
                shadow = Shadow(
                    color = Color.Black,
                    offset = Offset(0f, 1f),
                    blurRadius = 4f,
                ),
            ),
            color = Color.White,
        )
    }
}
