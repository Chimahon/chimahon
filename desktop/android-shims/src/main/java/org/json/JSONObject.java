package org.json;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Desktop Android runtime leaf: org.json.JSONObject on a LinkedHashMap. */
public class JSONObject {
    public static final Object NULL = new Object() {
        @Override public boolean equals(Object o) { return o == this || o == null; }
        @Override public int hashCode() { return 0; }
        @Override public String toString() { return "null"; }
    };

    private final Map<String, Object> values;

    public JSONObject() {
        values = new LinkedHashMap<>();
    }

    public JSONObject(String json) {
        Object parsed = JsonSupport.parse(json);
        if (parsed instanceof Map) {
            values = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) parsed).entrySet()) {
                values.put(String.valueOf(entry.getKey()), wrap(entry.getValue()));
            }
        } else {
            throw new JSONException("Not a JSONObject");
        }
    }

    public JSONObject(Map<?, ?> map) {
        values = new LinkedHashMap<>();
        if (map != null) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                values.put(String.valueOf(entry.getKey()), wrap(entry.getValue()));
            }
        }
    }

    JSONObject(Map<String, Object> map, boolean unused) {
        values = map != null ? map : new LinkedHashMap<>();
    }

    public int length() { return values.size(); }
    public boolean has(String name) { return values.containsKey(name); }
    public boolean isNull(String name) { return values.get(name) == null; }
    public Object remove(String name) { return values.remove(name); }
    public void clear() { values.clear(); }

    public Object get(String name) {
        Object value = values.get(name);
        if (value == null && !values.containsKey(name)) throw new JSONException("No value for " + name);
        return value;
    }

    public Object opt(String name) { return values.get(name); }
    public String getString(String name) { return String.valueOf(get(name)); }
    public String optString(String name) { Object v = values.get(name); return v == null ? "" : String.valueOf(v); }
    public String optString(String name, String fallback) { Object v = values.get(name); return v == null ? fallback : String.valueOf(v); }
    public int getInt(String name) { return toInt(get(name)); }
    public int optInt(String name) { return toInt(values.get(name)); }
    public int optInt(String name, int fallback) { Object v = values.get(name); return v == null ? fallback : toInt(v); }
    public long getLong(String name) { return toLong(get(name)); }
    public long optLong(String name) { return toLong(values.get(name)); }
    public long optLong(String name, long fallback) { Object v = values.get(name); return v == null ? fallback : toLong(v); }
    public double getDouble(String name) { return toDouble(get(name)); }
    public double optDouble(String name) { return toDouble(values.get(name)); }
    public double optDouble(String name, double fallback) { Object v = values.get(name); return v == null ? fallback : toDouble(v); }
    public boolean getBoolean(String name) { return Boolean.TRUE.equals(get(name)); }
    public boolean optBoolean(String name) { return Boolean.TRUE.equals(values.get(name)); }
    public boolean optBoolean(String name, boolean fallback) { Object v = values.get(name); return v == null ? fallback : Boolean.TRUE.equals(v); }

    public JSONObject getJSONObject(String name) { return (JSONObject) get(name); }
    public JSONObject optJSONObject(String name) { Object v = values.get(name); return v instanceof JSONObject ? (JSONObject) v : null; }
    public JSONArray getJSONArray(String name) { return (JSONArray) get(name); }
    public JSONArray optJSONArray(String name) { Object v = values.get(name); return v instanceof JSONArray ? (JSONArray) v : null; }

    public JSONObject put(String name, Object value) {
        values.put(name, wrap(value));
        return this;
    }

    public JSONObject put(String name, boolean value) { return put(name, (Object) value); }
    public JSONObject put(String name, int value) { return put(name, (Object) value); }
    public JSONObject put(String name, long value) { return put(name, (Object) value); }
    public JSONObject put(String name, double value) { return put(name, (Object) value); }

    public JSONObject putOpt(String name, Object value) {
        if (name != null && value != null) put(name, value);
        return this;
    }

    public JSONObject accumulate(String name, Object value) {
        Object existing = values.get(name);
        if (existing == null) put(name, value);
        else if (existing instanceof JSONArray) ((JSONArray) existing).put(value);
        else {
            JSONArray array = new JSONArray();
            array.put(existing);
            array.put(value);
            values.put(name, array);
        }
        return this;
    }

    public JSONArray names() {
        JSONArray out = new JSONArray();
        for (String key : values.keySet()) out.put(key);
        return out;
    }

    public Iterator<String> keys() { return values.keySet().iterator(); }

    public Map<String, Object> toMap() { return new LinkedHashMap<>(values); }

    @Override public String toString() {
        StringBuilder out = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> entry : values.entrySet()) {
            if (!first) out.append(',');
            first = false;
            out.append(JsonSupport.quote(entry.getKey())).append(':').append(JsonSupport.valueToString(entry.getValue()));
        }
        return out.append('}').toString();
    }

    public static String quote(String data) {
        if (data == null || data.isEmpty()) return "\"\"";
        StringBuilder sb = new StringBuilder(data.length() + 4);
        sb.append('"');
        for (int i = 0; i < data.length(); i++) {
            char c = data.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    static Object wrap(Object value) {
        if (value == null || value instanceof JSONObject || value instanceof JSONArray
                || value instanceof String || value instanceof Number || value instanceof Boolean) {
            return value;
        }
        if (value instanceof Collection) return new JSONArray((Collection<?>) value);
        if (value instanceof Map) return new JSONObject((Map<?, ?>) value);
        return String.valueOf(value);
    }

    private static int toInt(Object value) {
        if (value instanceof Number) return ((Number) value).intValue();
        try { return Integer.parseInt(String.valueOf(value)); } catch (Exception e) { throw new JSONException("Not an int"); }
    }

    private static long toLong(Object value) {
        if (value instanceof Number) return ((Number) value).longValue();
        try { return Long.parseLong(String.valueOf(value)); } catch (Exception e) { throw new JSONException("Not a long"); }
    }

    private static double toDouble(Object value) {
        if (value instanceof Number) return ((Number) value).doubleValue();
        try { return Double.parseDouble(String.valueOf(value)); } catch (Exception e) { throw new JSONException("Not a double"); }
    }
}
