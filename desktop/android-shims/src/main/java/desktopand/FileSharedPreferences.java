package desktopand;

import android.content.SharedPreferences;
import android.util.Log;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.StringJoiner;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/**
 * File-backed SharedPreferences for the desktop runtime. As on Android, values
 * keep the type they were stored with: {@link #getAll()} feeds backup and sync,
 * which skip settings whose type does not match.
 *
 * <p>Persisted as Java properties. Strings are stored as is, any other type as
 * {@link #TAG}, a type letter and the value. Files written before types were
 * recorded hold only strings, so the getters also accept those and convert them.
 */
public final class FileSharedPreferences implements SharedPreferences {

    private static final char TAG = '\u0001';

    private final File file;
    private final Map<String, Object> values = new HashMap<>();
    private final CopyOnWriteArrayList<OnSharedPreferenceChangeListener> listeners =
        new CopyOnWriteArrayList<>();

    public FileSharedPreferences(File file) {
        this.file = file;
        if (file.exists()) {
            Properties props = new Properties();
            try (FileInputStream in = new FileInputStream(file)) {
                props.load(in);
            } catch (IOException | IllegalArgumentException e) {
                Log.e("SharedPreferences", "Cannot read " + file, e);
            }
            for (String key : props.stringPropertyNames()) values.put(key, decode(props.getProperty(key)));
        }
    }

    /** Replaces the file in one step, so that a crash cannot leave half of the settings behind. */
    private void persist() {
        Properties props = new Properties();
        for (Map.Entry<String, Object> e : values.entrySet()) props.setProperty(e.getKey(), encode(e.getValue()));
        file.getParentFile().mkdirs();
        File temp = new File(file.getPath() + ".tmp");
        try {
            try (FileOutputStream out = new FileOutputStream(temp)) {
                props.store(out, null);
            }
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            Log.e("SharedPreferences", "Cannot write " + file, e);
        }
    }

    private static String encode(Object value) {
        if (value instanceof Integer) return TAG + "I" + value;
        if (value instanceof Long) return TAG + "L" + value;
        if (value instanceof Float) return TAG + "F" + value;
        if (value instanceof Boolean) return TAG + "B" + value;
        if (value instanceof Set) return TAG + "S" + joinSet((Set<?>) value);
        return (String) value;
    }

    private static Object decode(String raw) {
        if (raw.length() < 2 || raw.charAt(0) != TAG) return raw;
        String value = raw.substring(2);
        try {
            switch (raw.charAt(1)) {
                case 'I': return Integer.valueOf(value);
                case 'L': return Long.valueOf(value);
                case 'F': return Float.valueOf(value);
                case 'B': return Boolean.valueOf(value);
                case 'S': return splitSet(value);
                default: return raw;
            }
        } catch (NumberFormatException e) {
            return raw;
        }
    }

    /** Throws ClassCastException on a type mismatch, like Android; callers there rely on it. */
    private <T> T get(String key, T defValue, Class<T> type, Function<String, T> parse) {
        synchronized (values) {
            Object value = values.get(key);
            if (value == null) return defValue;
            if (value instanceof String && type != String.class) {
                try {
                    value = parse.apply((String) value);
                } catch (NumberFormatException e) {
                    return defValue;
                }
                values.put(key, value);
            }
            return type.cast(value);
        }
    }

    @Override
    public Map<String, ?> getAll() {
        synchronized (values) {
            return new HashMap<>(values);
        }
    }

    @Override
    public String getString(String key, String defValue) {
        return get(key, defValue, String.class, Function.identity());
    }

    @Override
    @SuppressWarnings("unchecked")
    public Set<String> getStringSet(String key, Set<String> defValues) {
        Set<String> value = get(key, null, Set.class, FileSharedPreferences::splitSet);
        return value == null ? defValues : new HashSet<>(value);
    }

    @Override
    public int getInt(String key, int defValue) {
        return get(key, defValue, Integer.class, Integer::valueOf);
    }

    @Override
    public long getLong(String key, long defValue) {
        return get(key, defValue, Long.class, Long::valueOf);
    }

    @Override
    public float getFloat(String key, float defValue) {
        return get(key, defValue, Float.class, Float::valueOf);
    }

    @Override
    public boolean getBoolean(String key, boolean defValue) {
        return get(key, defValue, Boolean.class, Boolean::valueOf);
    }

    @Override
    public boolean contains(String key) {
        synchronized (values) {
            return values.containsKey(key);
        }
    }

    @Override
    public Editor edit() {
        return new EditorImpl();
    }

    @Override
    public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) {
        if (listener != null && !listeners.contains(listener)) listeners.add(listener);
    }

    @Override
    public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) {
        listeners.remove(listener);
    }

    private static String joinSet(Set<?> values) {
        StringJoiner joined = new StringJoiner("\n");
        for (Object value : values) joined.add(escape((String) value));
        return joined.toString();
    }

    private static Set<String> splitSet(String raw) {
        Set<String> values = new HashSet<>();
        if (!raw.isEmpty()) {
            for (String part : raw.split("\n", -1)) values.add(unescape(part));
        }
        return values;
    }

    private static String escape(String value) {
        return value.replace("\\", "\\\\").replace("\n", "\\n");
    }

    private static String unescape(String value) {
        StringBuilder out = new StringBuilder(value.length());
        boolean escaped = false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (escaped) {
                out.append(c == 'n' ? '\n' : c);
                escaped = false;
            } else if (c == '\\') {
                escaped = true;
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    private final class EditorImpl implements Editor {
        /** A null value removes the key. */
        private final Map<String, Object> changes = new HashMap<>();
        private boolean clear;

        private Editor put(String key, Object value) {
            changes.put(key, value);
            return this;
        }

        @Override
        public Editor putString(String key, String value) {
            return put(key, value);
        }

        @Override
        public Editor putStringSet(String key, Set<String> values) {
            return put(key, values == null ? null : new HashSet<>(values));
        }

        @Override
        public Editor putInt(String key, int value) {
            return put(key, value);
        }

        @Override
        public Editor putLong(String key, long value) {
            return put(key, value);
        }

        @Override
        public Editor putFloat(String key, float value) {
            return put(key, value);
        }

        @Override
        public Editor putBoolean(String key, boolean value) {
            return put(key, value);
        }

        @Override
        public Editor remove(String key) {
            return put(key, null);
        }

        @Override
        public Editor clear() {
            clear = true;
            return this;
        }

        @Override
        public boolean commit() {
            apply();
            return true;
        }

        @Override
        public void apply() {
            Set<String> touched = new HashSet<>(changes.keySet());
            synchronized (values) {
                Map<String, Object> before = new HashMap<>(values);
                if (clear) {
                    touched.addAll(values.keySet());
                    values.clear();
                }
                values.putAll(changes);
                values.values().removeIf(Objects::isNull);
                touched.removeIf(key -> Objects.equals(before.get(key), values.get(key)));
                if (touched.isEmpty()) return;
                persist();
            }
            for (String key : touched) {
                for (OnSharedPreferenceChangeListener listener : listeners) {
                    listener.onSharedPreferenceChanged(FileSharedPreferences.this, key);
                }
            }
        }
    }
}
