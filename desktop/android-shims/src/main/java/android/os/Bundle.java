package android.os;

/** Minimal Bundle backing NotificationCompat and saved-state carriers. */
public class Bundle {
    public static final Bundle EMPTY = new Bundle();

    private final java.util.Map<String, Object> map = new java.util.HashMap<>();

    public Bundle() {
    }

    public Bundle(int capacity) {
    }

    public Bundle(Bundle b) {
        if (b != null) map.putAll(b.map);
    }

    public void putAll(Bundle bundle) {
        if (bundle != null) map.putAll(bundle.map);
    }

    public boolean isEmpty() {
        return map.isEmpty();
    }

    public void putBundle(String k, Bundle v) { map.put(k, v); }
    public void putString(String k, String v) { map.put(k, v); }
    public void putCharSequence(String k, CharSequence v) { map.put(k, v); }
    public void putInt(String k, int v) { map.put(k, v); }
    public void putLong(String k, long v) { map.put(k, v); }
    public void putBoolean(String k, boolean v) { map.put(k, v); }
    public void putSerializable(String k, java.io.Serializable v) { map.put(k, v); }
    public void putParcelable(String k, Object v) { map.put(k, v); }
    public void putParcelable(String k, Parcelable v) { map.put(k, v); }
    public void putStringArray(String k, String[] v) { map.put(k, v); }
    public void putIntArray(String k, int[] v) { map.put(k, v); }
    public void putLongArray(String k, long[] v) { map.put(k, v); }
    public void putBooleanArray(String k, boolean[] v) { map.put(k, v); }
    public void putByte(String k, byte v) { map.put(k, v); }
    public void putByteArray(String k, byte[] v) { map.put(k, v); }
    public void putChar(String k, char v) { map.put(k, v); }
    public void putCharArray(String k, char[] v) { map.put(k, v); }
    public void putCharSequenceArray(String k, CharSequence[] v) { map.put(k, v); }
    public void putDouble(String k, double v) { map.put(k, v); }
    public void putDoubleArray(String k, double[] v) { map.put(k, v); }
    public void putFloat(String k, float v) { map.put(k, v); }
    public void putFloatArray(String k, float[] v) { map.put(k, v); }
    public void putShort(String k, short v) { map.put(k, v); }
    public void putShortArray(String k, short[] v) { map.put(k, v); }
    public void putParcelableArray(String k, Parcelable[] v) { map.put(k, v); }
    public void putSize(String k, android.util.Size v) { map.put(k, v); }
    public void putSizeF(String k, android.util.SizeF v) { map.put(k, v); }
    public void putStringArrayList(String k, java.util.ArrayList<String> v) { map.put(k, v); }
    public void putBinder(String k, IBinder v) { map.put(k, v); }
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
