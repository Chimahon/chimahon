package desktop.oauth

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.google.api.client.googleapis.auth.oauth2.GoogleAuthorizationCodeTokenRequest
import com.google.api.client.googleapis.auth.oauth2.GoogleClientSecrets
import com.google.api.client.http.GenericUrl
import com.google.api.client.http.javanet.NetHttpTransport
import com.google.api.client.json.gson.GsonFactory
import eu.kanade.domain.sync.SyncPreferences
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.awt.Desktop
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.net.URLDecoder

/**
 * Desktop OAuth loopback receiver.
 *
 * Android sign-in flows (Google Drive sync, trackers) use custom-scheme
 * deep links (`app.chimahon.google.oauth:/oauth2redirect`, `komikku://…-auth`)
 * that no desktop intent dispatcher can deliver. This handler intercepts the
 * existing `ACTION_VIEW` intents in the app's activity-start route: it starts
 * a one-shot loopback HTTP server, rewrites the redirect_uri (query or
 * fragment) to `http://127.0.0.1:<port>/oauth2redirect`, opens the rewritten
 * URL in the default browser, waits for the callback, then feeds a synthetic
 * deep-link [Uri] into the *existing* upstream handlers
 * ([GoogleDriveService.handleAuthorizationCode] / tracker login handlers via
 * the same host routing as `TrackLoginActivity`). No upstream code changes;
 * token exchange/refresh/storage all stay in shared code.
 *
 * Providers whose redirect_uri is not registered for loopback (most tracker
 * apps register only their custom scheme) will still fail at the provider —
 * the loopback rewrite is harmless there and the failure surfaces as the
 * provider's own redirect_uri error, identical to opening the URL manually.
 * AniList (implicit token in fragment, no redirect_uri param) and MAL
 * (PKCE, no redirect_uri param) complete purely via the fragment/query
 * capture. TTU novel sync already uses the device-code flow and needs no
 * handling here.
 */
object DesktopOAuthLoopback {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Custom-scheme hosts from upstream OAuth activities, mapped to handlers. */
    private val trackerHosts = setOf(
        "anilist-auth",
        "bangumi-auth",
        "mangabaka-auth",
        "myanimelist-auth",
        "shikimori-auth",
        "simkl-auth",
    )

    private const val DRIVE_HOST = "app.chimahon.google.oauth"

    /**
     * If [intent] is an OAuth browser launch, handle it and return true.
     * Otherwise return false so the normal activity routing continues.
     */
    fun tryHandle(context: Context, intent: Intent): Boolean {
        if (intent.action != Intent.ACTION_VIEW) return false
        val url = intent.dataString ?: return false
        val parsed = runCatching { URI(url) }.getOrNull() ?: return false
        val scheme = parsed.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return false

        val queryParams = parseParams(parsed.rawQuery)
        val fragmentParams = parseParams(parsed.rawFragment)
        val redirectUri = queryParams["redirect_uri"]
        val isDrive = redirectUri?.startsWith("$DRIVE_HOST:") == true ||
            redirectUri?.contains("google.oauth") == true
        val trackerHost = redirectUri?.let { deepLinkHost(it) }?.takeIf { it in trackerHosts }
        // AniList/MAL send no redirect_uri; detect them by their authorize URLs.
        val implicitTrackerHost = when {
            trackerHost != null -> trackerHost
            url.contains("anilist.co/api/v2/oauth/authorize") ||
                url.contains("anilist.co/oauth/authorize") -> "anilist-auth"
            url.contains("myanimelist.net/v1/oauth2/authorize") -> "myanimelist-auth"
            else -> null
        }
        if (!isDrive && implicitTrackerHost == null) return false

        val deepLinkHost = if (isDrive) DRIVE_HOST else implicitTrackerHost!!
        scope.launch {
            runCatching { awaitCallback(context, url, deepLinkHost, isDrive) }
                .onFailure { err ->
                    System.err.println("[desktop-oauth] loopback flow failed: $err")
                    withContext(Dispatchers.Main) {
                        runCatching { context.toast("Sign-in failed: ${err.message ?: err}") }
                    }
                }
        }
        return true
    }

