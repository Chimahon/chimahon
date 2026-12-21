package android.content.pm;

/** Desktop Android runtime leaf: APK SigningInfo carrier. */
public class SigningInfo {
    private final Signature[] signers;

    public SigningInfo() {
        this.signers = new Signature[0];
    }

    public SigningInfo(Signature[] signers) {
        this.signers = signers != null ? signers : new Signature[0];
    }

    public boolean hasMultipleSigners() { return signers.length > 1; }
    public Signature[] getApkContentsSigners() { return signers; }
    public Signature[] getSigningCertificateHistory() { return signers; }
}
