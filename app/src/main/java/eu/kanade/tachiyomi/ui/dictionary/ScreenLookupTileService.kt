package eu.kanade.tachiyomi.ui.dictionary

import android.app.ActivityManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import eu.kanade.tachiyomi.R

class LiveReadingTileService : ScreenLookupTileService() {
    override val live = true
}

open class ScreenLookupTileService : TileService() {
    protected open val live = false

    override fun onStartListening() {
        super.onStartListening()
        updateTile()
    }

    override fun onClick() {
        super.onClick()
        if (live && ScreenLookupServiceState.isRunning.value && !ScreenLookupServiceState.live) return
        if (isScreenLookupRunning()) {
            ScreenLookupService.stop(this)
            updateTile(active = false)
            return
        }

        startPermissionActivity()
    }

    private fun isScreenLookupRunning(): Boolean {
        if (live) return ScreenLookupServiceState.live
        val manager = getSystemService(ACTIVITY_SERVICE) as? ActivityManager ?: return false
        val targetClass = ScreenLookupService::class.java.name
        return runCatching {
            @Suppress("DEPRECATION")
            manager.getRunningServices(Int.MAX_VALUE).any {
                it.service.className == targetClass
            }
        }.getOrDefault(false)
    }

    private fun startPermissionActivity() {
        val intent = Intent(this, ScreenLookupPermissionActivity::class.java)
            .putExtra(ScreenLookupPermissionActivity.LIVE, live)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pendingIntent = PendingIntent.getActivity(
                this,
                if (live) 2 else 0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            startActivityAndCollapse(pendingIntent)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun updateTile(active: Boolean = isScreenLookupRunning()) {
        qsTile?.apply {
            label = getString(if (live) R.string.live_reading_title else R.string.screen_lookup_title)
            state = when {
                active -> Tile.STATE_ACTIVE
                live && ScreenLookupServiceState.isRunning.value -> Tile.STATE_UNAVAILABLE
                else -> Tile.STATE_INACTIVE
            }
            updateTile()
        }
    }

    companion object {
        fun requestUpdate(context: Context) {
            for (type in listOf(ScreenLookupTileService::class.java, LiveReadingTileService::class.java)) {
                runCatching { requestListeningState(context, ComponentName(context, type)) }
            }
        }
    }
}
