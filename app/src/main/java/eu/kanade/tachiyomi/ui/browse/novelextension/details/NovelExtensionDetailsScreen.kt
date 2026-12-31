package eu.kanade.tachiyomi.ui.browse.novelextension.details

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.DisplayMetrics
import androidx.compose.animation.graphics.res.animatedVectorResource
import androidx.compose.animation.graphics.res.rememberAnimatedVectorPainter
import androidx.compose.animation.graphics.vector.AnimatedImageVector
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Launch
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import chimahon.novel.manager.NovelSourceManager
import chimahon.novel.opds.OpdsSource
import chimahon.novel.plugin.NovelPluginManager
import chimahon.novel.plugin.SimpleLNReaderSource
import coil3.compose.AsyncImage
import eu.kanade.domain.source.interactor.ToggleIncognito
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.presentation.browse.components.ExtensionIcon
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarActions
import eu.kanade.presentation.manga.components.DictionaryProfileDialog
import eu.kanade.presentation.more.settings.widget.TextPreferenceWidget
import eu.kanade.presentation.more.settings.widget.TrailingWidgetBuffer
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.sourcenovel.NovelConfigurableSource
import eu.kanade.tachiyomi.sourcenovel.NovelSource
import eu.kanade.tachiyomi.ui.browse.novel.NovelSourcePreferencesScreen
import eu.kanade.tachiyomi.ui.dictionary.DictionaryPreferences
import eu.kanade.tachiyomi.ui.webview.WebViewScreen
import eu.kanade.tachiyomi.util.system.LocaleHelper
import eu.kanade.tachiyomi.util.system.copyToClipboard
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import logcat.LogPriority
import okhttp3.HttpUrl.Companion.toHttpUrl
import tachiyomi.core.common.preference.getAndSet
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.ScrollbarLazyColumn
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.LoadingScreen
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

@Immutable
data class NovelExtensionSourceItem(
    val source: NovelSource,
    val enabled: Boolean,
    val labelAsName: Boolean,
    val hasSettings: Boolean,
)

