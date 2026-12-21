package desktopand;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Runtime registry bridging Android int-id StringResource calls onto MOKO's
 * JVM StringResource instances (which carry bundleName + key + ClassLoader).
 */
public final class MokoBridge {
    private static final class Entry {
        final ClassLoader classLoader;
        final String bundleName;
        final String key;

        Entry(ClassLoader classLoader, String bundleName, String key) {
            this.classLoader = classLoader;
            this.bundleName = bundleName;
            this.key = key;
        }
    }

    private static final Map<Object, Integer> TO_ID =
        Collections.synchronizedMap(new IdentityHashMap<>());
    private static final Map<Integer, Entry> FROM_ID = new ConcurrentHashMap<>();
    private static final AtomicInteger NEXT_ID = new AtomicInteger(1);

    private MokoBridge() { }

    public static int registerId(Object resource, ClassLoader cl, String bundleName, String key) {
        if (resource == null) return 0;
        synchronized (TO_ID) {
            Integer existing = TO_ID.get(resource);
            if (existing != null) return existing;
            int id = NEXT_ID.getAndIncrement();
            TO_ID.put(resource, id);
            FROM_ID.put(id, new Entry(cl, bundleName, key));
            return id;
        }
    }

    public static ClassLoader resolveClassLoader(int id) {
        Entry e = FROM_ID.get(id);
        return e != null && e.classLoader != null ? e.classLoader : dummyClassLoader();
    }

    public static String resolveBundleName(int id) {
        Entry e = FROM_ID.get(id);
        return e != null && e.bundleName != null ? e.bundleName : "unused";
    }

    public static String resolveKey(int id) {
        Entry e = FROM_ID.get(id);
        return e != null && e.key != null ? e.key : "unused";
    }

    public static ClassLoader dummyClassLoader() {
        ClassLoader cl = MokoBridge.class.getClassLoader();
        return cl != null ? cl : ClassLoader.getSystemClassLoader();
    }
}
