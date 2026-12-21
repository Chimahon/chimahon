package dalvik.system;

/** Desktop Android runtime leaf: PathClassLoader surface for extension loader compatibility. */
public class PathClassLoader extends ClassLoader {
    private final String dexPath;
    private final String librarySearchPath;

    public PathClassLoader(String dexPath, ClassLoader parent) {
        this(dexPath, null, parent);
    }

    public PathClassLoader(String dexPath, String librarySearchPath, ClassLoader parent) {
        super(parent);
        this.dexPath = dexPath;
        this.librarySearchPath = librarySearchPath;
    }

    public String getDexPath() { return dexPath; }
    public String getLibrarySearchPath() { return librarySearchPath; }
}
