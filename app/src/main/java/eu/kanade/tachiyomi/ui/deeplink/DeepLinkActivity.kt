package eu.kanade.tachiyomi.ui.deeplink

import android.app.Activity
import android.app.SearchManager
import android.content.Intent
import android.os.Bundle
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.ui.player.PlayerActivity
import eu.kanade.tachiyomi.ui.youtube.YouTubeResolver

class DeepLinkActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val youtubeUrl = listOfNotNull(
            intent.dataString,
            intent.getStringExtra(SearchManager.QUERY),
            intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString(),
        ).firstNotNullOfOrNull(YouTubeResolver::extractVideoUrl)

        val target = if (youtubeUrl != null) {
            PlayerActivity.newYoutubeIntent(applicationContext, youtubeUrl).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            intent.apply {
                flags = flags or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
                setClass(applicationContext, MainActivity::class.java)
            }
        }
        startActivity(target)
        finish()
    }
}
