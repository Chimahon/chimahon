package android.text;

import android.graphics.Canvas;

import java.util.ArrayList;
import java.util.List;

/** Desktop Android runtime leaf: greedy word-wrapping StaticLayout. */
public class StaticLayout extends Layout {

    public static class Builder {
        private final CharSequence source;
        private final int start;
        private final int end;
        private final TextPaint paint;
        private final int width;
        private Alignment alignment = Alignment.ALIGN_NORMAL;
        private float spacingMultiplier = 1f;
        private float spacingAdd;
        private boolean includePad = true;
        private int maxLines = Integer.MAX_VALUE;
        private int ellipsize = -1;

        private Builder(CharSequence source, int start, int end, TextPaint paint, int width) {
            this.source = source;
            this.start = start;
            this.end = end;
            this.paint = paint;
            this.width = width;
        }

        public static Builder obtain(CharSequence source, int start, int end, TextPaint paint, int width) {
            return new Builder(source, start, end, paint, width);
        }

        public Builder setAlignment(Alignment alignment) {
            this.alignment = alignment != null ? alignment : Alignment.ALIGN_NORMAL;
            return this;
        }

        public Builder setSpacingAdd(float spacingAdd) { this.spacingAdd = spacingAdd; return this; }
        public Builder setSpacingMultiplier(float multiplier) { this.spacingMultiplier = multiplier; return this; }
        public Builder setIncludePad(boolean includePad) { this.includePad = includePad; return this; }
        public Builder setMaxLines(int maxLines) { this.maxLines = maxLines; return this; }
        public Builder setEllipsize(Object ellipsize) { this.ellipsize = 0; return this; }
        public Builder setEllipsizedWidth(int width) { return this; }

        public StaticLayout build() {
            return new StaticLayout(source, start, end, paint, width, alignment,
                    spacingMultiplier, spacingAdd, includePad, maxLines);
        }
    }

    private final List<Integer> lineStarts = new ArrayList<>();
    private final List<Integer> lineEnds = new ArrayList<>();
    private final List<Float> lineWidths = new ArrayList<>();
    private final int lineHeight;
    private final int height;

    public StaticLayout(CharSequence source, TextPaint paint, int width,
            Alignment alignment, float spacingMultiplier, float spacingAdd, boolean includePad) {
        this(source, 0, source != null ? source.length() : 0, paint, width, alignment,
                spacingMultiplier, spacingAdd, includePad, Integer.MAX_VALUE);
    }

    public StaticLayout(CharSequence source, int start, int end, TextPaint paint, int width,
            Alignment alignment, float spacingMultiplier, float spacingAdd, boolean includePad) {
        this(source, start, end, paint, width, alignment, spacingMultiplier, spacingAdd,
                includePad, Integer.MAX_VALUE);
    }

    private StaticLayout(CharSequence source, int start, int end, TextPaint paint, int width,
            Alignment alignment, float spacingMultiplier, float spacingAdd, boolean includePad,
            int maxLines) {
        this.text = source != null ? source : "";
        this.startOffset = Math.max(0, Math.min(start, this.text.length()));
        this.endOffset = Math.max(this.startOffset, Math.min(end, this.text.length()));
        this.paint = paint;
        this.width = Math.max(1, width);
        this.alignment = alignment != null ? alignment : Alignment.ALIGN_NORMAL;
        this.includePad = includePad;
        this.spacingMultiplier = spacingMultiplier;
        this.spacingAdd = spacingAdd;
        layoutLines(maxLines);
        int lh = paint != null ? Math.max(1, Math.round(paint.getTextSize() * 1.2f * spacingMultiplier + spacingAdd)) : 16;
        this.lineHeight = lh;
        this.height = Math.max(lh, lineStarts.size() * lh);
    }

    private final int startOffset;
    private final int endOffset;
    private final boolean includePad;
    private final float spacingMultiplier;
    private final float spacingAdd;

