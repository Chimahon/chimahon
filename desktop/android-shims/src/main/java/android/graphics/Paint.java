package android.graphics;

import java.awt.Font;

/** Desktop shim for android.graphics.Paint (SSIV surface). */
public class Paint {
    public enum Style {
        FILL, STROKE, FILL_AND_STROKE
    }

    public enum Align {
        LEFT, CENTER, RIGHT
    }

    public enum Cap {
        BUTT, ROUND, SQUARE
    }

    public enum Join {
        MITER, ROUND, BEVEL
    }

    public static class FontMetrics {
        public float top;
        public float ascent;
        public float descent;
        public float bottom;
        public float leading;
    }

    private int color = 0xFF000000;
    private Style style = Style.FILL;
    private boolean antiAlias;
    private boolean dither;
    private boolean filterBitmap;
    private float strokeWidth = 0f;
    private Cap strokeCap = Cap.BUTT;
    private Join strokeJoin = Join.MITER;
    private Typeface typeface;
    private float textSize = 12f;
    private boolean underlineText;
    private Shader shader;
    private ColorFilter colorFilter;

    public Paint() {
    }

    public Paint(int flags) {
        if ((flags & ANTI_ALIAS_FLAG) != 0) antiAlias = true;
    }

    public static final int ANTI_ALIAS_FLAG = 1;
    public static final int FILTER_BITMAP_FLAG = 2;
    public static final int DITHER_FLAG = 4;

    public void setColor(int color) { this.color = color; invalidateSkia(); }
    public int getColor() { return color; }

    public void setAlpha(int a) {
        color = (color & 0x00FFFFFF) | (a << 24);
        invalidateSkia();
    }

    public int getAlpha() { return (color >>> 24) & 0xFF; }

    public void setStyle(Style style) { this.style = style; invalidateSkia(); }
    public Style getStyle() { return style; }

    public void setAntiAlias(boolean aa) { antiAlias = aa; invalidateSkia(); }
    public boolean isAntiAlias() { return antiAlias; }

    public void setDither(boolean dither) { this.dither = dither; }
    public boolean isDither() { return dither; }

    public void setFilterBitmap(boolean filter) { filterBitmap = filter; }
    public boolean isFilterBitmap() { return filterBitmap; }

    public void setStrokeWidth(float width) { strokeWidth = width; invalidateSkia(); }
    public float getStrokeWidth() { return strokeWidth; }

    public void setStrokeCap(Cap cap) { strokeCap = cap != null ? cap : Cap.BUTT; invalidateSkia(); }
    public Cap getStrokeCap() { return strokeCap; }

    public void setStrokeJoin(Join join) { strokeJoin = join != null ? join : Join.MITER; invalidateSkia(); }
    public Join getStrokeJoin() { return strokeJoin; }

    public Typeface setTypeface(Typeface typeface) {
        this.typeface = typeface;
        invalidateSkia();
        return typeface;
    }

    public Typeface getTypeface() { return typeface; }

    public void setTextSize(float textSize) {
        this.textSize = textSize;
        if (cachedFont != null) cachedFont.setSize(Math.max(1f, textSize));
        invalidateSkia();
    }

    public float measureText(String text) {
        if (text == null || text.isEmpty()) return 0f;
        return skiaFontForText(text).measureTextWidth(text);
    }

    public float measureText(CharSequence text) {
        return measureText(text != null ? text.toString() : null);
    }
    public float getTextSize() { return textSize; }

    private Align textAlign = Align.LEFT;
    public void setTextAlign(Align align) { this.textAlign = align != null ? align : Align.LEFT; }

    private java.util.Locale textLocale;
    public void setTextLocale(java.util.Locale locale) {
        if (!java.util.Objects.equals(this.textLocale, locale)) {
            this.textLocale = locale;
            cachedFont = null;
        }
    }
    public java.util.Locale getTextLocale() { return textLocale; }
    public void setLetterSpacing(float letterSpacing) { }
    public float getLetterSpacing() { return 0f; }
    public void setWordSpacing(float wordSpacing) { }
    public Align getTextAlign() { return textAlign; }

    public void setUnderlineText(boolean underline) { underlineText = underline; }
    public boolean isUnderlineText() { return underlineText; }

    public Shader setShader(Shader shader) {
        this.shader = shader;
        invalidateSkia();
        return shader;
    }

    public Shader getShader() { return shader; }

    public ColorFilter setColorFilter(ColorFilter filter) {
        this.colorFilter = filter;
        invalidateSkia();
        return filter;
    }

    public ColorFilter getColorFilter() { return colorFilter; }

    public FontMetrics getFontMetrics() {
        FontMetrics fm = new FontMetrics();
        try {
            org.jetbrains.skia.FontMetrics sfm = skiaFont().getMetrics();
            fm.top = sfm.getTop();
            fm.ascent = sfm.getAscent();
            fm.descent = sfm.getDescent();
            fm.bottom = sfm.getBottom();
            fm.leading = sfm.getLeading();
        } catch (Throwable ignored) {
            fm.ascent = -textSize * 0.8f;
            fm.descent = textSize * 0.2f;
            fm.top = fm.ascent;
            fm.bottom = fm.descent;
        }
        return fm;
    }

    java.awt.Color asAwtColor() {
        return new java.awt.Color((color >>> 16) & 0xFF, (color >>> 8) & 0xFF, color & 0xFF, (color >>> 24) & 0xFF);
    }

