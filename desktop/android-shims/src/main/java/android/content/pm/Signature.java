package android.content.pm;

import java.util.Arrays;

/** Desktop Android runtime leaf: APK Signature carrier. */
public class Signature {
    private final byte[] bytes;

    public Signature(byte[] signature) {
        this.bytes = signature != null ? Arrays.copyOf(signature, signature.length) : new byte[0];
    }

    public byte[] toByteArray() {
        return Arrays.copyOf(bytes, bytes.length);
    }
}
