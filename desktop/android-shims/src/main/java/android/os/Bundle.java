package android.os;

/** Minimal Bundle backing NotificationCompat and saved-state carriers. */
public class Bundle {
    private final java.util.Map<String, Object> map = new java.util.HashMap<>();

    public Bundle() {
    }

    public Bundle(Bundle b) {
        if (b != null) map.putAll(b.map);
    }

    public void putAll(Bundle bundle) {
        if (bundle != null) map.putAll(bundle.map);
    }

    public void putBundle(String k, Bundle v) { map.put(k, v); }
    public void putString(String k, String v) { map.put(k, v); }
    public void putCharSequence(String k, CharSequence v) { map.put(k, v); }
    public void putInt(String k, int v) { map.put(k, v); }
    public void putLong(String k, long v) { map.put(k, v); }
    public void putBoolean(String k, boolean v) { map.put(k, v); }
    public void putSerializable(String k, java.io.Serializable v) { map.put(k, v); }
    public void putParcelable(String k, Object v) { map.put(k, v); }
    public void putStringArray(String k, String[] v) { map.put(k, v); }
    public void putParcelableArrayList(String k, java.util.ArrayList<?> v) { map.put(k, v); }
    public void putObject(String k, Object v) { map.put(k, v); }
    public Object get(String k) { return map.get(k); }

    public Bundle getBundle(String k) {
        Object v = map.get(k);
        return v instanceof Bundle ? (Bundle) v : null;
    }

    public String getString(String k) { Object v = map.get(k); return v == null ? null : v.toString(); }
    public CharSequence getCharSequence(String k) {
        Object v = map.get(k);
        return v instanceof CharSequence ? (CharSequence) v : null;
    }
    public int getInt(String k) { return getInt(k, 0); }
    public int getInt(String k, int def) { Object v = map.get(k); return v instanceof Integer ? (Integer) v : def; }
    public long getLong(String k) { return getLong(k, 0L); }
    public long getLong(String k, long def) { Object v = map.get(k); return v instanceof Long ? (Long) v : def; }
    public boolean getBoolean(String k) { return getBoolean(k, false); }
    public boolean getBoolean(String k, boolean def) { Object v = map.get(k); return v instanceof Boolean ? (Boolean) v : def; }
    public String[] getStringArray(String k) {
        Object v = map.get(k);
        return v instanceof String[] ? (String[]) v : null;
    }

    @SuppressWarnings("unchecked")
    public <T> java.util.ArrayList<T> getParcelableArrayList(String k) {
        Object v = map.get(k);
        return v instanceof java.util.ArrayList ? (java.util.ArrayList<T>) v : null;
    }

    public void remove(String k) { map.remove(k); }
    public boolean containsKey(String k) { return map.containsKey(k); }
    public java.util.Set<String> keySet() { return map.keySet(); }
}
