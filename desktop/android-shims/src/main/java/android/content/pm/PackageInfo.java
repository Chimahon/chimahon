package android.content.pm;

/** Minimal PackageInfo. */
public class PackageInfo {
    public String packageName;
    public String versionName;
    public int versionCode;
    public long longVersionCode;
    public android.content.pm.ApplicationInfo applicationInfo;
    public FeatureInfo[] reqFeatures;
    public String[] requestedPermissions;
    public Signature[] signatures;
    public SigningInfo signingInfo;

    public long getLongVersionCode() {
        return longVersionCode != 0L ? longVersionCode : versionCode;
    }
}
