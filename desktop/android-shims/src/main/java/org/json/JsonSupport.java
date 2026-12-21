package org.json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Desktop Android runtime leaf: small recursive-descent JSON reader. */
final class JsonSupport {
    private JsonSupport() { }

    static Object parse(String text, int[] position) {
        Parser parser = new Parser(text != null ? text : "", position != null ? position[0] : 0);
        Object value = parser.value();
        if (position != null) position[0] = parser.index;
        return value;
    }

    static Object parse(String text) {
        return parse(text, null);
    }

    static String quote(String value) {
        if (value == null) return "null";
        StringBuilder out = new StringBuilder(value.length() + 2);
        out.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"': out.append("\\\""); break;
                case '\\': out.append("\\\\"); break;
                case '\n': out.append("\\n"); break;
                case '\r': out.append("\\r"); break;
                case '\t': out.append("\\t"); break;
                default:
                    if (c < 0x20) out.append(String.format("\\u%04x", (int) c));
                    else out.append(c);
            }
        }
        out.append('"');
        return out.toString();
    }

    static String valueToString(Object value) {
        if (value == null) return "null";
        if (value instanceof JSONObject) return value.toString();
        if (value instanceof JSONArray) return value.toString();
        if (value instanceof String) return quote((String) value);
        if (value instanceof Boolean) return value.toString();
        if (value instanceof Number) return value.toString();
        return quote(String.valueOf(value));
    }

    private static final class Parser {
        final String text;
        int index;

        Parser(String text, int index) {
            this.text = text;
            this.index = index;
        }

        Object value() {
            skipWhitespace();
            if (index >= text.length()) throw new JSONException("End of input");
            char c = text.charAt(index);
            switch (c) {
                case '{': return object();
                case '[': return array();
                case '"': return string();
                case 't': expect("true"); return Boolean.TRUE;
                case 'f': expect("false"); return Boolean.FALSE;
                case 'n': expect("null"); return null;
                default: return number();
            }
        }

        private Map<String, Object> object() {
            Map<String, Object> map = new LinkedHashMap<>();
            index++;
            skipWhitespace();
            if (peek() == '}') { index++; return map; }
            while (true) {
                skipWhitespace();
                String key = string();
                skipWhitespace();
                if (peek() != ':') throw new JSONException("Expected ':'");
                index++;
                map.put(key, value());
                skipWhitespace();
                char c = peek();
                index++;
                if (c == '}') return map;
                if (c != ',') throw new JSONException("Expected ',' or '}'");
            }
        }

        private List<Object> array() {
            List<Object> list = new ArrayList<>();
            index++;
            skipWhitespace();
            if (peek() == ']') { index++; return list; }
            while (true) {
                list.add(value());
                skipWhitespace();
                char c = peek();
                index++;
                if (c == ']') return list;
                if (c != ',') throw new JSONException("Expected ',' or ']'");
            }
        }

        private String string() {
            if (peek() != '"') throw new JSONException("Expected string");
            index++;
            StringBuilder out = new StringBuilder();
            while (index < text.length()) {
                char c = text.charAt(index++);
                if (c == '"') return out.toString();
                if (c == '\\') {
                    char esc = text.charAt(index++);
                    switch (esc) {
                        case '"': out.append('"'); break;
                        case '\\': out.append('\\'); break;
                        case '/': out.append('/'); break;
                        case 'b': out.append('\b'); break;
                        case 'f': out.append('\f'); break;
                        case 'n': out.append('\n'); break;
                        case 'r': out.append('\r'); break;
                        case 't': out.append('\t'); break;
                        case 'u':
                            out.append((char) Integer.parseInt(text.substring(index, index + 4), 16));
                            index += 4;
                            break;
                        default: throw new JSONException("Bad escape");
                    }
                } else {
                    out.append(c);
                }
            }
            throw new JSONException("Unterminated string");
        }

        private Object number() {
            int start = index;
            while (index < text.length()) {
                char c = text.charAt(index);
                if ((c >= '0' && c <= '9') || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E') index++;
                else break;
            }
            String number = text.substring(start, index);
            if (number.isEmpty()) throw new JSONException("Expected value");
            try {
                if (number.indexOf('.') < 0 && number.indexOf('e') < 0 && number.indexOf('E') < 0) {
                    long value = Long.parseLong(number);
                    if (value >= Integer.MIN_VALUE && value <= Integer.MAX_VALUE) return (int) value;
                    return value;
                }
                return Double.parseDouble(number);
            } catch (NumberFormatException e) {
                throw new JSONException("Bad number " + number);
            }
        }

        private void expect(String literal) {
            if (!text.startsWith(literal, index)) throw new JSONException("Expected " + literal);
            index += literal.length();
        }

        private char peek() {
            if (index >= text.length()) throw new JSONException("End of input");
            return text.charAt(index);
        }

        private void skipWhitespace() {
            while (index < text.length() && Character.isWhitespace(text.charAt(index))) index++;
        }
    }
}
