package org.json;

/** Desktop Android runtime leaf: minimal JSON tokenizer facade. */
public class JSONTokener {
    private final String source;
    private int index;

    public JSONTokener(String source) {
        this.source = source != null ? source : "";
    }

    public Object nextValue() throws JSONException {
        skipWhitespace();
        if (index >= source.length()) throw new JSONException("End of input");
        char c = source.charAt(index);
        if (c == '{') return new JSONObject(source.substring(index));
        if (c == '[') return new JSONArray(source.substring(index));
        return JsonSupport.parse(source, new int[] { index });
    }

    public char next() {
        return index < source.length() ? source.charAt(index++) : 0;
    }

    public boolean more() { return index < source.length(); }

    public void back() {
        if (index > 0) index--;
    }

    private void skipWhitespace() {
        while (index < source.length() && Character.isWhitespace(source.charAt(index))) index++;
    }
}
