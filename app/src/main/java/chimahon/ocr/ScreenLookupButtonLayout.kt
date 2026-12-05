package chimahon.ocr

internal data class ScreenLookupButtonLayout(
    val mainSize: Int,
    val gap: Int,
    val shadowInset: Int,
    val silentVisible: Boolean,
) {
    val silentSize: Int = (mainSize / 2).coerceAtLeast(1)

    private val silentTop: Int = mainSize + gap
    private val contentHeight: Int = if (silentVisible) silentTop + silentSize else mainSize

    val windowWidth: Int = mainSize + shadowInset * 2
    val windowHeight: Int = contentHeight + shadowInset * 2

    fun isMain(y: Int): Boolean = (y - shadowInset) in 0 until mainSize

    fun isSilent(y: Int): Boolean =
        silentVisible && (y - shadowInset) in silentTop until silentTop + silentSize

    fun clampX(x: Int, screenWidth: Int): Int =
        x.coerceIn(-shadowInset, (screenWidth - mainSize - shadowInset).coerceAtLeast(-shadowInset))

    fun clampY(y: Int, screenHeight: Int): Int =
        y.coerceIn(-shadowInset, (screenHeight - contentHeight - shadowInset).coerceAtLeast(-shadowInset))
}
