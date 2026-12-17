package android.util;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Desktop Android runtime leaf: LinkedHashMap-backed LRU cache mirroring
 * android.util.LruCache semantics (access-order eviction by sizeOf sum).
 * Extensions loaded in-process (e.g. AniList anime details caching) use it.
 */
public class LruCache<K, V> {
    private final LinkedHashMap<K, V> map;
    private int size;
    private int maxSize;
    private int hitCount;
    private int missCount;
    private int putCount;
    private int evictionCount;

    public LruCache(int maxSize) {
        if (maxSize <= 0) throw new IllegalArgumentException("maxSize <= 0");
        this.maxSize = maxSize;
        this.map = new LinkedHashMap<>(0, 0.75f, true);
    }

    protected V create(K key) {
        return null;
    }

    protected int sizeOf(K key, V value) {
        return 1;
    }

    protected void entryRemoved(boolean evicted, K key, V oldValue, V newValue) {
    }

    public final synchronized V get(K key) {
        if (key == null) throw new NullPointerException("key == null");
        V value = map.get(key);
        if (value != null) {
            hitCount++;
            return value;
        }
        missCount++;
        V createdValue = create(key);
        if (createdValue == null) return null;
        putCount++;
        try {
            V previous = map.put(key, createdValue);
            size += safeSizeOf(key, createdValue);
            if (previous != null) size -= safeSizeOf(key, previous);
        } catch (IllegalStateException ignored) {
            return createdValue;
        }
        trimToSize(maxSize);
        return createdValue;
    }

    private int safeSizeOf(K key, V value) {
        int result = sizeOf(key, value);
        if (result <= 0) throw new IllegalStateException("Negative or zero sizeOf result");
        return result;
    }

    public final synchronized V put(K key, V value) {
        if (key == null || value == null) throw new NullPointerException("key == null || value == null");
        putCount++;
        size += safeSizeOf(key, value);
        V previous = map.put(key, value);
        if (previous != null) size -= safeSizeOf(key, previous);
        trimToSize(maxSize);
        return previous;
    }

    public final synchronized void putAll(Map<? extends K, ? extends V> mappings) {
        for (Map.Entry<? extends K, ? extends V> entry : mappings.entrySet()) {
            put(entry.getKey(), entry.getValue());
        }
    }

    public final synchronized void trimToSize(int maxSize) {
        if (maxSize < 0) throw new IllegalArgumentException("maxSize < 0");
        while (size > maxSize) {
            Map.Entry<K, V> eldest = map.entrySet().iterator().next();
            K key = eldest.getKey();
            V value = eldest.getValue();
            map.remove(key);
            size -= safeSizeOf(key, value);
            evictionCount++;
            entryRemoved(true, key, value, null);
        }
    }

    public final synchronized V remove(K key) {
        if (key == null) throw new NullPointerException("key == null");
        V previous = map.remove(key);
        if (previous != null) {
            size -= safeSizeOf(key, previous);
            entryRemoved(false, key, previous, null);
        }
        return previous;
    }

    public final synchronized void evictAll() {
        trimToSize(-1);
    }

    public final synchronized int size() {
        return size;
    }

    public final synchronized int maxSize() {
        return maxSize;
    }

    public final synchronized void resize(int newMaxSize) {
        if (newMaxSize <= 0) throw new IllegalArgumentException("newMaxSize <= 0");
        maxSize = newMaxSize;
        trimToSize(maxSize);
    }

    public final synchronized Map<K, V> snapshot() {
        return new LinkedHashMap<>(map);
    }

    public final synchronized int hitCount() {
        return hitCount;
    }

    public final synchronized int missCount() {
        return missCount;
    }

    public final synchronized int putCount() {
        return putCount;
    }

    public final synchronized int evictionCount() {
        return evictionCount;
    }
}