    private suspend fun awaitCallback(
        context: Context,
        authorizeUrl: String,
        deepLinkHost: String,
        isDrive: Boolean,
    ) {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val loopbackRedirect = "http://127.0.0.1:$port/oauth2redirect"
        val rewritten = rewriteRedirectUri(authorizeUrl, loopbackRedirect)
        System.err.println("[desktop-oauth] opening browser for $deepLinkHost (loopback port $port)")
        val browsed = runCatching {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI(rewritten))
                true
            } else {
                false
            }
        }.getOrDefault(false)
        if (!browsed) {
            server.close()
            withContext(Dispatchers.Main) {
                runCatching { context.toast("Could not open browser for sign-in") }
            }
            return
        }
        val callback = withContext(Dispatchers.IO) {
            server.soTimeout = 300_000
            try {
                val socket = server.accept()
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                val requestLine = reader.readLine() ?: ""
                // Drain headers (not needed beyond the request line).
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                }
                val response = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nConnection: close\r\n\r\n" +
                    "<html><body style=\"font-family:sans-serif;text-align:center;padding:48px\">" +
                    "<h2>Sign-in complete</h2><p>You can close this tab and return to Chimahon.</p>" +
                    "</body></html>"
                socket.getOutputStream().write(response.toByteArray(Charsets.UTF_8))
                socket.getOutputStream().flush()
                socket.close()
                parseRequestTarget(requestLine)
            } finally {
                server.close()
            }
        }
        val syntheticUri = buildSyntheticDeepLink(deepLinkHost, callback)
        withContext(Dispatchers.Main) {
            if (isDrive) {
                handleDriveCallback(context, syntheticUri, loopbackRedirect)
            } else {
                handleTrackerCallback(context, syntheticUri)
            }
        }
    }

    /**
     * Drive: exchange the authorization code using the exact [loopbackRedirect]
     * sent to Google's /auth endpoint (upstream's `handleAuthorizationCode`
     * hardcodes Android's custom-scheme REDIRECT_URI, which Google rejects with
     * `redirect_uri_mismatch`), then persist the tokens in [SyncPreferences] so
     * upstream `GoogleDriveSyncService` picks them up verbatim.
     */
    private fun handleDriveCallback(context: Context, uri: Uri, loopbackRedirect: String) {
        val code = uri.getQueryParameter("code")
        val error = uri.getQueryParameter("error")
        if (code == null) {
            context.toast("Google Drive sign-in failed: ${error ?: "no code returned"}")
            return
        }
        scope.launch {
            try {
                val jsonFactory = GsonFactory.getDefaultInstance()
                val secrets = context.assets.open("client_secrets.json").reader().use {
                    GoogleClientSecrets.load(jsonFactory, it)
                }
                val tokenResponse = GoogleAuthorizationCodeTokenRequest(
                    NetHttpTransport(),
                    jsonFactory,
                    secrets.installed.clientId,
                    secrets.installed.clientSecret,
                    code,
                    loopbackRedirect,
                ).apply {
                    grantType = "authorization_code"
                    tokenServerUrl = GenericUrl("https://oauth2.googleapis.com/token")
                }.execute()

                val syncPreferences = Injekt.get<SyncPreferences>()
                syncPreferences.googleDriveAccessToken().set(tokenResponse.accessToken ?: "")
                tokenResponse.refreshToken?.takeIf { it.isNotBlank() }?.let {
                    syncPreferences.googleDriveRefreshToken().set(it)
                }
                withContext(Dispatchers.Main) {
                    runCatching { context.toast("Google Drive sign-in successful") }
                }
            } catch (e: Exception) {
                System.err.println("[desktop-oauth] drive callback failed: $e")
                withContext(Dispatchers.Main) {
                    runCatching { context.toast("Google Drive sign-in failed: ${e.message ?: e}") }
                }
            }
        }
    }

    /**
     * Trackers: mirror `TrackLoginActivity.handleResult` host routing using
     * the same TrackerManager login calls (shared code, no duplication of
     * token exchange logic beyond the activity's dispatch itself).
     */
    private fun handleTrackerCallback(context: Context, uri: Uri) {
        val data = mutableMapOf<String, String?>()
        val query = uri.getEncodedQuery()
        val fragment = uri.getEncodedFragment()
        val raw = !query.isNullOrBlank() && uri.queryParameterNames.isNotEmpty() ||
            uri.getQueryParameterNames().isNotEmpty()
        if (raw) {
            for (key in uri.queryParameterNames) {
                data[key] = uri.getQueryParameter(key)
            }
            for (key in uri.getQueryParameterNames()) {
                data[key] = uri.getQueryParameter(key)
            }
        } else {
            val source = when {
                !uri.getEncodedQuery().isNullOrBlank() -> uri.getEncodedQuery()
                !uri.getEncodedFragment().isNullOrBlank() -> uri.getEncodedFragment()
                else -> null
            }
            source?.split("&")?.filter { it.isNotBlank() }?.forEach { part ->
                val kv = part.split("=", limit = 2)
                data[Uri.decode(kv[0])] = kv.getOrNull(1)?.let(Uri::decode)
            }
        }
        val trackerManager = runCatching { Injekt.get<TrackerManager>() }.getOrNull()
        if (trackerManager == null) {
            context.toast("Tracker service unavailable")
            return
        }
        scope.launch {
            runCatching {
                when (uri.host) {
                    "anilist-auth" -> data["access_token"]?.let { trackerManager.aniList.login(it) }
                        ?: trackerManager.aniList.logout()
                    "bangumi-auth" -> trackerManager.bangumi.login(data["code"] ?: "")
                    "mangabaka-auth" -> trackerManager.mangabaka.login(data["code"] ?: "")
                    "myanimelist-auth" -> trackerManager.myAnimeList.login(data["code"] ?: "")
                    "shikimori-auth" -> trackerManager.shikimori.login(data["code"] ?: "")
                    "simkl-auth" -> trackerManager.simkl.login(data["code"] ?: "")
                    else -> Unit
                }
            }.onSuccess {
                withContext(Dispatchers.Main) {
                    runCatching { context.toast("Tracker sign-in successful") }
                }
            }.onFailure { err ->
                System.err.println("[desktop-oauth] tracker callback failed (${uri.host}): $err")
                withContext(Dispatchers.Main) {
                    runCatching { context.toast("Tracker sign-in failed: ${err.message ?: err}") }
                }
            }
        }
    }

    // -- URI helpers (string-level; loopback rewrite must be byte-accurate) --

    private fun rewriteRedirectUri(url: String, loopbackRedirect: String): String {
        val marker = "redirect_uri="
        val idx = url.indexOf(marker)
        if (idx < 0) return url
        val valueStart = idx + marker.length
        val valueEnd = url.indexOf('&', valueStart).let { if (it < 0) url.length else it }
        val encoded = java.net.URLEncoder.encode(loopbackRedirect, "UTF-8")
        return url.substring(0, valueStart) + encoded + url.substring(valueEnd)
    }

    private fun parseParams(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return raw.split("&").filter { it.isNotBlank() }.associate { part ->
            val kv = part.split("=", limit = 2)
            URLDecoder.decode(kv[0], "UTF-8") to (kv.getOrNull(1)?.let {
                URLDecoder.decode(it, "UTF-8")
            } ?: "")
        }
    }

    private fun deepLinkHost(deepLink: String): String? {
        val uri = runCatching { URI(deepLink) }.getOrNull() ?: return null
        return uri.host?.lowercase()
    }

    private fun parseRequestTarget(requestLine: String): Map<String, String> {
        // e.g. GET /oauth2redirect?code=...#access_token=... HTTP/1.1
        val target = requestLine.split(" ").getOrNull(1) ?: return emptyMap()
        val qIdx = target.indexOf('?')
        val fIdx = target.indexOf('#')
        val result = mutableMapOf<String, String>()
        if (qIdx >= 0) {
            val end = if (fIdx > qIdx) fIdx else target.length
            result.putAll(parseParams(target.substring(qIdx + 1, end)))
        }
        if (fIdx >= 0) {
            result.putAll(parseParams(target.substring(fIdx + 1)))
        }
        return result
    }

    private fun buildSyntheticDeepLink(host: String, params: Map<String, String>): Uri {
        val query = params.entries.joinToString("&") { (k, v) ->
            "${java.net.URLEncoder.encode(k, "UTF-8")}=${java.net.URLEncoder.encode(v, "UTF-8")}"
        }
        val scheme = when (host) {
            "bangumi-auth", "shikimori-auth" -> "komikku"
            "simkl-auth" -> "aniyomi"
            else -> "chimahon"
        }
        val link = if (query.isEmpty()) "$scheme://$host" else "$scheme://$host?$query"
        return Uri.parse(link)
    }
}
