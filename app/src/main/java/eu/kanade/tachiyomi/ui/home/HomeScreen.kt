package eu.kanade.tachiyomi.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.util.fastForEach
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import cafe.adriel.voyager.navigator.tab.LocalTabNavigator
import cafe.adriel.voyager.navigator.tab.TabNavigator
import eu.kanade.core.preference.asState
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.NavSection
import eu.kanade.domain.ui.model.NavTabLayout
import eu.kanade.presentation.util.Screen
import eu.kanade.presentation.util.isTabletUi
import eu.kanade.tachiyomi.ui.browse.BrowseTab
import eu.kanade.tachiyomi.ui.browse.BrowseViewMode
import eu.kanade.tachiyomi.ui.dictionary.DictionaryTab
import eu.kanade.tachiyomi.ui.download.DownloadQueueScreen
import eu.kanade.tachiyomi.ui.history.HistoryTab
import eu.kanade.tachiyomi.ui.entries.anime.AnimeTab
import eu.kanade.tachiyomi.ui.library.LibraryTab
import eu.kanade.tachiyomi.ui.library.LibraryViewMode
import eu.kanade.tachiyomi.ui.library.novels.NovelsTab
import eu.kanade.tachiyomi.ui.libraryUpdateError.LibraryUpdateErrorScreen
import eu.kanade.tachiyomi.ui.manga.MangaScreen
import eu.kanade.tachiyomi.ui.more.MoreTab
import eu.kanade.tachiyomi.ui.updates.UpdatesTab
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import soup.compose.material.motion.animation.materialFadeThroughIn
import soup.compose.material.motion.animation.materialFadeThroughOut
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.NavigationBar
import tachiyomi.presentation.core.components.material.NavigationRail
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

object HomeScreen : Screen() {
    private fun readResolve(): Any = HomeScreen

    private val librarySearchEvent = Channel<String>()
    private val openTabEvent = Channel<Tab>()
    private val showBottomNavEvent = Channel<Boolean>()
    private val cycleTabEvent = Channel<Boolean>()

    private const val TAB_FADE_DURATION = 200
    private const val TAB_NAVIGATOR_KEY = "HomeTabs"

    private val ALL_TABS_MAP = mapOf(
        NavTabLayout.KEY_LIBRARY to LibraryTab,
        NavTabLayout.KEY_NOVELS to NovelsTab,
        NavTabLayout.KEY_ANIME to AnimeTab,
        NavTabLayout.KEY_UPDATES to UpdatesTab,
        NavTabLayout.KEY_HISTORY to HistoryTab,
        NavTabLayout.KEY_BROWSE to BrowseTab,
        NavTabLayout.KEY_DICTIONARY to DictionaryTab,
    )

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow

        // SY -->
        val scope = rememberCoroutineScope()
        val uiPreferences = remember { Injekt.get<UiPreferences>() }
        val alwaysShowLabel by remember {
            uiPreferences.bottomBarLabels().asState(scope)
        }

        val navTabLayoutStr by uiPreferences.navTabLayout().collectAsState()
        val navStartScreenKey by uiPreferences.navStartScreen().collectAsState()
        val useConsolidatedLibrary by uiPreferences.useConsolidatedLibrary().asState(scope)

        val navbarTabs = remember(navTabLayoutStr, useConsolidatedLibrary) {
            val layout = NavTabLayout.parse(navTabLayoutStr)
            val navbarKeys = layout.getKeysForSection(NavSection.NAVBAR)
                .filterNot { useConsolidatedLibrary && (it == NavTabLayout.KEY_NOVELS || it == NavTabLayout.KEY_ANIME) }
            navbarKeys.mapNotNull { ALL_TABS_MAP[it] } + listOf(MoreTab)
        }

        val startTab = remember(navStartScreenKey, navbarTabs) {
            ALL_TABS_MAP[navStartScreenKey]?.takeIf { it in navbarTabs } ?: navbarTabs.first()
        }
        // SY <--

