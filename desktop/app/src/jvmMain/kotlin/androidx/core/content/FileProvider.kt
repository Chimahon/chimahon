package androidx.core.content

import android.content.Context
import android.net.Uri
import java.io.File

/**
 * Desktop leaf for `androidx.core.content.FileProvider`.
 *
 * Shared Android code (`File.getUriCompat`, used by `ImageSaver` for cached
 * share/copy images and saved pages) asks for a content-provider URI. PC has
 * no ContentProvider/authority metadata; `file://` URIs are directly readable
 * by the desktop runtime's ContentResolver and OS tools, so hand those back.
 */
object FileProvider {
    @JvmStatic
    fun getUriForFile(context: Context, authority: String, file: File): Uri {
        return Uri.fromFile(file)
    }

    @JvmStatic
    fun getUriForFile(context: Context, authority: String, file: File, displayName: String?): Uri {
        return Uri.fromFile(file)
    }
}