class NovelExtensionDetailsScreenModel(
    private val pkgName: String,
    private val context: Context,
    private val pluginManager: NovelPluginManager = Injekt.get(),
    private val extensionManager: ExtensionManager = Injekt.get(),
    private val novelSourceManager: NovelSourceManager = Injekt.get(),
    private val preferences: SourcePreferences = Injekt.get(),
    private val toggleIncognito: ToggleIncognito = Injekt.get(),
    private val network: NetworkHelper = Injekt.get(),
) : StateScreenModel<NovelExtensionDetailsScreenModel.State>(State()) {

    @Immutable
    data class State(
        val isLoading: Boolean = true,
        val exists: Boolean = false,
        val name: String = "",
        val pkgName: String = "",
        val version: String = "",
        val lang: String = "",
        val site: String = "",
        val repoUrl: String? = null,
        val iconUrl: String = "",
        val apkExtension: Extension.Installed? = null,
        val isInstalled: Boolean = true,
        val isBuiltIn: Boolean = false,
        val isShared: Boolean = false,
        val isNsfw: Boolean = false,
        val isIncognito: Boolean = false,
        val sources: ImmutableList<NovelExtensionSourceItem> = persistentListOf(),
    )

    init {
        screenModelScope.launch {
            launch {
                preferences.incognitoExtensions()
                    .changes()
                    .map { pkgName in it }
                    .distinctUntilChanged()
                    .collectLatest { isIncognito ->
                        mutableState.update { it.copy(isIncognito = isIncognito) }
                    }
            }

            if (pkgName == OpdsSource.PACKAGE_NAME) {
                preferences.disabledNovelSources().changes().collectLatest { disabled ->
                    val opdsSource = novelSourceManager.getNovelSource(OpdsSource.ID)
                    val items = if (opdsSource != null) {
                        persistentListOf(
                            NovelExtensionSourceItem(
                                source = opdsSource,
                                enabled = opdsSource.id.toString() !in disabled,
                                labelAsName = false,
                                hasSettings = opdsSource is NovelConfigurableSource,
                            ),
                        )
                    } else {
                        persistentListOf()
                    }
                    mutableState.update {
                        it.copy(
                            isLoading = false,
                            exists = true,
                            name = "OPDS",
                            pkgName = pkgName,
                            version = "1.0",
                            lang = "all",
                            iconUrl = "android.resource://${context.packageName}/${R.drawable.ic_opds}",
                            isInstalled = true,
                            isBuiltIn = true,
                            sources = items,
                        )
                    }
                }
            } else if (pkgName.startsWith("js.")) {
                val id = pkgName.removePrefix("js.")
                combine(
                    pluginManager.catalog,
                    preferences.disabledNovelSources().changes(),
                ) { cat, disabled -> cat to disabled }.collectLatest { (cat, disabled) ->
                    val inst = cat.installed.find { it.descriptor.id == id }
                    val desc = inst?.descriptor ?: cat.available.find { it.id == id }
                    val source = cat.sources.find {
                        (it as? SimpleLNReaderSource)?.pluginId == id
                    }
                    if (desc == null) {
                        mutableState.update { it.copy(isLoading = false, exists = false) }
                        return@collectLatest
                    }
                    val hasSettings = when (source) {
                        is SimpleLNReaderSource -> source.hasPluginSettings()
                        is NovelConfigurableSource -> true
                        else -> false
                    }
                    val items = if (source != null) {
                        persistentListOf(
                            NovelExtensionSourceItem(
                                source = source,
                                enabled = source.id.toString() !in disabled,
                                labelAsName = false,
                                hasSettings = hasSettings,
                            ),
                        )
                    } else {
                        persistentListOf()
                    }
                    mutableState.update {
                        it.copy(
                            isLoading = false,
                            exists = true,
                            name = desc.name,
                            pkgName = pkgName,
                            version = desc.version,
                            lang = desc.normalizedLanguage(),
                            site = desc.site,
                            repoUrl = inst?.repositoryUrl?.takeIf { url -> url.isNotBlank() },
                            iconUrl = desc.iconUrl,
                            isInstalled = inst != null,
                            isBuiltIn = false,
                            sources = items,
                        )
                    }
                }
            } else {
                combine(
                    extensionManager.installedNovelExtensionsFlow,
                    preferences.disabledNovelSources().changes(),
                ) { exts, disabled ->
                    exts.find { it.pkgName == pkgName } to disabled
                }.collectLatest { (ext, disabled) ->
                    if (ext == null) {
                        mutableState.update { it.copy(isLoading = false, exists = false) }
                        return@collectLatest
                    }
                    val isMultiSource = ext.novelSources.size > 1
                    val isMultiLangSingleSource =
                        isMultiSource && ext.novelSources.map { it.name }.distinct().size == 1
                    val items = ext.novelSources
                        .map { src ->
                            NovelExtensionSourceItem(
                                source = src,
                                enabled = src.id.toString() !in disabled,
                                labelAsName = isMultiSource && !isMultiLangSingleSource,
                                hasSettings = when (src) {
                                    is SimpleLNReaderSource -> src.hasPluginSettings()
                                    is NovelConfigurableSource -> true
                                    else -> false
                                },
                            )
                        }
                        .sortedWith(
                            compareBy(
                                { !it.enabled },
                                { item ->
                                    item.source.name.takeIf { item.labelAsName }
                                        ?: LocaleHelper.getSourceDisplayName(item.source.lang, context).lowercase()
                                },
                            ),
                        )
                        .toImmutableList()
                    val firstSite = ext.novelSources
                        .firstNotNullOfOrNull(::novelSourceBaseUrl)
                        .orEmpty()
                    mutableState.update {
                        it.copy(
                            isLoading = false,
                            exists = true,
                            name = ext.name,
                            pkgName = ext.pkgName,
                            version = ext.versionName,
                            lang = ext.lang,
                            site = firstSite,
                            repoUrl = ext.store?.indexUrl?.takeIf { url -> url.isNotBlank() },
                            apkExtension = ext,
                            isInstalled = true,
                            isBuiltIn = false,
                            isShared = ext.isShared,
                            isNsfw = ext.isNsfw,
                            sources = items,
                        )
                    }
                }
            }
        }
    }

    fun toggleSource(sourceId: Long) {
        val key = sourceId.toString()
        preferences.disabledNovelSources().getAndSet { disabled ->
            if (key in disabled) disabled - key else disabled + key
        }
    }

    fun toggleSources(enable: Boolean) {
        val ids = state.value.sources.map { it.source.id.toString() }.toSet()
        if (ids.isEmpty()) return
        preferences.disabledNovelSources().getAndSet { disabled ->
            if (enable) disabled - ids else disabled + ids
        }
    }

    fun toggleIncognito(enable: Boolean) {
        toggleIncognito.await(pkgName, enable)
    }

    fun clearCookies() {
        val urls = buildList {
            state.value.site.takeIf { it.isNotBlank() }?.let(::add)
            state.value.sources
                .mapNotNull { novelSourceBaseUrl(it.source) }
                .forEach(::add)
        }.distinct()
        val cleared = urls.sumOf { url ->
            try {
                network.cookieJar.remove(url.toHttpUrl())
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e) { "Failed to clear cookies for $url" }
                0
            }
        }
        logcat { "Cleared $cleared cookies for: ${urls.joinToString()}" }
    }

    fun uninstall(onSuccess: () -> Unit) {
        if (pkgName == OpdsSource.PACKAGE_NAME) return
        screenModelScope.launch {
            if (pkgName.startsWith("js.")) {
                pluginManager.uninstall(pkgName.removePrefix("js."))
            } else {
                val ext = extensionManager.installedNovelExtensionsFlow.value.find { it.pkgName == pkgName }
                if (ext != null) extensionManager.uninstallExtension(ext)
            }
            onSuccess()
        }
    }

    fun getDictionaryProfiles(): List<chimahon.anki.AnkiProfile> {
        return Injekt.get<DictionaryPreferences>().profileStore.getProfiles()
    }

    fun getSourceProfileOverride(sourceId: Long): String {
        val key = chimahon.dictionary.DictionaryProfileResolver.sourceOverrideKey(sourceId)
        return Injekt.get<DictionaryPreferences>().rawProfileOverride(key).get()
    }

    fun setSourceProfileOverride(sourceId: Long, profileId: String?) {
        val key = chimahon.dictionary.DictionaryProfileResolver.sourceOverrideKey(sourceId)
        if (profileId == null) {
            Injekt.get<DictionaryPreferences>().rawProfileOverride(key).delete()
        } else {
            Injekt.get<DictionaryPreferences>().rawProfileOverride(key).set(profileId)
        }
    }

    fun resolveAutoProfile(sourceId: Long): chimahon.anki.AnkiProfile {
        val source = novelSourceManager.getOrStub(sourceId)
        return Injekt.get<DictionaryPreferences>().profileResolver.resolve(
            sourceId = 0L,
            sourceLang = source.lang,
        )
    }
}

