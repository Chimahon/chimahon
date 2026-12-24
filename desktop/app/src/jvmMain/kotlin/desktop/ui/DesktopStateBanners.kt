package desktop.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import cafe.adriel.voyager.navigator.Navigator
import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.source.interactor.GetIncognitoState
import eu.kanade.domain.sync.SyncPreferences
import eu.kanade.presentation.components.AppStateBanners
import eu.kanade.tachiyomi.data.BackupRestoreStatus
import eu.kanade.tachiyomi.data.LibraryUpdateStatus
import eu.kanade.tachiyomi.data.SyncStatus
import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.ui.browse.source.browse.BrowseSourceScreen
import eu.kanade.tachiyomi.ui.browse.source.feed.SourceFeedScreen
import kotlinx.coroutines.flow.collectLatest
import tachiyomi.domain.backup.service.BackupPreferences
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** The app state banners (restoring, syncing, incognito...) that upstream `MainActivity` shows above every screen. */
@Composable
fun DesktopStateBanners(navigator: Navigator) {
    val getIncognitoState = remember { Injekt.get<GetIncognitoState>() }
    var incognito by remember { mutableStateOf(getIncognitoState.await(null)) }
    val lastItem = navigator.lastItem
    LaunchedEffect(lastItem) {
        val sourceId = (lastItem as? BrowseSourceScreen)?.sourceId ?: (lastItem as? SourceFeedScreen)?.sourceId
        getIncognitoState.subscribe(sourceId).collectLatest { incognito = it }
    }

    val downloadedOnly by remember { Injekt.get<BasePreferences>().downloadedOnly() }.collectAsState()
    val indexing by remember { Injekt.get<DownloadCache>().isInitializing }.collectAsState()

    val restoreStatus = remember { Injekt.get<BackupRestoreStatus>() }
    val syncStatus = remember { Injekt.get<SyncStatus>() }
    val updateStatus = remember { Injekt.get<LibraryUpdateStatus>() }
    val showRestoring by remember { Injekt.get<BackupPreferences>().showRestoringProgressBanner() }.collectAsState()
    val showSyncing by remember { Injekt.get<SyncPreferences>().showSyncingProgressBanner() }.collectAsState()
    val showUpdating by remember { Injekt.get<LibraryPreferences>().showUpdatingProgressBanner() }.collectAsState()
    val isRestoring by restoreStatus.isRunning.collectAsState()
    val isSyncing by syncStatus.isRunning.collectAsState()
    val isUpdating by updateStatus.isRunning.collectAsState()
    val restoringProgress by restoreStatus.progress.collectAsState()
    val syncingProgress by syncStatus.progress.collectAsState()
    val updatingProgress by updateStatus.progress.collectAsState()
    val restoring = isRestoring && showRestoring
    val syncing = isSyncing && showSyncing
    val updating = isUpdating && showUpdating

    AppStateBanners(
        downloadedOnlyMode = downloadedOnly,
        incognitoMode = incognito,
        indexing = indexing,
        restoring = restoring,
        syncing = syncing,
        updating = updating,
        progress = when {
            updating -> updatingProgress
            syncing -> syncingProgress
            restoring -> restoringProgress
            else -> null
        },
    )
}