    private transient org.jetbrains.skia.Paint cachedSkiaPaint;
    private transient org.jetbrains.skia.Font cachedFont;

    private void invalidateSkia() {
        cachedSkiaPaint = null;
        cachedFont = null;
    }

    /** Skia paint mapped from this paint's properties (cached). */
    public org.jetbrains.skia.Paint skiaPaint() {
        if (cachedSkiaPaint == null) {
            org.jetbrains.skia.Paint paint = new org.jetbrains.skia.Paint();
            paint.setColor(color);
            paint.setAntiAlias(antiAlias);
            switch (style) {
                case STROKE:
                    paint.setMode(org.jetbrains.skia.PaintMode.STROKE);
                    break;
                case FILL_AND_STROKE:
                    paint.setMode(org.jetbrains.skia.PaintMode.STROKE_AND_FILL);
                    break;
                default:
                    paint.setMode(org.jetbrains.skia.PaintMode.FILL);
                    break;
            }
            paint.setStrokeWidth(strokeWidth);
            switch (strokeCap) {
                case ROUND:
                    paint.setStrokeCap(org.jetbrains.skia.PaintStrokeCap.ROUND);
                    break;
                case SQUARE:
                    paint.setStrokeCap(org.jetbrains.skia.PaintStrokeCap.SQUARE);
                    break;
                default:
                    paint.setStrokeCap(org.jetbrains.skia.PaintStrokeCap.BUTT);
                    break;
            }
            switch (strokeJoin) {
                case ROUND:
                    paint.setStrokeJoin(org.jetbrains.skia.PaintStrokeJoin.ROUND);
                    break;
                case BEVEL:
                    paint.setStrokeJoin(org.jetbrains.skia.PaintStrokeJoin.BEVEL);
                    break;
                default:
                    paint.setStrokeJoin(org.jetbrains.skia.PaintStrokeJoin.MITER);
                    break;
            }
            cachedSkiaPaint = paint;
        }
        return cachedSkiaPaint;
    }

    private static final java.util.concurrent.ConcurrentHashMap<Integer, org.jetbrains.skia.Typeface> FALLBACK_TYPEFACES =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static org.jetbrains.skia.Typeface typefaceForCodePoint(int cp) {
        int bucket = cp >>> 8;
        return FALLBACK_TYPEFACES.computeIfAbsent(bucket, k -> {
            try {
                return org.jetbrains.skia.FontMgr.Companion.getDefault()
                        .matchFamilyStyleCharacter(null, org.jetbrains.skia.FontStyle.Companion.getNORMAL(), null, cp);
            } catch (Throwable ignored) {
                return null;
            }
        });
    }

    public org.jetbrains.skia.Font skiaFont() {
        if (cachedFont == null) {
            org.jetbrains.skia.Typeface tf = null;
            if (textLocale != null) {
                String lang = textLocale.getLanguage();
                if ("ja".equals(lang)) tf = typefaceForCodePoint(0x3042); // あ
                else if ("zh".equals(lang)) tf = typefaceForCodePoint(0x6F22); // 漢
                else if ("ko".equals(lang)) tf = typefaceForCodePoint(0xD55C); // 한
            }
            if (tf == null) tf = typefaceForCodePoint('A'); // an empty Font has no glyphs
            cachedFont = tf != null
                    ? new org.jetbrains.skia.Font(tf, Math.max(1f, textSize))
                    : new org.jetbrains.skia.Font();
            cachedFont.setSize(Math.max(1f, textSize));
        }
        return cachedFont;
    }

    /**
     * Returns a Skia Font capable of rendering [text] (falling back to a host
     * typeface via FontMgr when the current font lacks the glyph, e.g. CJK).
     */
    public org.jetbrains.skia.Font skiaFontForText(String text) {
        org.jetbrains.skia.Font base = skiaFont();
        if (text == null || text.isEmpty()) return base;
        int cp = text.codePointAt(0);
        if (cp < 0x80 || base.getUTF32Glyph(cp) != 0) {
            return base;
        }
        org.jetbrains.skia.Typeface tf = typefaceForCodePoint(cp);
        if (tf == null) return base;
        org.jetbrains.skia.Font fallback = new org.jetbrains.skia.Font(tf, Math.max(1f, textSize));
        if (fallback.getUTF32Glyph(cp) == 0) {
            try {
                org.jetbrains.skia.Typeface exact = org.jetbrains.skia.FontMgr.Companion.getDefault()
                        .matchFamilyStyleCharacter(null, org.jetbrains.skia.FontStyle.Companion.getNORMAL(), null, cp);
                if (exact != null) {
                    return new org.jetbrains.skia.Font(exact, Math.max(1f, textSize));
                }
            } catch (Throwable ignored) {
            }
        }
        return fallback;
    }

    /** Sampling for bitmap scaling: linear when filtering is enabled, default (nearest) otherwise. */
    public org.jetbrains.skia.SamplingMode samplingMode() {
        return filterBitmap
                ? org.jetbrains.skia.SamplingMode.Companion.getLINEAR()
                : org.jetbrains.skia.SamplingMode.Companion.getDEFAULT();
    }

    Font asFont() {
        return new Font(Font.SANS_SERIF, Font.PLAIN, Math.max(1, Math.round(textSize)));
    }
}
