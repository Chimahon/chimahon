package android.util;

import java.util.TreeMap;

/** Desktop Android runtime leaf: SparseArray backed by sorted int map. */
public class SparseArray<E> implements Cloneable {
    private final TreeMap<Integer, E> map = new TreeMap<>();

    public SparseArray() { }
    public SparseArray(int initialCapacity) { }

    public E get(int key) { return map.get(key); }
    public E get(int key, E valueIfKeyNotFound) {
        return map.containsKey(key) ? map.get(key) : valueIfKeyNotFound;
    }
    public void put(int key, E value) { map.put(key, value); }
    public void append(int key, E value) { map.put(key, value); }
    public void delete(int key) { map.remove(key); }
    public void remove(int key) { map.remove(key); }
    public void clear() { map.clear(); }
    public int size() { return map.size(); }
    public boolean contains(int key) { return map.containsKey(key); }

    public int keyAt(int index) {
        int i = 0;
        for (Integer k : map.keySet()) {
            if (i++ == index) return k;
        }
        throw new IndexOutOfBoundsException("index=" + index);
    }

    public E valueAt(int index) {
        int i = 0;
        for (E v : map.values()) {
            if (i++ == index) return v;
        }
        throw new IndexOutOfBoundsException("index=" + index);
    }

    public int indexOfKey(int key) {
        int i = 0;
        for (Integer k : map.keySet()) {
            if (k == key) return i;
            i++;
        }
        return -1;
    }

    @Override
    public SparseArray<E> clone() {
        SparseArray<E> copy = new SparseArray<>();
        copy.map.putAll(this.map);
        return copy;
    }
}
