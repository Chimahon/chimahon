/*
 * Copyright 2024 Abdallah Mehiz
 * https://github.com/abdallahmehiz/mpvKt
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package eu.kanade.tachiyomi.ui.player.controls

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.ui.player.Panels
import eu.kanade.tachiyomi.ui.player.PlayerViewModel.SubtitleCue
import eu.kanade.tachiyomi.ui.player.controls.components.panels.AudioDelayPanel
import eu.kanade.tachiyomi.ui.player.controls.components.panels.SubtitleDelayPanel
import eu.kanade.tachiyomi.ui.player.controls.components.panels.SubtitleListPanel
import eu.kanade.tachiyomi.ui.player.controls.components.panels.SubtitleRegexPanel
import eu.kanade.tachiyomi.ui.player.controls.components.panels.SubtitleSettingsPanel
import eu.kanade.tachiyomi.ui.player.controls.components.panels.VideoFiltersPanel
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import eu.kanade.tachiyomi.ui.player.sync.SubtitleSyncMode
import eu.kanade.tachiyomi.ui.player.utils.SubtitleListEmptyReason
import eu.kanade.tachiyomi.ui.player.utils.SubtitleListTiming
import eu.kanade.tachiyomi.ui.player.utils.SubtitleListTrack
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableSet
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

@Composable
fun PlayerPanels(
    panelShown: Panels,
    subtitleCues: ImmutableList<SubtitleCue>,
    activeSubtitleCueIndices: ImmutableSet<Int>,
    activeSubtitleCueIndex: Int?,
    nearestSubtitleCueIndex: Int?,
    subtitleListTrack: SubtitleListTrack,
    hasSecondarySubtitle: Boolean,
    subtitleListEmptyReason: SubtitleListEmptyReason,
    subtitleListTiming: SubtitleListTiming,
    animeId: Long?,
    episodeId: Long?,
    onSelectSubtitleListTrack: (SubtitleListTrack) -> Unit,
    onSelectSubtitleCue: (Int) -> Unit,
    onSyncSubtitleCue: (Int) -> Unit,
    subtitleSyncRunning: Boolean,
    hasSubtitleSyncReference: () -> Boolean,
    onAutoSyncSubtitle: (SubtitleSyncMode) -> Unit,
    onCancelSubtitleSync: () -> Unit,
    onLookupSubtitleCueWord: (SubtitleLookupRequest) -> Unit,
    onSubtitleRegexFiltersChanged: () -> Unit,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedContent(
        targetState = panelShown,
        label = "panels",
        contentAlignment = Alignment.CenterEnd,
        contentKey = { it.name },
        transitionSpec = {
            fadeIn() + slideInHorizontally { it / 3 } togetherWith fadeOut() + slideOutHorizontally { it / 2 }
        },
        modifier = modifier,
    ) { currentPanel ->
        when (currentPanel) {
            Panels.None -> {
                Box(Modifier.fillMaxHeight())
            }
            Panels.SubtitleSideList -> {
                SubtitleListPanel(
                    cues = subtitleCues,
                    activeCueIndices = activeSubtitleCueIndices,
                    activeCueIndex = activeSubtitleCueIndex,
                    nearestCueIndex = nearestSubtitleCueIndex,
                    selectedTrack = subtitleListTrack,
                    hasSecondaryTrack = hasSecondarySubtitle,
                    emptyReason = subtitleListEmptyReason,
                    timing = subtitleListTiming,
                    onSelectTrack = onSelectSubtitleListTrack,
                    onSelectCue = onSelectSubtitleCue,
                    onSyncCue = onSyncSubtitleCue,
                    subtitleSyncRunning = subtitleSyncRunning,
                    hasSubtitleSyncReference = hasSubtitleSyncReference,
                    onAutoSyncSubtitle = onAutoSyncSubtitle,
                    onCancelSubtitleSync = onCancelSubtitleSync,
                    onLookupWord = onLookupSubtitleCueWord,
                    onDismissRequest = onDismissRequest,
                )
            }
            Panels.SubtitleSettings -> {
                SubtitleSettingsPanel(onDismissRequest)
            }
            Panels.SubtitleDelay -> {
                SubtitleDelayPanel(
                    animeId = animeId,
                    episodeId = episodeId,
                    onDismissRequest = onDismissRequest,
                )
            }
            Panels.SubtitleRegex -> {
                SubtitleRegexPanel(
                    onFiltersChanged = onSubtitleRegexFiltersChanged,
                    onDismissRequest = onDismissRequest,
                )
            }
            Panels.AudioDelay -> {
                AudioDelayPanel(onDismissRequest)
            }
            Panels.VideoFilters -> {
                VideoFiltersPanel(onDismissRequest)
            }
        }
    }
}

val CARDS_MAX_WIDTH = 420.dp
val panelCardsColors: @Composable () -> CardColors = {
    val playerPreferences = remember { Injekt.get<PlayerPreferences>() }

    val colors = CardDefaults.cardColors()
    colors.copy(
        containerColor = MaterialTheme.colorScheme.surface.copy(playerPreferences.panelOpacity().get() / 100f),
        disabledContainerColor = MaterialTheme.colorScheme.surfaceDim.copy(
            playerPreferences.panelOpacity().get() / 100f,
        ),
    )
}
