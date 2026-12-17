package android.content.pm;

/** Desktop Android runtime leaf: ProviderInfo carrier. */
public class ProviderInfo {
    public String packageName;
    public String name;
    public String authority;
    public boolean exported;
    public boolean enabled = true;
}
