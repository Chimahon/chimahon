package android.util;

import java.util.TreeMap;

/** Desktop Android runtime leaf: sparse boolean map (used by androidx.palette). */
public class SparseBooleanArray {
    private final TreeMap<Integer, Boolean> map = new TreeMap<>();

    public SparseBooleanArray() {}
    public SparseBooleanArray(int initialCapacity) {}

    public boolean get(int key) { return get(key, false); }
    public boolean get(int key, boolean valueIfKeyNotFound) {
        Boolean v = map.get(key);
        return v != null ? v : valueIfKeyNotFound;
    }
    public void put(int key, boolean value) { map.put(key, value); }
    public void append(int key, boolean value) { map.put(key, value); }
    public void delete(int key) { map.remove(key); }
    public void clear() { map.clear(); }
    public int size() { return map.size(); }
    public int indexOfKey(int key) {
        int i = 0;
        for (Integer k : map.keySet()) {
            if (k == key) return i;
            i++;
        }
        return -1;
    }
    public int indexOfValue(boolean value) {
        int i = 0;
        for (Boolean v : map.values()) {
            if (v == value) return i;
            i++;
        }
        return -1;
    }
    public int keyAt(int index) {
        int i = 0;
        for (Integer k : map.keySet()) {
            if (i++ == index) return k;
        }
        return 0;
    }
    public boolean valueAt(int index) {
        int i = 0;
        for (Boolean v : map.values()) {
            if (i++ == index) return v;
        }
        return false;
    }
    public void setValueAt(int index, boolean value) {
        int i = 0;
        for (Integer k : map.keySet()) {
            if (i++ == index) { map.put(k, value); return; }
        }
    }
    public String toString() { return map.toString(); }
}