data class NovelExtensionDetailsScreen(
    val pkgName: String,
) : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val context = LocalContext.current
        val uriHandler = LocalUriHandler.current
        val screenModel = rememberScreenModel { NovelExtensionDetailsScreenModel(pkgName, context) }
        val state by screenModel.state.collectAsState()

        if (state.isLoading) {
            LoadingScreen()
            return
        }

        var sourceIdForProfileDialog by remember { mutableStateOf<Long?>(null) }
        var showNsfwWarning by remember { mutableStateOf(false) }

        sourceIdForProfileDialog?.let { sourceId ->
            DictionaryProfileDialog(
                profiles = screenModel.getDictionaryProfiles(),
                currentOverrideId = screenModel.getSourceProfileOverride(sourceId),
                resolvedAutoProfile = screenModel.resolveAutoProfile(sourceId),
                onDismissRequest = { sourceIdForProfileDialog = null },
                onConfirm = { profileId ->
                    screenModel.setSourceProfileOverride(sourceId, profileId)
                    sourceIdForProfileDialog = null
                },
                titleRes = MR.strings.pref_dict_profile_override_source,
            )
        }

        val repoBrowserUrl = remember(state.repoUrl) {
            val raw = state.repoUrl ?: return@remember null
            val regex = """https://raw.githubusercontent.com/(.+?)/(.+?)/.+""".toRegex()
            regex.find(raw)
                ?.let {
                    val (user, repo) = it.destructured
                    "https://github.com/$user/$repo"
                }
                ?: raw
        }

        val firstSource = state.sources.firstOrNull()?.source
        val webViewUrl = state.site.takeIf { it.isNotBlank() }
            ?: firstSource?.let(::novelSourceBaseUrl)

        Scaffold(
            topBar = { scrollBehavior ->
                AppBar(
                    title = stringResource(MR.strings.label_extension_info),
                    navigateUp = navigator::pop,
                    actions = {
                        AppBarActions(
                            actions = persistentListOf<AppBar.AppBarAction>().builder()
                                .apply {
                                    if (webViewUrl != null) {
                                        add(
                                            AppBar.Action(
                                                title = stringResource(MR.strings.action_open_in_web_view),
                                                icon = Icons.Outlined.Public,
                                                onClick = {
                                                    navigator.push(
                                                        WebViewScreen(
                                                            url = webViewUrl,
                                                            initialTitle = state.name,
                                                            sourceId = firstSource?.id,
                                                        ),
                                                    )
                                                },
                                            ),
                                        )
                                    }
                                    if (repoBrowserUrl != null) {
                                        add(
                                            AppBar.Action(
                                                title = stringResource(MR.strings.action_open_repo),
                                                icon = Icons.AutoMirrored.Outlined.Launch,
                                                onClick = { runCatching { uriHandler.openUri(repoBrowserUrl) } },
                                            ),
                                        )
                                    }
                                    addAll(
                                        listOf(
                                            AppBar.OverflowAction(
                                                title = stringResource(MR.strings.action_enable_all),
                                                onClick = { screenModel.toggleSources(true) },
                                            ),
                                            AppBar.OverflowAction(
                                                title = stringResource(MR.strings.action_disable_all),
                                                onClick = { screenModel.toggleSources(false) },
                                            ),
                                            AppBar.OverflowAction(
                                                title = stringResource(MR.strings.pref_clear_cookies),
                                                onClick = screenModel::clearCookies,
                                            ),
                                        ),
                                    )
                                }
                                .build(),
                        )
                    },
                    scrollBehavior = scrollBehavior,
                )
            },
        ) { paddingValues ->
            if (!state.exists) {
                EmptyScreen(
                    stringRes = MR.strings.empty_screen,
                    modifier = Modifier.padding(paddingValues),
                )
                return@Scaffold
            }

            NovelExtensionDetailsContent(
                contentPadding = paddingValues,
                state = state,
                onClickSourcePreferences = { sourceId ->
                    navigator.push(NovelSourcePreferencesScreen(sourceId))
                },
                onClickUninstall = { screenModel.uninstall { navigator.pop() } },
                onClickAppInfo = {
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.fromParts("package", state.pkgName, null)
                        context.startActivity(this)
                    }
                    Unit
                }.takeIf { state.isShared && !state.isBuiltIn },
                onClickSource = screenModel::toggleSource,
                onClickIncognito = screenModel::toggleIncognito,
                onSourceDictProfileClick = { sourceId -> sourceIdForProfileDialog = sourceId },
                onClickAgeRating = { showNsfwWarning = true },
            )
        }

        if (showNsfwWarning) {
            AlertDialog(
                text = { Text(text = stringResource(MR.strings.ext_nsfw_warning)) },
                confirmButton = {
                    TextButton(onClick = { showNsfwWarning = false }) {
                        Text(text = stringResource(MR.strings.action_ok))
                    }
                },
                onDismissRequest = { showNsfwWarning = false },
            )
        }
    }
}

