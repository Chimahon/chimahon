package eu.kanade.tachiyomi.ui.dictionary.compose

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import chimahon.renderer.DictionaryCore

/**
 * Resolved popup/Compose chrome properties evaluated through the same Lexbor CSS cascade
 * (`base.css` + theme `:root` variables + user `customCss`) that styles card content.
 */
@Immutable
public data class NativeChromeStyle(
    val bgColor: Color,
    val textColor: Color,
    val popupRadiusDp: Float?,
    val entriesPadTopDp: Float?,
    val entriesPadRightDp: Float?,
    val entriesPadBottomDp: Float?,
    val entriesPadLeftDp: Float?,
    val entryPadTopDp: Float?,
    val entryPadBottomDp: Float?,
    val entrySepWidthDp: Float?,
    val entrySepMarginTopDp: Float?,
    val entrySepPadTopDp: Float?,
    val entrySepColor: Color,
    val iconGroupHidden: Boolean,
    val iconGroupGapDp: Float?,
    val audioBtnHidden: Boolean,
    val ankiAddHidden: Boolean,
    val ankiOpenHidden: Boolean,
    val actionBtnColor: Color?,
    val actionBtnBg: Color?,
    val actionBtnSizeDp: Float?,
    val actionBtnRadiusDp: Float?,
    val actionIconSizeDp: Float?,
    val tabsBg: Color?,
    val tabsBorderColor: Color?,
    val tabsGapDp: Float?,
    val tabsPadVDp: Float?,
    val tabsPadHDp: Float?,
    val tabBg: Color?,
    val tabBorderColor: Color?,
    val tabColor: Color?,
    val tabRadiusDp: Float?,
    val tabPadVDp: Float?,
    val tabPadHDp: Float?,
    val tabBold: Boolean,
    val tabActiveBg: Color,
    val tabActiveBorderColor: Color,
    val tabActiveColor: Color,
    val pitchGraphColor: Color,
    val defListPadLeftDp: Float? = null,
) {
    public companion object {
        private data class CacheKey(
            val css: String,
            val fontSize: Float,
            val dark: Boolean,
            val eInk: Boolean,
            val compactGlossary: Boolean,
            val fg: Int,
            val bg: Int,
            val border: Int,
            val accent: Int,
            val onAccent: Int,
        )

        private val cacheLock = Any()
        private val lruCache = object : LinkedHashMap<CacheKey, NativeChromeStyle>(12, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CacheKey, NativeChromeStyle>?): Boolean = size > 8
        }

        public fun defaults(
            defaultFg: Color,
            defaultBg: Color,
            defaultBorder: Color,
            defaultAccent: Color,
            defaultOnAccent: Color,
        ): NativeChromeStyle = NativeChromeStyle(
            bgColor = defaultBg,
            textColor = defaultFg,
            popupRadiusDp = null,
            entriesPadTopDp = null,
            entriesPadRightDp = null,
            entriesPadBottomDp = null,
            entriesPadLeftDp = null,
            entryPadTopDp = null,
            entryPadBottomDp = null,
            entrySepWidthDp = null,
            entrySepMarginTopDp = null,
            entrySepPadTopDp = null,
            entrySepColor = defaultBorder,
            iconGroupHidden = false,
            iconGroupGapDp = null,
            audioBtnHidden = false,
            ankiAddHidden = false,
            ankiOpenHidden = false,
            actionBtnColor = null,
            actionBtnBg = null,
            actionBtnSizeDp = null,
            actionBtnRadiusDp = null,
            actionIconSizeDp = null,
            tabsBg = null,
            tabsBorderColor = null,
            tabsGapDp = null,
            tabsPadVDp = null,
            tabsPadHDp = null,
            tabBg = null,
            tabBorderColor = null,
            tabColor = null,
            tabRadiusDp = null,
            tabPadVDp = null,
            tabPadHDp = null,
            tabBold = false,
            tabActiveBg = defaultAccent,
            tabActiveBorderColor = defaultAccent,
            tabActiveColor = defaultOnAccent,
            pitchGraphColor = defaultFg,
        )

        public fun resolve(
            css: String,
            fontSize: Float,
            dark: Boolean,
            eInk: Boolean,
            compactGlossary: Boolean,
            defaultFg: Color,
            defaultBg: Color,
            defaultBorder: Color,
            defaultAccent: Color,
            defaultOnAccent: Color,
        ): NativeChromeStyle {
            val fg = defaultFg.toArgb()
            val bg = defaultBg.toArgb()
            val border = defaultBorder.toArgb()
            val accent = defaultAccent.toArgb()
            val onAccent = defaultOnAccent.toArgb()
            val key = CacheKey(css, fontSize, dark, eInk, compactGlossary, fg, bg, border, accent, onAccent)
            synchronized(cacheLock) {
                lruCache[key]?.let { return it }
            }

            val packed = runCatching {
                DictionaryCore.resolveChromeStyles(
                    css, fontSize, dark, eInk, compactGlossary,
                    fg, bg, border, accent, onAccent,
                )
            }.getOrNull() ?: return defaults(defaultFg, defaultBg, defaultBorder, defaultAccent, defaultOnAccent)

            if (packed.size < 40) {
                return defaults(defaultFg, defaultBg, defaultBorder, defaultAccent, defaultOnAccent)
            }
            fun dp(index: Int): Float? = Float.fromBits(packed[index]).takeIf { it.isFinite() && it >= 0f }
            fun optColor(index: Int): Color? = packed[index].takeIf { it != 0 }?.let { Color(it) }

            return NativeChromeStyle(
                bgColor = Color(packed[0]),
                textColor = Color(packed[1]),
                popupRadiusDp = dp(2),
                entriesPadTopDp = dp(3),
                entriesPadRightDp = dp(4),
                entriesPadBottomDp = dp(5),
                entriesPadLeftDp = dp(6),
                entryPadTopDp = dp(7),
                entryPadBottomDp = dp(8),
                entrySepWidthDp = dp(9),
                entrySepMarginTopDp = dp(10),
                entrySepPadTopDp = dp(11),
                entrySepColor = Color(packed[12]),
                iconGroupHidden = packed[13] != 0,
                iconGroupGapDp = dp(14),
                audioBtnHidden = packed[15] != 0,
                ankiAddHidden = packed[16] != 0,
                ankiOpenHidden = packed[17] != 0,
                actionBtnColor = optColor(18),
                actionBtnBg = optColor(19),
                actionBtnSizeDp = dp(20),
                actionBtnRadiusDp = dp(21),
                actionIconSizeDp = dp(22),
                tabsBg = optColor(23),
                tabsBorderColor = optColor(24),
                tabsGapDp = dp(25),
                tabsPadVDp = dp(26),
                tabsPadHDp = dp(27),
                tabBg = optColor(28),
                tabBorderColor = optColor(29),
                tabColor = optColor(30),
                tabRadiusDp = dp(31),
                tabPadVDp = dp(32),
                tabPadHDp = dp(33),
                tabBold = packed[34] != 0,
                tabActiveBg = Color(packed[35]),
                tabActiveBorderColor = Color(packed[36]),
                tabActiveColor = Color(packed[37]),
                pitchGraphColor = Color(packed[38]),
                defListPadLeftDp = dp(39),
            ).also {
                synchronized(cacheLock) {
                    lruCache[key] = it
                }
            }
        }
    }
}
