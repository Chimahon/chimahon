package chimahon.ocr

data class ImageFileInfo(
    val name: String,
    val relativePath: String,
    val basename: String,
)

fun resolveMokuroPage(
    mokuro: MokuroVolume,
    chapterImageFiles: List<ImageFileInfo>,
    pageIndex: Int,
): MokuroPage? {
    val indexed = mokuro.pages.getOrNull(pageIndex)
    val image = chapterImageFiles.getOrNull(pageIndex) ?: return indexed
    val relativePath = image.relativePath.replace('\\', '/')

    // Prefer the complete path when several folders contain the same page name.
    var byName: MokuroPage? = null
    var byBasename: MokuroPage? = null
    for (page in mokuro.pages) {
        val path = page.imgPath.replace('\\', '/')
        if (path.equals(relativePath, ignoreCase = true)) return page
        val name = path.substringAfterLast('/')
        if (name.equals(image.name, ignoreCase = true) && (byName == null || page === indexed)) {
            byName = page
        }
        if (name.substringBeforeLast('.').equals(image.basename, ignoreCase = true) &&
            (byBasename == null || page === indexed)
        ) {
            byBasename = page
        }
    }

    return byName ?: byBasename ?: indexed
}
