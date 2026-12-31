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

    // Ordered volumes can resolve all pages without a full scan for each image.
    if (indexed != null && indexed.imgPath.replace('\\', '/').equals(relativePath, ignoreCase = true)) {
        return indexed
    }

    var byFolder: MokuroPage? = null
    var byName: MokuroPage? = null
    var byBasename: MokuroPage? = null
    for (page in mokuro.pages) {
        val path = page.imgPath.replace('\\', '/')
        if (path.equals(relativePath, ignoreCase = true)) return page
        val name = path.substringAfterLast('/')
        if (name.equals(image.name, ignoreCase = true)) {
            // The CBZ or the sidecar may include an extra volume directory.
            if (('/' in path && relativePath.endsWith("/$path", ignoreCase = true)) ||
                ('/' in relativePath && path.endsWith("/$relativePath", ignoreCase = true))
            ) {
                byFolder = page
            }
            if (byName == null || page === indexed) byName = page
        }
        if (name.substringBeforeLast('.').equals(image.basename, ignoreCase = true) &&
            (byBasename == null || page === indexed)
        ) {
            byBasename = page
        }
    }

    return byFolder ?: byName ?: byBasename ?: indexed
}
