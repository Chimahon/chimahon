package desktop.updater

import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.network.parseAs
import kotlinx.serialization.json.Json
import tachiyomi.data.release.GithubRelease
import tachiyomi.domain.release.interactor.GetApplicationRelease
import tachiyomi.domain.release.model.Release
import tachiyomi.domain.release.service.ReleaseService

/**
 * Desktop [ReleaseService] that tracks Android's `v*` GitHub Releases 1:1 for
 * version numbers and full Markdown changelogs ("What's new" + NewUpdateScreen),
 * while routing downloads to the rolling `desktop-channel`
 * `desktop-manifest.json` (falling back to the release page if unavailable).
 */
class DesktopReleaseService(
    private val networkService: NetworkHelper,
    private val json: Json,
) : ReleaseService {

    override suspend fun latest(arguments: GetApplicationRelease.Arguments): Release? {
        val release = with(json) {
            networkService.client
                .newCall(GET("https://api.github.com/repos/${arguments.repository}/releases/latest"))
                .awaitSuccess()
                .parseAs<GithubRelease>()
        }

        val manifestUrl = "https://github.com/${arguments.repository}/releases/download/" +
            "${DesktopHotUpdater.CHANNEL_TAG}/${DesktopHotUpdater.MANIFEST_NAME}"

        return Release(
            version = release.version,
            info = formatReleaseNotes(release.info),
            releaseLink = release.releaseLink,
            downloadLink = manifestUrl,
            preRelease = release.preRelease,
            draft = release.draft,
        )
    }

    override suspend fun releaseNotes(arguments: GetApplicationRelease.Arguments): List<Release> {
        val manifestUrl = "https://github.com/${arguments.repository}/releases/download/" +
            "${DesktopHotUpdater.CHANNEL_TAG}/${DesktopHotUpdater.MANIFEST_NAME}"
        return with(json) {
            networkService.client
                .newCall(GET("https://api.github.com/repos/${arguments.repository}/releases"))
                .awaitSuccess()
                .parseAs<List<GithubRelease>>()
                .filterNot { it.version == DesktopHotUpdater.CHANNEL_TAG }
                .map { release ->
                    Release(
                        version = release.version,
                        info = formatReleaseNotes(release.info),
                        releaseLink = release.releaseLink,
                        downloadLink = manifestUrl,
                        preRelease = release.preRelease,
                        draft = release.draft,
                    )
                }
        }
    }

    private fun formatReleaseNotes(raw: String): String {
        return raw.substringBeforeLast("<!-->")
            .replace(gitHubUsernameMentionRegex) { mention ->
                "[${mention.value}](https://github.com/${mention.value.substring(1)})"
            }
            .replace(gitHubDownloadBadgeRegex, "")
            .replace(gitHubCommitsCompareRegex) { matchResult ->
                val owner = matchResult.groups["owner"]!!.value
                val repo = matchResult.groups["repo"]!!.value
                val from = matchResult.groups["from"]!!.value
                val to = matchResult.groups["to"]!!.value
                "[$owner/$repo@$from...$to](https://github.com/$owner/$repo/compare/$from...$to)"
            }
    }

    companion object {
        private val gitHubUsernameMentionRegex =
            """\B@([a-zA-Z0-9](?:[a-zA-Z0-9]|-(?=[a-zA-Z0-9])){0,38})\b""".toRegex()
        private val gitHubDownloadBadgeRegex =
            """!\[GitHub Downloads.*]\(https://img\.shields\.io/github/downloads/.*\)""".toRegex()
        private val gitHubCommitsCompareRegex =
            """https://github\.com/(?<owner>[^/]+)/(?<repo>[^/]+)/compare/(?<from>[^.]+)\.\.\.(?<to>.+)""".toRegex()
    }
}
