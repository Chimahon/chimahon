package eu.kanade.tachiyomi.ui.dictionary

import android.app.KeyguardManager
import android.content.Context
import android.graphics.Bitmap
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import eu.kanade.tachiyomi.util.view.setComposeContent
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class ScreenLookupAssistant : VoiceInteractionService()

class ScreenLookupSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = ScreenLookupSession(this)
}

private class ScreenLookupSession(context: Context) : VoiceInteractionSession(context) {
    private val owner = OverlayLifecycleOwner()
    private var frame by mutableStateOf<Bitmap?>(null)
    private var back: (() -> Boolean)? = null
    private var awaitingScreenshot = false

    override fun onCreate() {
        super.onCreate()
        owner.performCreate()
        owner.performStart()
        owner.performResume()
    }

    override fun onCreateContentView(): View {
        // Host the existing lookup in Android's assist window. No overlay or projection service.
        window?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        return ComposeView(context).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            setComposeContent {
                frame?.let { screenshot ->
                    ScreenLookupOverlay(
                        screenshot = screenshot,
                        activeProfile = Injekt.get<DictionaryPreferences>().profileStore.getActiveProfile(),
                        onClose = { hide() },
                        onBack = { back = it },
                    )
                }
            }
        }
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        frame = null
        back = null
        awaitingScreenshot = true
        if (showFlags and SHOW_WITH_SCREENSHOT == 0) unavailable()
    }

    override fun onHandleScreenshot(screenshot: Bitmap?) {
        if (!awaitingScreenshot) return
        awaitingScreenshot = false
        if (screenshot == null || context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != false) {
            unavailable()
            return
        }
        // OCR needs CPU-readable pixels. Android may supply a hardware-backed image.
        frame = if (screenshot.config == Bitmap.Config.HARDWARE) {
            screenshot.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            screenshot
        }
        if (frame == null) unavailable()
    }

    private fun unavailable() {
        awaitingScreenshot = false
        Toast.makeText(context, "Screen unavailable. Check assistant screenshot access or try another app.",
            Toast.LENGTH_LONG).show()
        hide()
    }

    override fun onBackPressed() {
        if (back?.invoke() != true) hide()
    }

    override fun onHide() {
        awaitingScreenshot = false
        frame = null
        back = null
        super.onHide()
    }

    override fun onDestroy() {
        owner.performDestroy()
        super.onDestroy()
    }
}