private fun novelSourceBaseUrl(source: NovelSource): String? = when (source) {
    is SimpleLNReaderSource -> source.baseUrl.takeIf { it.isNotBlank() }
    is HttpSource -> source.baseUrl.takeIf { it.isNotBlank() }
    else -> null
}

@Composable
private fun NovelExtensionDetailsContent(
    contentPadding: PaddingValues,
    state: NovelExtensionDetailsScreenModel.State,
    onClickSourcePreferences: (sourceId: Long) -> Unit,
    onClickUninstall: () -> Unit,
    onClickAppInfo: (() -> Unit)?,
    onClickSource: (sourceId: Long) -> Unit,
    onClickIncognito: (Boolean) -> Unit,
    onSourceDictProfileClick: (sourceId: Long) -> Unit,
    onClickAgeRating: () -> Unit,
) {
    ScrollbarLazyColumn(
        contentPadding = contentPadding,
    ) {
        item {
            NovelDetailsHeader(
                state = state,
                onClickUninstall = onClickUninstall,
                onClickAppInfo = onClickAppInfo,
                onExtIncognitoChange = onClickIncognito,
                onClickAgeRating = onClickAgeRating,
            )
        }

        items(
            items = state.sources,
            key = { "novel-extension-details-${it.source.id}" },
        ) { item ->
            NovelSourceSwitchPreference(
                modifier = Modifier.animateItem(),
                item = item,
                onClickSourcePreferences = onClickSourcePreferences,
                onClickSource = onClickSource,
                onDictProfileClick = { onSourceDictProfileClick(item.source.id) },
            )
        }
    }
}

