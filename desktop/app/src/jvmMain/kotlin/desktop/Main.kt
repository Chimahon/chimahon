package desktop

import android.view.View
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.LocalSystemTheme
import androidx.compose.ui.SystemTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.LocalWebViewVisible
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import cafe.adriel.voyager.navigator.Navigator
import cafe.adriel.voyager.navigator.NavigatorDisposeBehavior
import chimahon.novel.ui.reader.NovelReaderActivity
import desktop.anime.DesktopAnimeScreen
import desktop.input.DesktopHorizontalWheelBridge
import desktop.input.desktopRootInput
import desktop.manga.DesktopMangaScreen
import desktop.novel.DesktopNovelDetailScreen
import desktop.oauth.DesktopOAuthLoopback
import desktop.player.DesktopPlayerVoyagerScreen
import desktop.player.DesktopYouTubePlayer
import desktop.reader.DesktopNovelVoyagerScreen
import desktop.reader.DesktopReaderVoyagerScreen
import desktopand.ResourceTable
import desktopand.ToastHooks
import eu.kanade.presentation.theme.TachiyomiTheme
import eu.kanade.presentation.util.DefaultNavigatorScreenTransition
import eu.kanade.presentation.util.DesktopUiOverrides
import eu.kanade.presentation.util.LocalDesktopUiOverrides
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.presentation.core.util.LayoutTokens
import tachiyomi.presentation.core.util.LocalIsDesktop
import tachiyomi.presentation.core.util.LocalLayoutTokens
import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.ThemeMode
import eu.kanade.tachiyomi.ui.browse.extension.ExtensionsScreen
import eu.kanade.tachiyomi.ui.browse.source.browse.BrowseSourceScreen
import eu.kanade.tachiyomi.ui.home.HomeScreen
import eu.kanade.tachiyomi.ui.manga.MangaScreen
import eu.kanade.tachiyomi.ui.more.OnboardingScreen
import eu.kanade.tachiyomi.ui.webview.WebViewActivity
import eu.kanade.tachiyomi.ui.webview.WebViewScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import tachiyomi.domain.source.interactor.GetRemoteManga
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * Desktop entry point: boots the real Chimahon dependency graph and hosts the
 * real app screens in the app's own theme.
 *
 * Optional route arguments are used for verification screenshots:
 * `extensions`, `source:<sourceId>`, `manga:<mangaId>`, `favorite:<mangaId>`,
 * `reader:<mangaId>:<chapterId>`.
 */
