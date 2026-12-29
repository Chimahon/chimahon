package chimahon.nativeepub

/**
 * JNI surface of the vendored native EPUB engine (sources in
 * `chimahon/src/main/cpp/native_epub/`, compiled into the same
 * `dictionary_core` library as the dictionary renderer so HarfBuzz and
 * FreeType are built and linked exactly once).
 *
 * Two book shapes exist, mirroring Chimahon's EpubBook:
 *  - ZIP-backed: [openBook]
 *  - virtual/extracted: [openExternal] + [setChapterOverride] (per-chapter
 *    XHTML for web sources; images/CSS read from the mirrored base dir)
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
    /** Sets display density (px per CSS px) on the book so intrinsic/CSS-px images scale independently of font size. */
    @JvmStatic external fun setDisplayDensity(handle: Long, density: Float)
    @JvmStatic external fun closeBook(handle: Long)
    @JvmStatic external fun readResource(book: Long, resource: String): ByteArray?
    @JvmStatic external fun search(book: Long, query: String, limit: Int): String
    @JvmStatic external fun textAround(book: Long, spine: Int, offset: Int, limit: Int): String
    @JvmStatic external fun openDocument(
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
     *  (tap lookup, WebView parity), mode 2 = same as mode 1 but snapped back
     *  to the start of the tapped word. -1 when the point is on no character. */
    @JvmStatic external fun wordAt(document: Long, page: Int, x: Float, y: Float, mode: Int): Long
    /** Matched subrange -> source bytes. UTF-16 offset, code-point count. */
    @JvmStatic external fun selectionTrim(
        document: Long, page: Int, begin: Int, end: Int, startOffset: Int, charCount: Int,
    ): Long

    /** One-pass {word, sentence, rects} JSON for a source range on a page. */
    @JvmStatic external fun selectionLookup(document: Long, page: Int, begin: Int, end: Int): String
    @JvmStatic external fun selectionRects(document: Long, page: Int, begin: Int, end: Int): FloatArray

    /** First/last selected fragment bounds, x0,y0,w0,h0,x1,y1,w1,h1 (handle anchors). */
    @JvmStatic external fun selectionEndpoints(document: Long, page: Int, begin: Int, end: Int): FloatArray
    @JvmStatic external fun isVertical(document: Long): Boolean
    @JvmStatic external fun isVerticalRtl(document: Long): Boolean
    @JvmStatic external fun isHorizontalRtl(document: Long): Boolean
    /** Total content extent along the reading axis in continuous mode (px). */
    @JvmStatic external fun continuousExtent(document: Long): Float
    /** Exact reading-axis offset (px >= 0) for a source byte offset in continuous mode, or -1f. */
    @JvmStatic external fun continuousOffsetForSource(document: Long, source: Int): Float
    /** Source byte offset at a reading-axis offset (px) in continuous mode, or -1. */
    @JvmStatic external fun continuousSourceAtOffset(document: Long, readOffset: Float): Int
    /** Exact reading-axis offset (px >= 0) for an element id/anchor in continuous mode, or -1f. */
    @JvmStatic external fun continuousOffsetForId(document: Long, id: String): Float
    /**
     * Renders [page] into [out] (a direct ByteBuffer of at least
     * width*height*4 bytes) and returns bytes written, or -1 on failure.
     * Zero-copy: no per-render ByteArray allocation on the JNI boundary.
     */
    @JvmStatic external fun renderPageInto(document: Long, page: Int, out: java.nio.ByteBuffer): Int
    @JvmStatic external fun closeDocument(document: Long)
}
