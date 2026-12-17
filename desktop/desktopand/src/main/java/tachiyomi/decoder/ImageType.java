package tachiyomi.decoder;

import java.util.Objects;

/** Desktop shim for tachiyomi.decoder.ImageType (data class shape). */
public final class ImageType {
    private final Format format;
    private final boolean animated;

    public ImageType(Format format, boolean animated) {
        this.format = format;
        this.animated = animated;
    }

    public Format getFormat() { return format; }
    public boolean isAnimated() { return animated; }
    public Format component1() { return format; }
    public boolean component2() { return animated; }

    public ImageType copy(Format format, boolean animated) {
        return new ImageType(format, animated);
    }

    public static ImageType copy$default(ImageType self, Format format, boolean animated, int mask, Object marker) {
        if ((mask & 1) != 0) format = self.format;
        if ((mask & 2) != 0) animated = self.animated;
        return new ImageType(format, animated);
    }

    @Override public boolean equals(Object o) {
        if (!(o instanceof ImageType)) return false;
        ImageType other = (ImageType) o;
        return format == other.format && animated == other.animated;
    }

    @Override public int hashCode() {
        return Objects.hash(format, animated);
    }

    @Override public String toString() {
        return "ImageType(format=" + format + ", animated=" + animated + ")";
    }
}