fun main(args: Array<String>) {
    // Patch R id fields before moko's MR.strings initializes (R jars ship zero ids).
    ResourceTable.warm()
    val startExtensions = args.firstOrNull() == "extensions"
    val startSourceId = args.firstOrNull()?.removePrefix("source:")?.toLongOrNull()
    val startMangaId = args.firstOrNull()?.removePrefix("manga:")?.toLongOrNull()
    val favoriteMangaId = args.firstOrNull()?.removePrefix("favorite:")?.toLongOrNull()
    val initialReaderRoute = args.firstOrNull()?.removePrefix("reader:")?.split(":")?.mapNotNull { it.toLongOrNull() }
        ?.takeIf { it.size == 2 }?.let { it[0] to it[1] }
    val initialNovelDir = args.firstOrNull()?.takeIf { it.startsWith("noveldir:") }?.removePrefix("noveldir:")
    val initialVideoUrl = args.firstOrNull()?.takeIf { it.startsWith("video:") }?.removePrefix("video:")
    // First launch on the default route: choose the Chimahon folder here,
    // before anything is created, so internal and normal files are born in
    // it. No migration is ever needed (or performed).
    if (!startExtensions && startSourceId == null && startMangaId == null && favoriteMangaId == null && initialReaderRoute == null && initialNovelDir == null && initialVideoUrl == null) {
        chooseChimahonRoot()
    }
    val app = bootDesktop()
    val dictPrefs = Injekt.get<eu.kanade.tachiyomi.ui.dictionary.DictionaryPreferences>()
    if (!dictPrefs.popupWidth().isSet()) dictPrefs.popupWidth().set(400)
    if (!dictPrefs.popupHeight().isSet()) dictPrefs.popupHeight().set(420)
    if (favoriteMangaId != null) {
        // Same interactor the Add-to-library button calls.
        runBlocking {
            Injekt.get<eu.kanade.domain.manga.interactor.UpdateManga>()
                .awaitUpdateFavorite(favoriteMangaId, true)
        }
    }
    application {
        val activity = remember { DesktopActivity(app) }
        val windowState = rememberWindowState(width = 1100.dp, height = 800.dp)
        val toggleFullscreen = {
            windowState.placement = if (windowState.placement == WindowPlacement.Fullscreen) {
                WindowPlacement.Floating
            } else {
                WindowPlacement.Fullscreen
            }
        }
        val windowIcon = remember { desktop.ui.rememberDesktopAppIconPainter() }
        Window(
            onCloseRequest = {
                exitApplication()
                kotlin.system.exitProcess(0)
            },
            title = "Chimahon",
            icon = windowIcon,
            state = windowState,
        ) {
            DisposableEffect(window) {
                desktop.ui.DesktopAppIcon.applyTo(window)
                val wheelBridge = DesktopHorizontalWheelBridge.install(window)
                onDispose { wheelBridge.close() }
            }
            val focusManager = LocalFocusManager.current
            BoxWithConstraints(
                Modifier
                    .fillMaxSize()
                    .desktopRootInput(focusManager),
            ) {
            val uiPreferences = remember { Injekt.get<UiPreferences>() }
            val themeMode by uiPreferences.themeMode().collectAsState()
            @OptIn(InternalComposeUiApi::class)
            val resolvedSystemTheme = when (themeMode) {
                ThemeMode.LIGHT -> SystemTheme.Light
                ThemeMode.DARK -> SystemTheme.Dark
                ThemeMode.SYSTEM -> LocalSystemTheme.current
            }
            @OptIn(InternalComposeUiApi::class)
            val liveConfig = remember(maxWidth, maxHeight, resolvedSystemTheme) {
                android.content.res.Configuration().apply {
                    screenWidthDp = maxWidth.value.toInt().coerceAtLeast(1)
                    screenHeightDp = maxHeight.value.toInt().coerceAtLeast(1)
                    smallestScreenWidthDp = minOf(screenWidthDp, screenHeightDp)
                    orientation = if (maxWidth > maxHeight) {
                        android.content.res.Configuration.ORIENTATION_LANDSCAPE
                    } else {
                        android.content.res.Configuration.ORIENTATION_PORTRAIT
                    }
                    uiMode = if (resolvedSystemTheme == SystemTheme.Dark) {
                        android.content.res.Configuration.UI_MODE_NIGHT_YES
                    } else {
                        android.content.res.Configuration.UI_MODE_NIGHT_NO
                    }
                    app.resources.displayMetrics.widthPixels = constraints.maxWidth
                    app.resources.displayMetrics.heightPixels = constraints.maxHeight
                    app.resources.updateConfiguration(this, null)
                }
            }
            CompositionLocalProvider(
                LocalContext provides activity,
                LocalView provides View(activity),
                LocalResources provides app.resources,
                LocalConfiguration provides liveConfig,
            ) {
                CompositionLocalProvider(
                    // Desktop mouse targets: drop Material3's 48dp phone minimum
                    // a little, without touching density/font rasterization.
                    LocalMinimumInteractiveComponentSize provides 40.dp,
                    LocalIsDesktop provides true,
                    LocalLayoutTokens provides LayoutTokens(
                        chapterRowVerticalPadding = 6.dp,
                        chapterRowHorizontalPadding = 16.dp,
                        singleLineChapterRow = true,
                        inlineDescriptionCaret = true,
                        compactMenus = true,
                    ),
                    LocalDesktopUiOverrides provides DesktopUiOverrides(
                        mangaScreen = { params -> DesktopMangaScreen(params) },
                        animeScreen = { params -> DesktopAnimeScreen(params) },
                        novelDetailScreen = { params -> DesktopNovelDetailScreen(params) },
                    ),
                ) {
                    val appTheme by uiPreferences.appTheme().collectAsState()
                    val isAmoled by uiPreferences.themeDarkAmoled().collectAsState()
                    @OptIn(InternalComposeUiApi::class)
                    CompositionLocalProvider(LocalSystemTheme provides resolvedSystemTheme) {
                        TachiyomiTheme(appTheme = appTheme, amoled = isAmoled) {
                        // Same defaults as upstream setComposeContent() — keep Material3's
                        // native LocalIndication untouched so press/hover/focus ripples draw.
                        CompositionLocalProvider(
                            LocalTextStyle provides MaterialTheme.typography.bodySmall,
                            LocalContentColor provides MaterialTheme.colorScheme.onBackground,
                        ) {
                        DisposableEffect(Unit) {
                            desktop.input.DesktopKeyRouting.install()
                            onDispose {
                                desktop.input.DesktopKeyRouting.uninstall()
                            }
                        }
                        Navigator(
                            screen = when {
                                initialReaderRoute != null -> DesktopReaderVoyagerScreen(
                                    initialReaderRoute.first,
                                    initialReaderRoute.second,
                                    onExitAtRoot = { exitApplication() },
                                )
                                initialNovelDir != null -> DesktopNovelVoyagerScreen(
                                    bookDir = initialNovelDir,
                                    onExitAtRoot = { exitApplication() },
                                )
                                initialVideoUrl != null -> DesktopPlayerVoyagerScreen(
                                    standaloneUrl = initialVideoUrl,
                                    onToggleFullscreen = toggleFullscreen,
                                    isFullscreenProvider = { windowState.placement == WindowPlacement.Fullscreen },
                                    onExitAtRoot = { exitApplication() },
                                )
                                startExtensions -> ExtensionsScreen()
                                startMangaId != null -> MangaScreen(startMangaId, true)
                                favoriteMangaId != null -> MangaScreen(favoriteMangaId, true)
                                startSourceId != null -> BrowseSourceScreen(startSourceId, GetRemoteManga.QUERY_POPULAR)
                                else -> HomeScreen
                            },
                            disposeBehavior = NavigatorDisposeBehavior(
                                disposeNestedNavigators = false,
                                disposeSteps = true,
                            ),
                        ) { navigator ->
                            val forwardStack = remember(navigator) { mutableListOf<cafe.adriel.voyager.core.screen.Screen>() }
                            val prevItems = remember(navigator) { mutableListOf<cafe.adriel.voyager.core.screen.Screen>() }
                            val navigatingForward = remember(navigator) { java.util.concurrent.atomic.AtomicBoolean(false) }
                            LaunchedEffect(navigator.items) {
                                val current = navigator.items
                                if (prevItems.isNotEmpty()) {
                                    if (current.size == prevItems.size - 1 &&
                                        current.indices.all { current[it] === prevItems[it] }
                                    ) {
                                        // Normal pop: remember popped screen for mouse Forward button.
                                        forwardStack.add(prevItems.last())
                                        if (forwardStack.size > 20) forwardStack.removeAt(0)
                                    } else if (!navigatingForward.getAndSet(false)) {
                                        // Any non-forward navigation (new push / replace) clears forward history.
                                        forwardStack.clear()
                                    }
                                }
                                prevItems.clear()
                                prevItems.addAll(current)
                            }
                            DisposableEffect(window, navigator) {
                                DesktopHorizontalWheelBridge.setBackHandler(window) {
                                    if (navigator.canPop) {
                                        navigator.pop()
                                        true
                                    } else {
                                        false
                                    }
                                }
                                DesktopHorizontalWheelBridge.setForwardHandler(window) {
                                    val next = forwardStack.removeLastOrNull() ?: return@setForwardHandler false
                                    navigatingForward.set(true)
                                    navigator.push(next)
                                    true
                                }
                                onDispose {
                                    DesktopHorizontalWheelBridge.setBackHandler(window, null)
                                    DesktopHorizontalWheelBridge.setForwardHandler(window, null)
                                }
                            }
                            androidx.activity.compose.BackHandler(enabled = navigator.canPop) {
                                navigator.pop()
                            }
                            var youtubeVideoUrl by remember { mutableStateOf<String?>(null) }
                            // Upstream code opens readers via ReaderActivity/NovelReaderActivity
                            // + startActivity; push a Voyager screen so exit pops back cleanly.
                            DisposableEffect(navigator) {
                                desktopand.ActivityStarter.setHandler { intent ->
                                    // OAuth browser launches (Drive/tracker sign-in):
                                    // loopback callback instead of a deep link.
                                    if (DesktopOAuthLoopback.tryHandle(app, intent)) {
                                        return@setHandler
                                    }
                                    val mangaId = intent.getLongExtra("manga", -1L)
                                    val chapterId = intent.getLongExtra("chapter", -1L)
                                    val bookDir = intent.getStringExtra(NovelReaderActivity.EXTRA_BOOK_DIR)
                                    val animeId = intent.getLongExtra("animeId", -1L)
                                    val episodeId = intent.getLongExtra("episodeId", -1L)
                                    val standaloneUrl = intent.getStringExtra("standaloneVideoUrl")
                                        ?.takeIf { it.isNotBlank() }
                                        ?: intent.dataString?.takeIf {
                                            intent.getBooleanExtra("standaloneVideo", false) ||
                                                intent.component?.className?.endsWith(".PlayerActivity") == true
                                        }
                                    val videoUrl = intent.getStringExtra("youtubeVideoUrl")
                                    if (videoUrl != null) {
                                        youtubeVideoUrl = videoUrl
                                    } else if (intent.component?.className == WebViewActivity::class.java.name) {
                                        intent.getStringExtra("url_key")?.let { url ->
                                            val sourceId = intent.getLongExtra("source_key", -1L).takeIf { it >= 0 }
                                            navigator.push(
                                                WebViewScreen(url, intent.getStringExtra("title_key"), sourceId),
                                            )
                                        }
                                    } else if (animeId >= 0 && episodeId >= 0) {
                                        val hostIndex = intent.getIntExtra("hostIndex", -1).takeIf { it >= 0 }
                                        val vidIndex = intent.getIntExtra("vidIndex", -1).takeIf { it >= 0 }
                                        val hostListJson = intent.getStringExtra("hostList")
                                        val top = navigator.lastItem
                                        if (top !is DesktopPlayerVoyagerScreen ||
                                            top.animeId != animeId || top.episodeId != episodeId
                                        ) {
                                            navigator.push(
                                                DesktopPlayerVoyagerScreen(
                                                    animeId = animeId,
                                                    episodeId = episodeId,
                                                    hostListJson = hostListJson,
                                                    hostIndex = hostIndex,
                                                    vidIndex = vidIndex,
                                                    onToggleFullscreen = toggleFullscreen,
                                                    isFullscreenProvider = { windowState.placement == WindowPlacement.Fullscreen },
                                                ),
                                            )
                                        }
                                    } else if (!standaloneUrl.isNullOrBlank()) {
                                        val title = intent.getStringExtra("standaloneVideoTitle")
                                        val top = navigator.lastItem
                                        if (top !is DesktopPlayerVoyagerScreen || top.standaloneUrl != standaloneUrl) {
                                            navigator.push(
                                                DesktopPlayerVoyagerScreen(
                                                    standaloneUrl = standaloneUrl,
                                                    standaloneTitle = title,
                                                    onToggleFullscreen = toggleFullscreen,
                                                    isFullscreenProvider = { windowState.placement == WindowPlacement.Fullscreen },
                                                ),
                                            )
                                        }
                                    } else if (mangaId >= 0 && chapterId >= 0) {
                                        val top = navigator.lastItem
                                        if (top !is DesktopReaderVoyagerScreen ||
                                            top.mangaId != mangaId || top.chapterId != chapterId
                                        ) {
                                            navigator.push(DesktopReaderVoyagerScreen(mangaId, chapterId))
                                        }
                                    } else if (!bookDir.isNullOrBlank()) {
                                        val novelId = intent.getLongExtra(NovelReaderActivity.EXTRA_NOVEL_ID, -1L)
                                            .takeIf { it >= 0L }
                                        val chapterIndex = intent.getIntExtra(NovelReaderActivity.EXTRA_CHAPTER_INDEX, -1)
                                            .takeIf { it >= 0 }
                                        val top = navigator.lastItem
                                        if (top !is DesktopNovelVoyagerScreen ||
                                            top.bookDir != bookDir ||
                                            top.novelId != novelId ||
                                            top.chapterIndex != chapterIndex
                                        ) {
                                            navigator.push(DesktopNovelVoyagerScreen(bookDir, novelId, chapterIndex))
                                        }
                                    }
                                }
                                onDispose {
                                    desktopand.ActivityStarter.setHandler(null)
                                }
                            }
                            // First installs only: mirror upstream
                            // MainActivity.ShowOnboarding() so the storage
                            // folder can be picked before anything else.
                            // Verification routes skip the gate.
                            if (!startExtensions && startMangaId == null && favoriteMangaId == null && startSourceId == null && initialReaderRoute == null && initialNovelDir == null && initialVideoUrl == null) {
                                ShowDesktopOnboarding(navigator)
                                LaunchedEffect(Unit) { launchIO { runStartupTasks(app) } }
                            }
                            // Shows between screens while they fade, as the window background on Android.
                            Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                                Column {
                                    // Separate activities on Android, so without banners.
                                    val isReaderOrPlayer = navigator.lastItem.let {
                                        it is DesktopReaderVoyagerScreen || it is DesktopNovelVoyagerScreen ||
                                            it is DesktopPlayerVoyagerScreen
                                    }
                                    if (!isReaderOrPlayer) desktop.ui.DesktopStateBanners(navigator)
                                    CompositionLocalProvider(LocalWebViewVisible provides (youtubeVideoUrl == null)) {
                                        DefaultNavigatorScreenTransition(navigator, Modifier.weight(1f).fillMaxWidth())
                                    }
                                }
                                // Above the YouTube page, which stays open as below the player activity.
                                youtubeVideoUrl?.let { url ->
                                    DesktopYouTubePlayer(
                                        videoUrl = url,
                                        onToggleFullscreen = toggleFullscreen,
                                        isFullscreen = windowState.placement == WindowPlacement.Fullscreen,
                                        onBack = { youtubeVideoUrl = null },
                                    )
                                }
                                DesktopToastOverlay(modifier = Modifier.align(Alignment.BottomCenter))
                                desktop.ui.HoverTooltips(window)
                                desktop.ui.DesktopNotificationOverlay(
                                    navigator = navigator,
                                    modifier = Modifier.align(Alignment.TopEnd),
                                )
                            }
                        }
                        }
                        }
                    }
                }
            }
            }
        }
    }
}

