package android.net;

import java.io.File;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Desktop Android runtime leaf: functional Uri + Uri.Builder (file, content, http, package). */
public class Uri implements android.os.Parcelable {
    public static final Uri EMPTY = new Uri("");

    private final String raw;

    private Uri(String raw) { this.raw = raw == null ? "" : raw; }

    public static Uri parse(String s) { return new Uri(s == null ? "" : s); }

    public static Uri fromFile(File f) {
        if (f == null) return EMPTY;
        return new Uri(f.toPath().toUri().toString());
    }

    public static Uri fromParts(String scheme, String ssp, String fragment) {
        StringBuilder sb = new StringBuilder();
        if (scheme != null) sb.append(scheme).append(':');
        if (ssp != null) sb.append(ssp);
        if (fragment != null) sb.append('#').append(fragment);
        return new Uri(sb.toString());
    }

    public static Uri withAppendedPath(Uri baseUri, String pathSegment) {
        if (baseUri == null) return EMPTY;
        if (pathSegment == null || pathSegment.isEmpty()) return baseUri;
        String base = baseUri.toString();
        String seg = pathSegment.startsWith("/") ? pathSegment.substring(1) : pathSegment;
        if (base.endsWith("/")) return new Uri(base + seg);
        return new Uri(base + "/" + seg);
    }

    public static String encode(String s) {
        return encode(s, null);
    }

    public static String encode(String s, String allow) {
        if (s == null) return null;
        String encoded = URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
        if (allow != null) {
            for (int i = 0; i < allow.length(); i++) {
                char c = allow.charAt(i);
                String rep = URLEncoder.encode(String.valueOf(c), StandardCharsets.UTF_8).replace("+", "%20");
                encoded = encoded.replace(rep, String.valueOf(c));
            }
        }
        return encoded;
    }

    public static String decode(String s) {
        if (s == null) return null;
        try {
            return URLDecoder.decode(s, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return s;
        }
    }

    public String getPath() {
        String noFrag = stripFragment(raw);
        String noQuery = stripQuery(noFrag);
        if (noQuery.startsWith("file:")) {
            try {
                return new File(new java.net.URI(noQuery)).getPath();
            } catch (Exception ignored) {
                String rest = noQuery.substring("file:".length());
                if (rest.startsWith("//")) rest = rest.substring(2);
                String p = decode(rest);
                if (p != null && p.length() >= 3 && p.charAt(0) == '/' && p.charAt(2) == ':') {
                    return p.substring(1);
                }
                return p != null ? p : "";
            }
        }
        int i = noQuery.indexOf("://");
        if (i < 0) return noQuery;
        int slash = noQuery.indexOf('/', i + 3);
        return slash >= 0 ? noQuery.substring(slash) : "";
    }

    public String getScheme() {
        int colon = raw.indexOf(':');
        if (colon <= 0) return null;
        int slash = raw.indexOf('/');
        if (slash >= 0 && slash < colon) return null;
        return raw.substring(0, colon);
    }

    public String getHost() {
        String auth = getEncodedAuthority();
        if (auth == null) return null;
        int at = auth.indexOf('@');
        if (at >= 0) auth = auth.substring(at + 1);
        int colon = auth.indexOf(':');
        return colon >= 0 ? auth.substring(0, colon) : auth;
    }

    public int getPort() {
        String auth = getEncodedAuthority();
        if (auth == null) return -1;
        int at = auth.indexOf('@');
        if (at >= 0) auth = auth.substring(at + 1);
        int colon = auth.indexOf(':');
        if (colon < 0) return -1;
        try { return Integer.parseInt(auth.substring(colon + 1)); } catch (NumberFormatException e) { return -1; }
    }

    public String getEncodedAuthority() {
        int i = raw.indexOf("://");
        if (i < 0) return null;
        int start = i + 3;
        int end = raw.length();
        for (char c : new char[] { '/', '?', '#' }) {
            int idx = raw.indexOf(c, start);
            if (idx >= 0 && idx < end) end = idx;
        }
        return raw.substring(start, end);
    }

    public String getAuthority() {
        return decode(getEncodedAuthority());
    }

    public String getLastPathSegment() {
        String p = getPath();
        if (p == null || p.isEmpty()) return null;
        if (p.endsWith("/") && p.length() > 1) p = p.substring(0, p.length() - 1);
        int i = p.lastIndexOf('/');
        return i >= 0 ? p.substring(i + 1) : p;
    }

    public List<String> getPathSegments() {
        List<String> segments = new ArrayList<>();
        String p = getPath();
        if (p != null) {
            for (String segment : p.split("/")) {
                if (!segment.isEmpty()) segments.add(decode(segment));
            }
        }
        return Collections.unmodifiableList(segments);
    }

    public String getEncodedQuery() {
        String noFrag = stripFragment(raw);
        int i = noFrag.indexOf('?');
        return i >= 0 ? noFrag.substring(i + 1) : null;
    }

    public String getQuery() {
        return decode(getEncodedQuery());
    }

    public String getEncodedFragment() {
        int i = raw.indexOf('#');
        return i >= 0 ? raw.substring(i + 1) : null;
    }

    public String getFragment() {
        return decode(getEncodedFragment());
    }

    public String getQueryParameter(String key) {
        List<String> values = getQueryParameters(key);
        return values.isEmpty() ? null : values.get(0);
    }

    public List<String> getQueryParameters(String key) {
        String query = getEncodedQuery();
        if (query == null || query.isEmpty() || key == null) return Collections.emptyList();
        List<String> out = new ArrayList<>();
        for (String pair : query.split("&")) {
            if (pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            String name = decode(eq >= 0 ? pair.substring(0, eq) : pair);
            if (key.equals(name)) {
                out.add(eq >= 0 ? decode(pair.substring(eq + 1)) : "");
            }
        }
        return out;
    }

    public Set<String> getQueryParameterNames() {
        String query = getEncodedQuery();
        if (query == null || query.isEmpty()) return Collections.emptySet();
        Set<String> names = new LinkedHashSet<>();
        for (String pair : query.split("&")) {
            if (pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            names.add(decode(eq >= 0 ? pair.substring(0, eq) : pair));
        }
        return Collections.unmodifiableSet(names);
    }

    public boolean isAbsolute() { return getScheme() != null; }

    public String getEncodedSchemeSpecificPart() {
        String noFrag = stripFragment(raw);
        int i = noFrag.indexOf(':');
        return i >= 0 ? noFrag.substring(i + 1) : noFrag;
    }

    public String getSchemeSpecificPart() {
        return decode(getEncodedSchemeSpecificPart());
    }

    public Builder buildUpon() {
        Builder b = new Builder();
        b.scheme = getScheme();
        b.authority = getEncodedAuthority();
        String p = getPath();
        b.path = p != null ? p : "";
        b.query = getEncodedQuery();
        b.fragment = getEncodedFragment();
        return b;
    }

    private static String stripFragment(String s) {
        int idx = s.indexOf('#');
        return idx >= 0 ? s.substring(0, idx) : s;
    }

    private static String stripQuery(String s) {
        int idx = s.indexOf('?');
        return idx >= 0 ? s.substring(0, idx) : s;
    }

    @Override public String toString() { return raw; }
    @Override public int hashCode() { return raw.hashCode(); }
    @Override public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Uri)) return false;
        return raw.equals(((Uri) o).raw);
    }
    @Override public int describeContents() { return 0; }
    @Override public void writeToParcel(android.os.Parcel dest, int flags) {
        if (dest != null) dest.writeString(raw);
    }

