package desktop.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import coil3.ComponentRegistry
import coil3.ImageLoader
import coil3.Uri
import coil3.asImage
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.File
import java.net.URI

/**
 * Registers desktop-only Coil 3 components missing from `coil-core-jvm`:
 * - [DesktopLocalFileFetcher]: streams local file URIs through Coil's native [ImageSource]
 *   pipeline (works on both Linux `/...` / `file:///...` and Windows `file://C:\...` / `C:\...`,
 *   which upstream Android code constructs via `"file://${file.absolutePath}"`).
 * - [DesktopDrawableFetcher] & [DesktopBitmapFetcher]: renders Android `Drawable` / `Bitmap`
 *   models passed directly to `AsyncImage` (e.g. installed anime extension icons).
 */
fun ComponentRegistry.Builder.addDesktopCoilComponents(): ComponentRegistry.Builder = apply {
    add(DesktopLocalFileFetcher.Factory())
    add(DesktopDrawableFetcher.Factory())
    add(DesktopBitmapFetcher.Factory())
}

private class DesktopLocalFileFetcher(private val file: File) : Fetcher {
    override suspend fun fetch(): FetchResult = SourceFetchResult(
        source = ImageSource(file.toOkioPath(), FileSystem.SYSTEM),
        mimeType = null,
        dataSource = DataSource.DISK,
    )

    class Factory : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
            val raw = data.toString()
            val file = resolveLocalFile(data.scheme, raw) ?: return null
            if (!file.isFile) return null
            return DesktopLocalFileFetcher(file)
        }

        private fun resolveLocalFile(scheme: String?, raw: String): File? {
            if (scheme == null) {
                return File(raw).takeIf { it.isAbsolute }
            }
            // Windows drive letter parsed by Coil's StringMapper as a 1-char URI scheme (e.g. "C:\...")
            if (scheme.length == 1 && scheme[0].isLetter()) {
                return File(raw)
            }
            if (scheme.equals("file", ignoreCase = true)) {
                return runCatching { File(URI(raw)) }.getOrNull()
                    ?: File(
                        raw.removePrefix("file://").let { rest ->
                            if (rest.length >= 3 && rest[0] == '/' && rest[1].isLetter() && rest[2] == ':') {
                                rest.substring(1)
                            } else {
                                rest
                            }
                        },
                    )
            }
            return null
        }
    }
}

private class DesktopBitmapFetcher(private val bitmap: Bitmap) : Fetcher {
    override suspend fun fetch(): FetchResult? {
        if (bitmap.isRecycled) return null
        return ImageFetchResult(
            image = bitmap.asImage(),
            isSampled = false,
            dataSource = DataSource.MEMORY,
        )
    }

    class Factory : Fetcher.Factory<Bitmap> {
        override fun create(data: Bitmap, options: Options, imageLoader: ImageLoader): Fetcher =
            DesktopBitmapFetcher(data)
    }
}

private class DesktopDrawableFetcher(private val drawable: Drawable) : Fetcher {
    override suspend fun fetch(): FetchResult? {
        val bmp = if (drawable is BitmapDrawable && drawable.bitmap != null && !drawable.bitmap.isRecycled) {
            drawable.bitmap
        } else {
            val w = drawable.intrinsicWidth.takeIf { it > 0 } ?: 96
            val h = drawable.intrinsicHeight.takeIf { it > 0 } ?: 96
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            drawable.setBounds(0, 0, w, h)
            drawable.draw(canvas)
            out
        }
        return ImageFetchResult(
            image = bmp.asImage(),
            isSampled = false,
            dataSource = DataSource.MEMORY,
        )
    }

    class Factory : Fetcher.Factory<Drawable> {
        override fun create(data: Drawable, options: Options, imageLoader: ImageLoader): Fetcher =
            DesktopDrawableFetcher(data)
    }
}