/**
 * Resolves the single Chimahon root folder before any app state is created.
 * An explicit `-Dchimahon.root` (tests/launcher) wins; otherwise a tiny
 * pointer file (`~/.chimahon-desktop/chimahon.properties`, the only file in
 * the bootstrap dir) remembers the first-launch choice. With neither, the
 * user picks the folder here in a chooser (default `~/Chimahon`); headless
 * runs take the default. Cancel also takes the default so first launch is
 * never blocked. Sets the `chimahon.root` system property that
 * `android.os.Environment` and `android.content.Context` both derive from.
 */
private fun chooseChimahonRoot() {
    if (System.getProperty("chimahon.root") != null || System.getProperty("chimahon.dataDir") != null) {
        return
    }
    val home = java.io.File(System.getProperty("user.home"))
    val bootstrapDir = java.io.File(home, ".chimahon-desktop")
    val pointer = java.io.File(bootstrapDir, "chimahon.properties")
    if (pointer.isFile) {
        try {
            val props = java.util.Properties()
            pointer.inputStream().use { props.load(it) }
            val saved = props.getProperty("root")?.takeIf { it.isNotBlank() }
            if (saved != null) {
                System.setProperty("chimahon.root", saved)
                System.err.println("[desktop] chimahon root (saved): $saved")
                return
            }
        } catch (t: Throwable) {
            System.err.println("[desktop] chimahon root pointer unreadable, re-choosing: $t")
        }
    }
    val chosen = java.io.File(home, "Chimahon")
    chosen.mkdirs()
    bootstrapDir.mkdirs()
    try {
        val props = java.util.Properties()
        props.setProperty("root", chosen.absolutePath)
        pointer.outputStream().use { props.store(it, "chimahon-desktop") }
    } catch (t: Throwable) {
        System.err.println("[desktop] chimahon root pointer write failed (folder still applies this run): $t")
    }
    System.setProperty("chimahon.root", chosen.absolutePath)
    System.err.println("[desktop] chimahon root: ${chosen.absolutePath}")
}

