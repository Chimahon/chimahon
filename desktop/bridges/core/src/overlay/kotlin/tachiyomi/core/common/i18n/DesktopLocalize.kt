package tachiyomi.core.common.i18n

import android.content.Context
import dev.icerock.moko.resources.desc.StringDesc

/**
 * The Android artifact exposes StringDesc.toString(Context); the JVM artifact
 * resolves the same generated bundles through the classloader.
 */
@Suppress("UNUSED_PARAMETER")
fun StringDesc.toString(context: Context): String = localized()