package org.json;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** Desktop Android runtime leaf: org.json.JSONArray on an ArrayList. */
public class JSONArray {
    private final List<Object> values;

    public JSONArray() { values = new ArrayList<>(); }

    public JSONArray(String json) {
        Object parsed = JsonSupport.parse(json);
        if (!(parsed instanceof List)) throw new JSONException("Not a JSONArray");
        values = new ArrayList<>();
        for (Object value : (List<?>) parsed) values.add(JSONObject.wrap(value));
    }

    public JSONArray(Collection<?> collection) {
        values = new ArrayList<>();
        if (collection != null) for (Object value : collection) values.add(JSONObject.wrap(value));
    }

    public int length() { return values.size(); }
    public boolean isEmpty() { return values.isEmpty(); }
    public Object opt(int index) { return index >= 0 && index < values.size() ? values.get(index) : null; }
    public Object get(int index) { return values.get(index); }

    public JSONObject getJSONObject(int index) { return (JSONObject) get(index); }
    public JSONObject optJSONObject(int index) { Object v = opt(index); return v instanceof JSONObject ? (JSONObject) v : null; }
    public JSONArray getJSONArray(int index) { return (JSONArray) get(index); }
    public JSONArray optJSONArray(int index) { Object v = opt(index); return v instanceof JSONArray ? (JSONArray) v : null; }
    public String getString(int index) { return String.valueOf(get(index)); }
    public String optString(int index) { Object v = opt(index); return v == null ? "" : String.valueOf(v); }
    public String optString(int index, String fallback) { Object v = opt(index); return v == null ? fallback : String.valueOf(v); }
    public int getInt(int index) { Object v = get(index); return v instanceof Number ? ((Number) v).intValue() : Integer.parseInt(String.valueOf(v)); }
    public int optInt(int index) { Object v = opt(index); return v instanceof Number ? ((Number) v).intValue() : 0; }
    public long getLong(int index) { Object v = get(index); return v instanceof Number ? ((Number) v).longValue() : Long.parseLong(String.valueOf(v)); }
    public long optLong(int index) { Object v = opt(index); return v instanceof Number ? ((Number) v).longValue() : 0L; }
    public double getDouble(int index) { Object v = get(index); return v instanceof Number ? ((Number) v).doubleValue() : Double.parseDouble(String.valueOf(v)); }
    public double optDouble(int index) { Object v = opt(index); return v instanceof Number ? ((Number) v).doubleValue() : 0d; }
    public boolean getBoolean(int index) { return Boolean.TRUE.equals(get(index)); }
    public boolean optBoolean(int index) { return Boolean.TRUE.equals(opt(index)); }

    public JSONArray put(Object value) {
        values.add(JSONObject.wrap(value));
        return this;
    }

    public JSONArray put(boolean value) { return put((Object) value); }
    public JSONArray put(int value) { return put((Object) value); }
    public JSONArray put(long value) { return put((Object) value); }
    public JSONArray put(double value) { return put((Object) value); }
    public JSONArray put(int index, boolean value) { return put(index, (Object) value); }
    public JSONArray put(int index, int value) { return put(index, (Object) value); }
    public JSONArray put(int index, long value) { return put(index, (Object) value); }
    public JSONArray put(int index, double value) { return put(index, (Object) value); }

    public JSONArray put(int index, Object value) {
        while (values.size() <= index) values.add(null);
        values.set(index, JSONObject.wrap(value));
        return this;
    }

    public Object remove(int index) {
        return index >= 0 && index < values.size() ? values.remove(index) : null;
    }

    @Override public String toString() {
        StringBuilder out = new StringBuilder("[");
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) out.append(',');
            out.append(JsonSupport.valueToString(values.get(i)));
        }
        return out.append(']').toString();
    }
}