/** Desktop equivalent of upstream `MainActivity.ShowOnboarding()`. */
@Composable
private fun ShowDesktopOnboarding(navigator: Navigator) {
    val basePreferences = remember { Injekt.get<BasePreferences>() }
    val shown by basePreferences.shownOnboardingFlow().collectAsState()
    LaunchedEffect(shown) {
        if (!shown && navigator.lastItem !is OnboardingScreen) {
            navigator.push(OnboardingScreen())
        }
    }
}

@Composable
private fun DesktopToastOverlay(modifier: Modifier = Modifier) {
    var toastState by remember { mutableStateOf<Pair<Long, String>?>(null) }
    DisposableEffect(Unit) {
        var seq = 0L
        ToastHooks.setListener { msg ->
            seq += 1L
            toastState = seq to msg
        }
        onDispose {
            ToastHooks.setListener(null)
        }
    }
    LaunchedEffect(toastState?.first) {
        val current = toastState ?: return@LaunchedEffect
        delay(2_600)
        if (toastState?.first == current.first) {
            toastState = null
        }
    }
    AnimatedVisibility(
        visible = toastState != null,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier.padding(bottom = 28.dp, start = 24.dp, end = 24.dp),
    ) {
        val message = toastState?.second.orEmpty()
        Surface(
            color = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            shape = RoundedCornerShape(24.dp),
            shadowElevation = 6.dp,
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
            )
        }
    }
}
