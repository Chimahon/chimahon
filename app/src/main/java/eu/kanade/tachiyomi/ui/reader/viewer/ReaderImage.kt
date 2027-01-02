package eu.kanade.tachiyomi.ui.reader.viewer

import androidx.annotation.WorkerThread
import okio.BufferedSource
import tachiyomi.core.common.util.system.ImageUtil

/** Probe each page once in the loader, before handing its source to the view. */
internal class ReaderImage @WorkerThread constructor(val source: BufferedSource) {
    val isAnimated = ImageUtil.isAnimatedAndSupported(source)
    val size = ImageUtil.getImageSize(source)
    val isWide = size.width > size.height
    val canUseHardwareBitmap = !isAnimated && ImageUtil.canUseHardwareBitmap(size)
}
