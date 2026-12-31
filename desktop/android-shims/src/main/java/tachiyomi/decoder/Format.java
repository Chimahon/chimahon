package tachiyomi.decoder;

/** Desktop shim for tachiyomi.decoder.Format (yomihon image-decoder). */
public enum Format {
    Jpeg, Png, Webp, Gif, Heif, Avif, Jxl;

    public static final class Companion {
    }

    public static final Companion Companion = new Companion();
}