    public static final class Builder {
        private String scheme;
        private String authority;
        private String path = "";
        private String query;
        private String fragment;

        public Builder() { }

        public Builder scheme(String scheme) { this.scheme = scheme; return this; }
        public Builder authority(String authority) { this.authority = encode(authority, ":@"); return this; }
        public Builder encodedAuthority(String authority) { this.authority = authority; return this; }
        public Builder path(String path) { this.path = path != null ? path : ""; return this; }
        public Builder encodedPath(String path) { this.path = path != null ? path : ""; return this; }

        public Builder appendPath(String newSegment) {
            return appendEncodedPath(encode(newSegment));
        }

        public Builder appendEncodedPath(String newSegment) {
            if (newSegment == null || newSegment.isEmpty()) return this;
            String seg = newSegment.startsWith("/") ? newSegment.substring(1) : newSegment;
            if (path.isEmpty()) path = "/" + seg;
            else if (path.endsWith("/")) path = path + seg;
            else path = path + "/" + seg;
            return this;
        }

        public Builder query(String query) { this.query = query; return this; }
        public Builder encodedQuery(String query) { this.query = query; return this; }
        public Builder clearQuery() { this.query = null; return this; }

        public Builder appendQueryParameter(String key, String value) {
            String encoded = encode(key) + "=" + encode(value != null ? value : "");
            if (query == null || query.isEmpty()) query = encoded;
            else query = query + "&" + encoded;
            return this;
        }

        public Builder fragment(String fragment) { this.fragment = encode(fragment); return this; }
        public Builder encodedFragment(String fragment) { this.fragment = fragment; return this; }

        public Uri build() {
            StringBuilder sb = new StringBuilder();
            if (scheme != null && !scheme.isEmpty()) {
                sb.append(scheme).append(':');
            }
            if (authority != null) {
                sb.append("//").append(authority);
            }
            if (path != null && !path.isEmpty()) {
                if (authority != null && !path.startsWith("/")) sb.append('/');
                sb.append(path);
            }
            if (query != null && !query.isEmpty()) {
                sb.append('?').append(query);
            }
            if (fragment != null && !fragment.isEmpty()) {
                sb.append('#').append(fragment);
            }
            return new Uri(sb.toString());
        }

        @Override
        public String toString() {
            return build().toString();
        }
    }
}
