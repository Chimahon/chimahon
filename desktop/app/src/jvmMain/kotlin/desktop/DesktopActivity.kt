package desktop

import android.content.Context
import androidx.fragment.app.DesktopFragmentManager
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentManager

/** The window's activity: shared screens cast LocalContext to it, as they do to MainActivity on Android. */
class DesktopActivity(base: Context) : FragmentActivity() {

    init {
        attachBaseContext(base)
    }

    private val fragmentManager = DesktopFragmentManager(this)

    override fun getSupportFragmentManager(): FragmentManager = fragmentManager
}
