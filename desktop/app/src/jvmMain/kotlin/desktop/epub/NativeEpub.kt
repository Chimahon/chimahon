package chimahon.nativeepub

import desktop.epub.HostFontProvider

/**
 * Desktop leaf of the upstream `NativeEpub` JNI surface (upstream file excluded
 * in `:apprun`; sources otherwise identical). The only platform adaptation:
 * [openDocument] resolves the font path before crossing JNI, because upstream
 * `NativeReaderView.resolveFontPath()` only knows Android `/system/fonts/...`
 * paths (none exist on desktop) and mishandles desktop `file:` URIs. The JNI
 * export for this function is renamed per-file in `desktop/native-build`
 * (`..._openDocument` -> `..._openDocumentNative`), so [openDocumentNative]
 * binds the untouched upstream `native_epub_jni.cpp`.
 */
object NativeEpub {
    init {
        System.loadLibrary("dictionary_core")
    }

    @JvmStatic external fun openBook(path: String): Long
    @JvmStatic external fun openExternal(
        baseDir: String,
        title: String,
        author: String,
        contentDirectory: String,
        spineHrefs: Array<String>,
    ): Long

    @JvmStatic external fun setChapterOverride(handle: Long, spine: Int, xhtml: String)
    @JvmStatic external fun setDisplayDensity(handle: Long, density: Float)
    @JvmStatic external fun closeBook(handle: Long)
    @JvmStatic external fun readResource(book: Long, resource: String): ByteArray?
    @JvmStatic external fun search(book: Long, query: String, limit: Int): String
    @JvmStatic external fun textAround(book: Long, spine: Int, offset: Int, limit: Int): String

    @JvmStatic
    fun openDocument(
        book: Long,
        spine: Int,
        width: Int,
        height: Int,
        fontPath: String,
        fontScale: Float,
        lineHeight: Float,
        textColor: Int,
        backgroundColor: Int,
        verticalOverride: String?,
        hideFurigana: Boolean,
        sanitizedSheets: String?,
        baseCss: String?,
        continuous: Boolean = false,
    ): Long = openDocumentNative(
        book,
        spine,
        width,
        height,
        HostFontProvider.resolve(fontPath),
        fontScale,
        lineHeight,
        textColor,
        backgroundColor,
        verticalOverride,
        hideFurigana,
        sanitizedSheets,
        baseCss,
        continuous,
    )

    @JvmStatic
    external fun openDocumentNative(
        book: Long,
        spine: Int,
        width: Int,
        height: Int,
        fontPath: String,
        fontScale: Float,
        lineHeight: Float,
        textColor: Int,
        backgroundColor: Int,
        verticalOverride: String?,
        hideFurigana: Boolean,
        sanitizedSheets: String?,
        baseCss: String?,
        continuous: Boolean = false,
    ): Long

    @JvmStatic external fun listeningText(document: Long): IntArray
    @JvmStatic external fun visibleTextBounds(document: Long, page: Int, x: Int, y: Int, width: Int, height: Int): Long
    @JvmStatic external fun pageCount(document: Long): Int
    @JvmStatic external fun pageAnchor(document: Long, page: Int): Int
    @JvmStatic external fun pageForSource(document: Long, source: Int): Int
    @JvmStatic external fun pageForId(document: Long, id: String): Int
    @JvmStatic external fun linkAt(document: Long, page: Int, x: Float, y: Float): String
    @JvmStatic external fun imageAt(document: Long, page: Int, x: Float, y: Float): String
    @JvmStatic external fun caretAt(document: Long, page: Int, x: Float, y: Float): Int

    /** Strict-hit word/phrase at a point. mode 0 = single word (long-press
     *  start), mode 1 = forward phrase to the next sentence delimiter
     *  (tap lookup, WebView parity). -1 when the point is on no character. */
    @JvmStatic external fun wordAt(document: Long, page: Int, x: Float, y: Float, mode: Int): Long
    /** Matched subrange -> source bytes. UTF-16 offset, code-point count. */
    @JvmStatic external fun selectionTrim(
        document: Long, page: Int, begin: Int, end: Int, startOffset: Int, charCount: Int,
    ): Long

    /** One-pass {word, sentence, rects} JSON for a source range on a page. */
    @JvmStatic external fun selectionLookup(document: Long, page: Int, begin: Int, end: Int): String
    @JvmStatic external fun selectionRects(document: Long, page: Int, begin: Int, end: Int): FloatArray

    /** First/last selected fragment bounds: x0,y0,w0,h0,x1,y1,w1,h1 (handle anchors). */
    @JvmStatic external fun selectionEndpoints(document: Long, page: Int, begin: Int, end: Int): FloatArray
    @JvmStatic external fun isVertical(document: Long): Boolean
    @JvmStatic external fun isVerticalRtl(document: Long): Boolean
    @JvmStatic external fun isHorizontalRtl(document: Long): Boolean
    @JvmStatic external fun continuousExtent(document: Long): Float
    @JvmStatic external fun continuousOffsetForSource(document: Long, source: Int): Float
    @JvmStatic external fun continuousSourceAtOffset(document: Long, readOffset: Float): Int
    @JvmStatic external fun continuousOffsetForId(document: Long, id: String): Float

    /**
     * Renders [page] into [out] (a direct ByteBuffer of at least
     * width*height*4 bytes) and returns bytes written, or -1 on failure.
     * Zero-copy: no per-render ByteArray allocation on the JNI boundary.
     */
    @JvmStatic external fun renderPageInto(document: Long, page: Int, out: java.nio.ByteBuffer): Int
    @JvmStatic external fun closeDocument(document: Long)
}
