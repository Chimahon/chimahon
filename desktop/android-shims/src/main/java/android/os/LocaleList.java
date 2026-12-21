package android.os;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Desktop Android runtime leaf: LocaleList backed by java.util.Locale. */
public final class LocaleList {
    private static final LocaleList EMPTY = new LocaleList(new Locale[0]);
    private final Locale[] locales;

    public LocaleList(Locale... list) {
        if (list == null || list.length == 0) {
            this.locales = new Locale[0];
        } else {
            List<Locale> dedup = new ArrayList<>(list.length);
            for (Locale l : list) {
                if (l != null && !dedup.contains(l)) dedup.add(l);
            }
            this.locales = dedup.toArray(new Locale[0]);
        }
    }

    public static LocaleList getEmptyLocaleList() { return EMPTY; }
    public static LocaleList getDefault() { return new LocaleList(Locale.getDefault()); }
    public static LocaleList getAdjustedDefault() { return getDefault(); }

    public static LocaleList forLanguageTags(String list) {
        if (list == null || list.trim().isEmpty()) return EMPTY;
        String[] tags = list.split(",");
        List<Locale> out = new ArrayList<>(tags.length);
        for (String tag : tags) {
            String trimmed = tag.trim();
            if (!trimmed.isEmpty()) out.add(Locale.forLanguageTag(trimmed));
        }
        return new LocaleList(out.toArray(new Locale[0]));
    }

    public static boolean matchesLanguageAndScript(Locale supported, Locale desired) {
        if (supported == null || desired == null) return false;
        if (supported.equals(desired)) return true;
        return supported.getLanguage().equals(desired.getLanguage())
                && (supported.getScript().isEmpty() || desired.getScript().isEmpty()
                || supported.getScript().equals(desired.getScript()));
    }

    public Locale get(int index) {
        return (index >= 0 && index < locales.length) ? locales[index] : null;
    }

    public boolean isEmpty() { return locales.length == 0; }
    public int size() { return locales.length; }

    public int indexOf(Locale locale) {
        for (int i = 0; i < locales.length; i++) {
            if (locales[i].equals(locale)) return i;
        }
        return -1;
    }

    public String toLanguageTags() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < locales.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(locales[i].toLanguageTag());
        }
        return sb.toString();
    }

    public Locale getFirstMatch(String[] supportedLocales) {
        if (locales.length == 0) return null;
        if (supportedLocales == null || supportedLocales.length == 0) return locales[0];
        for (Locale wanted : locales) {
            for (String tag : supportedLocales) {
                Locale cand = Locale.forLanguageTag(tag);
                if (matchesLanguageAndScript(cand, wanted)) return cand;
            }
        }
        return locales[0];
    }

    @Override public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof LocaleList)) return false;
        return Arrays.equals(locales, ((LocaleList) other).locales);
    }

    @Override public int hashCode() { return Arrays.hashCode(locales); }
    @Override public String toString() { return "[" + toLanguageTags() + "]"; }
}
