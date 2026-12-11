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
    @JvmStatic external fun closeBook(handle: Long)
    @JvmStatic external fun spineCount(handle: Long): Int
    @JvmStatic external fun spineHref(handle: Long, index: Int): String
    @JvmStatic external fun title(handle: Long): String
    @JvmStatic external fun author(handle: Long): String
    @JvmStatic external fun cover(handle: Long): ByteArray?

    @JvmStatic external fun chapterTitle(handle: Long, index: Int): String
    @JvmStatic external fun toc(handle: Long): String
    @JvmStatic external fun search(book: Long, query: String, limit: Int): String
    @JvmStatic external fun textAround(book: Long, spine: Int, offset: Int, limit: Int): String
    @JvmStatic external fun resolveLink(book: Long, base: String, href: String): String?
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
    ): Long

    @JvmStatic external fun pageCount(document: Long): Int
    @JvmStatic external fun pageAnchor(document: Long, page: Int): Int
    @JvmStatic external fun pageForSource(document: Long, source: Int): Int
    @JvmStatic external fun pageForId(document: Long, id: String): Int
    @JvmStatic external fun linkAt(document: Long, page: Int, x: Float, y: Float): String
    @JvmStatic external fun imageAt(document: Long, page: Int, x: Float, y: Float): String
    @JvmStatic external fun caretAt(document: Long, page: Int, x: Float, y: Float): Int
    @JvmStatic external fun charStep(document: Long, page: Int, offset: Int, delta: Int): Int
    @JvmStatic external fun wordRangeAt(book: Long, spine: Int, offset: Int): Long
    @JvmStatic external fun charRangeAt(document: Long, page: Int, x: Float, y: Float): Long
    @JvmStatic external fun textRange(book: Long, spine: Int, begin: Int, end: Int): String
    /** Strict-hit word/phrase at a point. mode 0 = single word (long-press
     *  start), mode 1 = forward phrase to the next sentence delimiter
     *  (tap lookup, WebView parity). -1 when the point is on no character. */
    @JvmStatic external fun wordAt(document: Long, page: Int, x: Float, y: Float, mode: Int): Long
    @JvmStatic external fun selectionText(document: Long, page: Int, begin: Int, end: Int): String
    /** Maps a dictionary-matched subrange of the selection text (startOffset
     *  in UTF-16 units, charCount in code points — the units the lookup
     *  layer reports) back to a source byte range over the laid-out
     *  fragments. Packed (begin << 32) | end, or -1. */
    @JvmStatic external fun selectionTrim(
        document: Long, page: Int, begin: Int, end: Int, startOffset: Int, charCount: Int,
    ): Long
    @JvmStatic external fun selectionInfo(document: Long, page: Int, begin: Int, end: Int): String

    /** One-pass {word, sentence, rects} JSON for a source range on a page. */
    @JvmStatic external fun selectionLookup(document: Long, page: Int, begin: Int, end: Int): String
    @JvmStatic external fun dumpFragments(document: Long, page: Int, limit: Int): String
    @JvmStatic external fun selectionRects(document: Long, page: Int, begin: Int, end: Int): FloatArray

    /** First/last selected fragment bounds, x0,y0,w0,h0,x1,y1,w1,h1 (handle anchors). */
    @JvmStatic external fun selectionEndpoints(document: Long, page: Int, begin: Int, end: Int): FloatArray
    @JvmStatic external fun isVertical(document: Long): Boolean
    @JvmStatic external fun isVerticalRtl(document: Long): Boolean
    /**
     * Renders [page] into [out] (a direct ByteBuffer of at least
     * width*height*4 bytes) and returns bytes written, or -1 on failure.
     * Zero-copy: no per-render ByteArray allocation on the JNI boundary.
     */
    @JvmStatic external fun renderPageInto(document: Long, page: Int, out: java.nio.ByteBuffer): Int
    @JvmStatic external fun hit(document: Long, page: Int, x: Float, y: Float, nearest: Boolean): String
    @JvmStatic external fun closeDocument(document: Long)
}
