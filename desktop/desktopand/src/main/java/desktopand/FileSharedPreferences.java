package desktopand;

import android.content.SharedPreferences;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * File-backed SharedPreferences for the desktop runtime. Values are persisted
 * as Java properties (strings); typed getters convert. Listeners fire on apply.
 */
public final class FileSharedPreferences implements SharedPreferences {

    private final File file;
    private final Properties props = new Properties();
    private final CopyOnWriteArrayList<OnSharedPreferenceChangeListener> listeners =
        new CopyOnWriteArrayList<>();

    public FileSharedPreferences(File file) {
        this.file = file;
        if (file.exists()) {
            try (FileInputStream in = new FileInputStream(file)) {
                props.load(in);
            } catch (IOException ignored) {
            }
        }
    }

    private void persist() {
        file.getParentFile().mkdirs();
        try (FileOutputStream out = new FileOutputStream(file)) {
            props.store(out, null);
        } catch (IOException ignored) {
        }
    }

    @Override
    public Map<String, ?> getAll() {
        Map<String, Object> copy = new HashMap<>();
        for (String key : props.stringPropertyNames()) copy.put(key, props.getProperty(key));
        return Collections.unmodifiableMap(copy);
    }

    @Override
    public String getString(String key, String defValue) {
        return props.getProperty(key, defValue);
    }

    @Override
    public Set<String> getStringSet(String key, Set<String> defValues) {
        String raw = props.getProperty(key);
        if (raw == null) return defValues;
        Set<String> values = new HashSet<>();
        if (!raw.isEmpty()) {
            for (String part : raw.split("\n", -1)) values.add(unescape(part));
        }
        return values;
    }

    @Override
    public int getInt(String key, int defValue) {
        try {
            return props.containsKey(key) ? Integer.parseInt(props.getProperty(key)) : defValue;
        } catch (NumberFormatException e) {
            return defValue;
        }
    }

    @Override
    public long getLong(String key, long defValue) {
        try {
            return props.containsKey(key) ? Long.parseLong(props.getProperty(key)) : defValue;
        } catch (NumberFormatException e) {
            return defValue;
        }
    }

    @Override
    public float getFloat(String key, float defValue) {
        try {
            return props.containsKey(key) ? Float.parseFloat(props.getProperty(key)) : defValue;
        } catch (NumberFormatException e) {
            return defValue;
        }
    }

    @Override
    public boolean getBoolean(String key, boolean defValue) {
        return props.containsKey(key) ? Boolean.parseBoolean(props.getProperty(key)) : defValue;
    }

    @Override
    public boolean contains(String key) {
        return props.containsKey(key);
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
        private final Map<String, String> changes = new HashMap<>();
        private final Set<String> removals = new HashSet<>();
        private boolean clear;

        @Override
        public Editor putString(String key, String value) {
            changes.put(key, value == null ? null : escape(value));
            return this;
        }

        @Override
        public Editor putStringSet(String key, Set<String> values) {
            if (values == null) {
                changes.put(key, null);
            } else {
                StringBuilder joined = new StringBuilder();
                boolean first = true;
                for (String value : values) {
                    if (!first) joined.append('\n');
                    joined.append(escape(value));
                    first = false;
                }
                changes.put(key, joined.toString());
            }
            return this;
        }

        @Override
        public Editor putInt(String key, int value) {
            changes.put(key, Integer.toString(value));
            return this;
        }

        @Override
        public Editor putLong(String key, long value) {
            changes.put(key, Long.toString(value));
            return this;
        }

        @Override
        public Editor putFloat(String key, float value) {
            changes.put(key, Float.toString(value));
            return this;
        }

        @Override
        public Editor putBoolean(String key, boolean value) {
            changes.put(key, Boolean.toString(value));
            return this;
        }

        @Override
        public Editor remove(String key) {
            removals.add(key);
            return this;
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
            Set<String> touched = new HashSet<>();
            if (clear) {
                touched.addAll(props.stringPropertyNames());
                props.clear();
            }
            for (String key : removals) {
                if (props.remove(key) != null) touched.add(key);
            }
            for (Map.Entry<String, String> e : changes.entrySet()) {
                if (e.getValue() == null) {
                    props.remove(e.getKey());
                } else {
                    props.setProperty(e.getKey(), e.getValue());
                }
                touched.add(e.getKey());
            }
            persist();
            for (String key : touched) {
                for (OnSharedPreferenceChangeListener listener : listeners) {
                    listener.onSharedPreferenceChanged(FileSharedPreferences.this, key);
                }
            }
        }
    }
}
