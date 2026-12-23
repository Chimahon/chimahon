package android.util;

/** Minimal desktop shim for android.util.Property. */
public abstract class Property<T, V> {
    private final Class<V> type;
    private final String name;

    public Property(Class<V> type, String name) {
        this.type = type;
        this.name = name;
    }

    public boolean isReadOnly() { return false; }
    public void set(T object, V value) { throw new UnsupportedOperationException("Property " + name + " is read-only"); }
    public abstract V get(T object);
    public String getName() { return name; }
    public Class<V> getType() { return type; }
}