        TabNavigator(
            tab = startTab,
            key = TAB_NAVIGATOR_KEY,
        ) { tabNavigator ->
            // Provide usable navigator to content screen
            CompositionLocalProvider(LocalNavigator provides navigator) {
                Scaffold(
                    startBar = {
                        if (isTabletUi()) {
                            NavigationRail {
                                navbarTabs
                                    .fastForEach {
                                        NavigationRailItem(it/* SY --> */, alwaysShowLabel/* SY <-- */)
                                    }
                            }
                        }
                    },
                    bottomBar = {
                        if (!isTabletUi()) {
                            val bottomNavVisible by produceState(initialValue = true) {
                                showBottomNavEvent.receiveAsFlow().collectLatest { value = it }
                            }
                            AnimatedVisibility(
                                visible = bottomNavVisible,
                                enter = expandVertically(),
                                exit = shrinkVertically(),
                            ) {
                                NavigationBar {
                                    navbarTabs
                                        .fastForEach {
                                            NavigationBarItem(
                                                it/* SY --> */,
                                                alwaysShowLabel/* SY <-- */,
                                                useConsolidatedLibrary,
                                            )
                                        }
                                }
                            }
                        }
                    },
                    contentWindowInsets = WindowInsets(0),
                ) { contentPadding ->
                    Box(
                        modifier = Modifier
                            .padding(contentPadding)
                            .consumeWindowInsets(contentPadding),
                    ) {
                        AnimatedContent(
                            targetState = tabNavigator.current,
                            transitionSpec = {
                                materialFadeThroughIn(
                                    initialScale = 1f,
                                    durationMillis = TAB_FADE_DURATION,
                                ) togetherWith
                                    materialFadeThroughOut(durationMillis = TAB_FADE_DURATION)
                            },
                            label = "tabContent",
                            contentKey = { it.key },
                        ) {
                            tabNavigator.saveableState(key = "currentTab", it) {
                                it.Content()
                            }
                        }
                    }
                }
            }

            val goToStartTab = { tabNavigator.current = startTab }
            BackHandler(
                enabled = tabNavigator.current != startTab,
                onBack = goToStartTab,
            )

            LaunchedEffect(navbarTabs) {
                cycleTabEvent.receiveAsFlow().collectLatest { forward ->
                    val next = navbarTabs.indexOf(tabNavigator.current) + if (forward) 1 else -1
                    tabNavigator.current = navbarTabs[next.mod(navbarTabs.size)]
                    // Selecting hides it, and that stays behind in the tab.
                    showBottomNav(true)
                }
            }
            LaunchedEffect(Unit) {
                launch {
                    librarySearchEvent.receiveAsFlow().collectLatest {
                        tabNavigator.current = LibraryTab
                        LibraryTab.search(it)
                    }
                }
                launch {
                    openTabEvent.receiveAsFlow().collectLatest {
                        tabNavigator.current = when (it) {
                            is Tab.Library -> LibraryTab
                            Tab.Updates -> UpdatesTab
                            Tab.History -> HistoryTab
                            Tab.Novels -> NovelsTab
                            Tab.Anime -> AnimeTab
                            is Tab.Browse -> {
                                if (it.toExtensions) {
                                    BrowseTab.showExtension()
                                }
                                BrowseTab
                            }
                            Tab.Dictionary -> DictionaryTab
                            is Tab.More -> MoreTab
                        }

                        if (it is Tab.Library && it.mangaIdToOpen != null) {
                            navigator.push(MangaScreen(it.mangaIdToOpen))
                        }
                        if (it is Tab.More) {
                            if (it.toDownloads) {
                                navigator.push(DownloadQueueScreen)
                            } else if (it.toStats) {
                                navigator.push(eu.kanade.tachiyomi.ui.stats.StatsScreen())
                            } else if (it.toLibraryUpdateErrors) {
                                navigator.push(LibraryUpdateErrorScreen())
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun RowScope.NavigationBarItem(
        tab: eu.kanade.presentation.util.Tab,
        // SY -->
        alwaysShowLabel: Boolean,
        // SY <--
        useConsolidatedLibrary: Boolean,
    ) {
        val tabNavigator = LocalTabNavigator.current
        val navigator = LocalNavigator.currentOrThrow
        val scope = rememberCoroutineScope()
        val selected = tabNavigator.current::class == tab::class
        val onClickTab: () -> Unit = {
            if (!selected) {
                if (tab == BrowseTab && tabNavigator.current == LibraryTab) syncBrowseMode()
                tabNavigator.current = tab
            } else {
                scope.launch { tab.onReselect(navigator) }
            }
            Unit
        }
        NavigationBarItem(
            selected = selected,
            onClick = onClickTab,
            icon = {
                if (tab == LibraryTab && useConsolidatedLibrary) {
                    LibraryNavigationIcon(
                        onClick = onClickTab,
                        onModeSelected = { mode ->
                            if (!selected) tabNavigator.current = LibraryTab
                            scope.launch { LibraryTab.selectLibraryMode(mode) }
                        },
                    )
                } else if (tab == BrowseTab) {
                    BrowseNavigationIcon(
                        onClick = onClickTab,
                        onModeSelected = { mode ->
                            if (!selected) tabNavigator.current = BrowseTab
                            scope.launch { BrowseTab.selectBrowseMode(mode) }
                        },
                    )
                } else {
                    NavigationIconItem(tab)
                }
            },
            label = {
                Text(
                    text = tab.options.title,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            alwaysShowLabel = /* SY --> */alwaysShowLabel, /* SY <-- */
        )
    }

    @Composable
    private fun LibraryNavigationIcon(
        onClick: () -> Unit,
        onModeSelected: (LibraryViewMode) -> Unit,
    ) {
        var expanded by remember { mutableStateOf(false) }
        val interactionSource = remember { MutableInteractionSource() }
        val selectedMode = LibraryViewMode.entries.getOrElse(
            Injekt.get<LibraryPreferences>().lastUsedLibraryMode().get(),
        ) { LibraryViewMode.Manga }

        Box {
            Box(
                modifier = Modifier.combinedClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onClick,
                    onLongClick = { expanded = true },
                ),
            ) {
                NavigationIconItem(LibraryTab)
            }
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
            ) {
                LibraryViewMode.entries.forEach { mode ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = stringResource(mode.labelRes),
                                fontWeight = if (mode == selectedMode) FontWeight.Bold else FontWeight.Normal,
                            )
                        },
                        onClick = {
                            expanded = false
                            onModeSelected(mode)
                        },
                    )
                }
            }
        }
    }

    @Composable
    private fun BrowseNavigationIcon(
        onClick: () -> Unit,
        onModeSelected: (BrowseViewMode) -> Unit,
    ) {
        var expanded by remember { mutableStateOf(false) }
        val interactionSource = remember { MutableInteractionSource() }
        val selectedMode = BrowseViewMode.entries.getOrElse(
            Injekt.get<UiPreferences>().lastUsedBrowseMode().get(),
        ) { BrowseViewMode.Sources }

        Box {
            Box(
                modifier = Modifier.combinedClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onClick,
                    onLongClick = { expanded = true },
                ),
            ) {
                NavigationIconItem(BrowseTab)
            }
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
            ) {
                BrowseViewMode.entries.forEach { mode ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = stringResource(mode.labelRes),
                                fontWeight = if (mode == selectedMode) FontWeight.Bold else FontWeight.Normal,
                            )
                        },
                        onClick = {
                            expanded = false
                            onModeSelected(mode)
                        },
                    )
                }
            }
        }
    }

    @Composable
    fun NavigationRailItem(
        tab: eu.kanade.presentation.util.Tab,
        // SY -->
        alwaysShowLabel: Boolean,
        // SY <--
    ) {
        val tabNavigator = LocalTabNavigator.current
        val navigator = LocalNavigator.currentOrThrow
        val scope = rememberCoroutineScope()
        val selected = tabNavigator.current::class == tab::class
        NavigationRailItem(
            selected = selected,
            onClick = {
                if (!selected) {
                    if (tab == BrowseTab && tabNavigator.current == LibraryTab) syncBrowseMode()
                    tabNavigator.current = tab
                } else {
                    scope.launch { tab.onReselect(navigator) }
                }
            },
            icon = { NavigationIconItem(tab) },
            label = {
                Text(
                    text = tab.options.title,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            alwaysShowLabel = /* SY --> */alwaysShowLabel, /* SY <-- */
        )
    }

    @Composable
    private fun NavigationIconItem(tab: eu.kanade.presentation.util.Tab) {
        BadgedBox(
            badge = {
                when {
                    tab is UpdatesTab -> {
                        val count by produceState(initialValue = 0) {
                            val pref = Injekt.get<LibraryPreferences>()
                            combine(
                                pref.newShowUpdatesCount().changes(),
                                pref.newUpdatesCount().changes(),
                            ) { show, count -> if (show) count else 0 }
                                .collectLatest { value = it }
                        }
                        if (count > 0) {
                            Badge {
                                val desc = pluralStringResource(
                                    MR.plurals.notification_chapters_generic,
                                    count = count,
                                    count,
                                )
                                Text(
                                    text = count.toString(),
                                    modifier = Modifier.semantics { contentDescription = desc },
                                )
                            }
                        }
                    }
                    BrowseTab::class.isInstance(tab) -> {
                        val count by produceState(initialValue = 0) {
                            Injekt.get<SourcePreferences>().extensionUpdatesCount().changes()
                                .collectLatest { value = it }
                        }
                        if (count > 0) {
                            Badge {
                                val desc = pluralStringResource(
                                    MR.plurals.update_check_notification_ext_updates,
                                    count = count,
                                    count,
                                )
                                Text(
                                    text = count.toString(),
                                    modifier = Modifier.semantics { contentDescription = desc },
                                )
                            }
                        }
                    }
                }
            },
        ) {
            Icon(
                painter = tab.options.icon!!,
                contentDescription = tab.options.title,
                // TODO: https://issuetracker.google.com/u/0/issues/316327367
                tint = LocalContentColor.current,
            )
        }
    }

    suspend fun search(query: String) {
        librarySearchEvent.send(query)
    }

    suspend fun openTab(tab: Tab) {
        openTabEvent.send(tab)
    }

    /** Goes to the tab beside the current one. Returns false if another screen is showing. */
    fun cycleTab(forward: Boolean): Boolean = cycleTabEvent.trySend(forward).isSuccess

    suspend fun showBottomNav(show: Boolean) {
        showBottomNavEvent.send(show)
    }

    sealed interface Tab {
        data class Library(val mangaIdToOpen: Long? = null) : Tab
        data object Updates : Tab
        data object History : Tab
        data object Novels : Tab
        data object Anime : Tab
        data class Browse(val toExtensions: Boolean = false) : Tab
        data object Dictionary : Tab
        data class More(
            val toDownloads: Boolean,
            val toStats: Boolean = false,
            // KMK -->
            val toLibraryUpdateErrors: Boolean = false,
            // KMK <--
        ) : Tab
    }
}

private fun syncBrowseMode() {
    val libraryMode = Injekt.get<LibraryPreferences>().lastUsedLibraryMode().get()
    Injekt.get<UiPreferences>().lastUsedBrowseMode().set(browseModeForLibrary(libraryMode).ordinal)
}

internal fun browseModeForLibrary(savedMode: Int): BrowseViewMode =
    when (LibraryViewMode.entries.getOrNull(savedMode)) {
        LibraryViewMode.Anime -> BrowseViewMode.Anime
        LibraryViewMode.Novels -> BrowseViewMode.Novels
        LibraryViewMode.Manga, null -> BrowseViewMode.Sources
    }