    private void layoutLines(int maxLines) {
        int i = startOffset;
        while (i < endOffset && lineStarts.size() < maxLines) {
            int lineStart = i;
            int lastBreak = -1;
            float used = 0f;
            int j = i;
            while (j < endOffset) {
                char c = text.charAt(j);
                if (c == '\n') {
                    lastBreak = j + 1;
                    break;
                }
                String ch = String.valueOf(c);
                float w = paint != null ? paint.measureText(ch) : 8f;
                if (used + w > width && j > lineStart) {
                    if (lastBreak > lineStart) {
                        j = lastBreak - 1;
                    }
                    break;
                }
                if (c == ' ') lastBreak = j + 1;
                used += w;
                j++;
            }
            int lineEnd = j;
            if (lineEnd > endOffset) lineEnd = endOffset;
            if (lineEnd == lineStart) lineEnd = Math.min(endOffset, lineStart + 1);
            lineStarts.add(lineStart);
            lineEnds.add(lineEnd);
            lineWidths.add(used);
            i = lineEnd;
            while (i < endOffset && (text.charAt(i) == '\n' || text.charAt(i) == ' ')) i++;
        }
        if (lineStarts.isEmpty()) {
            lineStarts.add(startOffset);
            lineEnds.add(startOffset);
            lineWidths.add(0f);
        }
    }

    @Override public int getHeight() { return height; }
    @Override public int getLineCount() { return lineStarts.size(); }
    @Override public int getLineStart(int line) { return lineStarts.get(clampLine(line)); }
    @Override public int getLineEnd(int line) { return lineEnds.get(clampLine(line)); }
    @Override public int getLineTop(int line) { return clampLine(line) * lineHeight; }
    @Override public int getLineBottom(int line) { return (clampLine(line) + 1) * lineHeight; }
    @Override public int getLineBaseline(int line) { return clampLine(line) * lineHeight + Math.round(lineHeight * 0.8f); }

    @Override public float getLineLeft(int line) {
        float lw = lineWidths.get(clampLine(line));
        if (alignment == Alignment.ALIGN_CENTER) return (width - lw) / 2f;
        if (alignment == Alignment.ALIGN_OPPOSITE) return width - lw;
        return 0f;
    }

    @Override public float getLineRight(int line) {
        float lw = lineWidths.get(clampLine(line));
        if (alignment == Alignment.ALIGN_CENTER) return (width + lw) / 2f;
        if (alignment == Alignment.ALIGN_OPPOSITE) return width;
        return lw;
    }

    @Override public int getLineForVertical(int vertical) {
        int line = vertical / lineHeight;
        return clampLine(line);
    }

    @Override public float getPrimaryHorizontal(int offset) {
        int line = getLineForOffset(offset);
        int start = getLineStart(line);
        int end = getLineEnd(line);
        if (end <= start) return getLineLeft(line);
        String prefix = text.subSequence(start, Math.max(start, Math.min(offset, end))).toString();
        float w = paint != null ? paint.measureText(prefix) : 0f;
        return getLineLeft(line) + w;
    }

    @Override public float getSecondaryHorizontal(int offset) { return getPrimaryHorizontal(offset); }

    @Override public int getLineForOffset(int offset) {
        for (int i = 0; i < lineStarts.size(); i++) {
            if (offset < lineEnds.get(i) || i == lineStarts.size() - 1) return i;
        }
        return 0;
    }

    @Override public void draw(Canvas canvas) {
        if (paint == null) return;
        for (int i = 0; i < lineStarts.size(); i++) {
            int start = lineStarts.get(i);
            int end = lineEnds.get(i);
            if (end <= start) continue;
            String line = text.subSequence(start, end).toString();
            canvas.drawText(line, getLineLeft(i), getLineBaseline(i), paint);
        }
    }

    private int clampLine(int line) {
        if (line < 0) return 0;
        if (line >= lineStarts.size()) return lineStarts.size() - 1;
        return line;
    }
}
