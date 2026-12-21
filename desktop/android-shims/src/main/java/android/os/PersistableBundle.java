package android.os;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Desktop Android runtime leaf: PersistableBundle key-value carrier. */
public final class PersistableBundle {
    private final Map<String, Object> map = new HashMap<>();

    public PersistableBundle() { }

    public void putString(String key, String value) { map.put(key, value); }
    public void putBoolean(String key, boolean value) { map.put(key, value); }
    public void putInt(String key, int value) { map.put(key, value); }
    public void putLong(String key, long value) { map.put(key, value); }

    public String getString(String key) {
        Object v = map.get(key);
        return v != null ? v.toString() : null;
    }

    public String getString(String key, String defaultValue) {
        Object v = map.get(key);
        return v != null ? v.toString() : defaultValue;
    }

    public boolean getBoolean(String key) { return getBoolean(key, false); }
    public boolean getBoolean(String key, boolean defaultValue) {
        Object v = map.get(key);
        return v instanceof Boolean ? (Boolean) v : defaultValue;
    }

    public int getInt(String key) { return getInt(key, 0); }
    public int getInt(String key, int defaultValue) {
        Object v = map.get(key);
        return v instanceof Number ? ((Number) v).intValue() : defaultValue;
    }

    public long getLong(String key) { return getLong(key, 0L); }
    public long getLong(String key, long defaultValue) {
        Object v = map.get(key);
        return v instanceof Number ? ((Number) v).longValue() : defaultValue;
    }

    public Set<String> keySet() { return map.keySet(); }
}
