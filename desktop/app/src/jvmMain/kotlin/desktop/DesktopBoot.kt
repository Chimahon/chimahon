package desktop

import android.app.Application
import desktop.ui.addDesktopCoilComponents
import desktopand.DesktopApplication
import eu.kanade.domain.AnimeDomainModule
import eu.kanade.domain.DomainModule
import eu.kanade.domain.KMKDomainModule
import eu.kanade.domain.SYDomainModule
import eu.kanade.tachiyomi.di.AppModule
import eu.kanade.tachiyomi.di.PreferenceModule
import eu.kanade.tachiyomi.di.SYPreferenceModule
import dev.mihon.injekt.patchInjekt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import mihon.domain.extension.interactor.AddExtensionStore
import mihon.domain.extension.repository.ExtensionStoreRepository
import tachiyomi.domain.storage.service.StoragePreferences
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.addSingletonFactory
import uy.kohesive.injekt.api.get

/** Extension store used by the desktop bootstrap (same link a user pastes). */
const val KEIYOUSHI_REPO_URL =
    "https://raw.githubusercontent.com/keiyoushi/extensions/repo/index.json"

/**
 * Boots the real Chimahon dependency graph on desktop.
 *
 * Mirrors App.onCreate's module import order using upstream [AppModule]
 * directly (desktop SQLite backing lives in `AndroidSqliteDriver`).
 */
fun bootDesktop(application: Application = DesktopApplication()): Application {
    patchInjekt()

    // App.onCreate installs the logcat logger on Android; the desktop boot
    // mirrors that so real app/reader diagnostics reach the console.
    try {
        if (!logcat.LogcatLogger.isInstalled) {
            logcat.LogcatLogger.install()
            logcat.LogcatLogger.loggers += logcat.AndroidLogcatLogger(logcat.LogPriority.VERBOSE)
        }
    } catch (t: Throwable) {
        System.err.println("[desktop] logcat logger install failed: $t")
    }

    Injekt.importModule(PreferenceModule(application))
    Injekt.importModule(SYPreferenceModule(application))
    Injekt.importModule(DomainModule())
    Injekt.importModule(AnimeDomainModule())
    Injekt.importModule(KMKDomainModule())
    Injekt.importModule(SYDomainModule())
    Injekt.importModule(AppModule(application))

    // Desktop release service: tracks Android v* tags & changelogs while routing
    // downloads to the rolling desktop-channel manifest.
    Injekt.addSingletonFactory<tachiyomi.domain.release.service.ReleaseService> {
        desktop.updater.DesktopReleaseService(Injekt.get(), Injekt.get())
    }

    // NOTE: intentionally NOT calling WorkManager.initialize(...) — the real
    // patched work-runtime needs Room (excluded on desktop). Execution is
    // provided by DesktopWorkManager via Injekt (see Context.workManager
    // usage in jobs); getInstance(context) call sites are out of scope here.

    // The default storage folder (~/Chimahon/Chimahon) may not exist on a
    // fresh install; create it so onboarding's storage step starts valid and
    // StorageManager can create downloads/local subfolders beneath it.
    try {
        val storageDir = Injekt.get<StoragePreferences>().baseStorageDirectory().get()
        val uri = java.net.URI(storageDir)
        if ("file" == uri.scheme) {
            // Handles file:///C:/, file:/C:/ and our leaf's file://C:/ forms.
            var path = uri.path ?: ""
            val auth = uri.authority
            if (auth != null && auth.length == 2 && auth[1] == ':' && path.startsWith("/")) {
                path = auth + path
            }
            if (path.length > 2 && path[0] == '/' && path[2] == ':') {
                path = path.substring(1)
            }
            val dir = java.io.File(path)
            dir.mkdirs()
            System.err.println("[desktop] storage dir: ${dir.absolutePath} exists=${dir.isDirectory}")
        } else {
            System.err.println("[desktop] storage dir (non-file based, left as-is): $storageDir")
        }
    } catch (t: Throwable) {
        System.err.println("[desktop] default storage dir create failed: $t")
    }

    // Android derives its default User-Agent from the WebView/browser; desktop
    // has no WebView challenge solver, so seed the same user-editable
    // NetworkPreferences.defaultUserAgent() preference with the app's client
    // User-Agent on first run. Custom values chosen by the user are preserved
    // and used everywhere NetworkHelper/HttpSource sends requests.
    try {
        val userAgent = Injekt.get<eu.kanade.tachiyomi.network.NetworkPreferences>().defaultUserAgent()
        if (!userAgent.isSet()) {
            userAgent.set("Mihon/0.19.0")
        }
    } catch (t: Throwable) {
        System.err.println("[desktop] default user-agent seed failed: $t")
    }

    // Use Chimahon's real Coil ImageLoader factory (App.newImageLoader) so
    // cover fetchers/keyers and decoders are registered on the JVM runtime,
    // augmented with desktop Drawable/Bitmap fetchers and Windows file path mapping.
    try {
        val baseLoader = eu.kanade.tachiyomi.App().newImageLoader(application)
        val loader = baseLoader.newBuilder()
            .components {
                addDesktopCoilComponents()
            }
            .build()
        coil3.SingletonImageLoader.setUnsafe(loader)
        System.err.println("[desktop] image loader installed from App.newImageLoader (+ desktop Coil components)")
    } catch (t: Throwable) {
        System.err.println("[desktop] image loader setup failed: $t")
        t.printStackTrace()
    }

    // Same path as pasting a repo link in Extensions > Stores: fetch and
    // persist the Keiyoushi store if no store exists yet. Run in the background
    // so startup UI is never blocked on database or network I/O.
    CoroutineScope(Dispatchers.IO).launch {
        try {
            val repository = Injekt.get<ExtensionStoreRepository>()
            if (repository.getAll().isEmpty()) {
                Injekt.get<AddExtensionStore>()(KEIYOUSHI_REPO_URL)
            }
        } catch (t: Throwable) {
            System.err.println("[desktop] extension store bootstrap failed: $t")
        }
    }

    return application
}