@Composable
private fun NovelDetailsHeader(
    state: NovelExtensionDetailsScreenModel.State,
    onClickUninstall: () -> Unit,
    onClickAppInfo: (() -> Unit)?,
    onExtIncognitoChange: (Boolean) -> Unit,
    onClickAgeRating: () -> Unit,
) {
    val context = LocalContext.current

    Column {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MaterialTheme.padding.medium)
                .padding(
                    top = MaterialTheme.padding.medium,
                    bottom = MaterialTheme.padding.small,
                )
                .clickable {
                    val debugInfo = buildString {
                        appendLine("Extension name: ${state.name} (lang: ${state.lang}; package: ${state.pkgName})")
                        appendLine("Extension version: ${state.version}")
                        if (state.site.isNotBlank()) appendLine("Site: ${state.site}")
                        if (!state.repoUrl.isNullOrBlank()) append("Repository: ${state.repoUrl}")
                    }.trim()
                    context.copyToClipboard("Extension Debug information", debugInfo)
                },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when {
                state.apkExtension != null -> {
                    ExtensionIcon(
                        modifier = Modifier.size(112.dp),
                        extension = state.apkExtension,
                        density = DisplayMetrics.DENSITY_XXXHIGH,
                    )
                }
                state.isBuiltIn -> {
                    Image(
                        painter = painterResource(R.drawable.ic_opds),
                        contentDescription = null,
                        modifier = Modifier
                            .size(112.dp)
                            .clip(MaterialTheme.shapes.medium),
                    )
                }
                state.iconUrl.isNotBlank() -> {
                    AsyncImage(
                        model = state.iconUrl,
                        contentDescription = null,
                        modifier = Modifier
                            .size(112.dp)
                            .clip(MaterialTheme.shapes.medium),
                    )
                }
                else -> {
                    Box(
                        modifier = Modifier.size(112.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.MenuBook,
                            contentDescription = null,
                            modifier = Modifier.size(64.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Text(
                text = state.name,
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
            )

            val strippedPkgName = state.pkgName
                .removePrefix("js.")
                .substringAfter("eu.kanade.tachiyomi.extension.")

            Text(
                text = strippedPkgName,
                style = MaterialTheme.typography.bodySmall,
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = MaterialTheme.padding.extraLarge,
                    vertical = MaterialTheme.padding.small,
                ),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NovelInfoText(
                modifier = Modifier.weight(1f),
                primaryText = state.version,
                secondaryText = stringResource(MR.strings.ext_info_version),
            )

            VerticalDivider(modifier = Modifier.height(20.dp))

            NovelInfoText(
                modifier = Modifier.weight(if (state.isNsfw) 1.5f else 1f),
                primaryText = LocaleHelper.getSourceDisplayName(state.lang, context),
                secondaryText = stringResource(MR.strings.ext_info_language),
            )

            if (state.isNsfw) {
                VerticalDivider(modifier = Modifier.height(20.dp))

                NovelInfoText(
                    modifier = Modifier.weight(1f),
                    primaryText = stringResource(MR.strings.ext_nsfw_short),
                    primaryTextStyle = MaterialTheme.typography.bodyLarge.copy(
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Medium,
                    ),
                    secondaryText = stringResource(MR.strings.ext_info_age_rating),
                    onClick = onClickAgeRating,
                )
            }
        }

        if ((!state.isBuiltIn && state.isInstalled) || onClickAppInfo != null) {
            Row(
                modifier = Modifier
                    .padding(horizontal = MaterialTheme.padding.medium)
                    .padding(top = MaterialTheme.padding.small),
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
            ) {
                if (!state.isBuiltIn && state.isInstalled) {
                    OutlinedButton(
                        modifier = Modifier.weight(1f),
                        onClick = onClickUninstall,
                    ) {
                        Text(stringResource(MR.strings.ext_uninstall))
                    }
                }

                if (onClickAppInfo != null) {
                    Button(
                        modifier = Modifier.weight(1f),
                        onClick = onClickAppInfo,
                    ) {
                        Text(
                            text = stringResource(MR.strings.ext_app_info),
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    }
                }
            }
        }

        TextPreferenceWidget(
            modifier = Modifier.padding(horizontal = MaterialTheme.padding.small),
            title = stringResource(MR.strings.pref_incognito_mode),
            subtitle = stringResource(MR.strings.pref_incognito_mode_extension_summary),
            icon = rememberAnimatedVectorPainter(
                AnimatedImageVector.animatedVectorResource(R.drawable.anim_incognito),
                state.isIncognito,
            ),
            widget = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Switch(
                        checked = state.isIncognito,
                        onCheckedChange = onExtIncognitoChange,
                        modifier = Modifier.padding(start = TrailingWidgetBuffer),
                    )
                }
            },
        )

        HorizontalDivider()
    }
}

@Composable
private fun NovelInfoText(
    primaryText: String,
    secondaryText: String,
    modifier: Modifier = Modifier,
    primaryTextStyle: TextStyle = MaterialTheme.typography.bodyLarge,
    onClick: (() -> Unit)? = null,
) {
    val clickableModifier = if (onClick != null) {
        Modifier.clickable(interactionSource = null, indication = null, onClick = onClick)
    } else {
        Modifier
    }

    Column(
        modifier = modifier.then(clickableModifier),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = primaryText,
            textAlign = TextAlign.Center,
            style = primaryTextStyle,
        )

        Text(
            text = secondaryText + if (onClick != null) " ⓘ" else "",
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
        )
    }
}

@Composable
private fun NovelSourceSwitchPreference(
    item: NovelExtensionSourceItem,
    onClickSourcePreferences: (sourceId: Long) -> Unit,
    onClickSource: (sourceId: Long) -> Unit,
    onDictProfileClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current

    TextPreferenceWidget(
        modifier = modifier,
        title = if (item.labelAsName) {
            item.source.name
        } else {
            LocaleHelper.getSourceDisplayName(item.source.lang, context)
        },
        widget = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (item.hasSettings) {
                    IconButton(onClick = { onClickSourcePreferences(item.source.id) }) {
                        Icon(
                            imageVector = Icons.Outlined.Settings,
                            contentDescription = stringResource(MR.strings.label_settings),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }

                IconButton(onClick = onDictProfileClick) {
                    Icon(
                        imageVector = Icons.Outlined.MenuBook,
                        contentDescription = stringResource(MR.strings.pref_dict_profile_override_source),
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }

                Switch(
                    checked = item.enabled,
                    onCheckedChange = null,
                    modifier = Modifier.padding(start = TrailingWidgetBuffer),
                )
            }
        },
        onPreferenceClick = { onClickSource(item.source.id) },
    )
}
