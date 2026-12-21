package desktopand;

import java.util.Locale;

/**
 * CLDR cardinal plural keyword ("zero"/"one"/"two"/"few"/"many"/"other")
 * for integer quantities, replacing ICU4J's PluralRules in MOKO's JVM
 * PluralsResource (patched by PatchMokoJvm to call this bridge).
 *
 * This is the ONLY functionality the shipped ICU4J jar was used for:
 * byte/slash/dotted/ServiceLoader scans of every shipped jar found a single
 * call site (PluralsResource.getPluralMessage -> ULocale + PluralRules.select).
 * Rules below cover every locale shipped in the i18n bundles plus common
 * extras; they are validated against ICU4J 73.1 over a locale x quantity
 * matrix (see docs/test-results.md §49). Unknown languages fall back to
 * "other", which matches CLDR for the no-distinction languages and degrades
 * gracefully elsewhere (bundle lookup falls back to key.other anyway).
 *
 * Operands use the absolute value, mirroring CLDR (n = absolute value).
 */
public final class PluralKeyword {
    private PluralKeyword() {
    }

    public static String select(Locale locale, int quantity) {
        long n = Math.abs((long) quantity);
        String lang = locale.getLanguage();
        // Legacy Java language codes.
        switch (lang) {
            case "iw":
                lang = "he";
                break;
            case "in":
                lang = "id";
                break;
            case "ji":
                lang = "yi";
                break;
            case "tl":
                lang = "fil";
                break;
            default:
                break;
        }
        switch (lang) {
            // No plural distinction (always "other").
            case "ja": case "zh": case "ko": case "vi": case "th": case "id":
            case "ms": case "jv": case "km": case "my": case "lo": case "bo":
            case "dz": case "az": case "cv": case "sa": case "sah":
                return "other";
            // Arabic: full six-way split.
            case "ar":
                if (n == 0) return "zero";
                if (n == 1) return "one";
                if (n == 2) return "two";
                long mod100 = n % 100;
                if (mod100 >= 3 && mod100 <= 10) return "few";
                if (mod100 >= 11 && mod100 <= 99) return "many";
                return "other";
            // East Slavic rules (with "many").
            case "ru": case "uk": case "be":
                if (n % 10 == 1 && n % 100 != 11) return "one";
                if (n % 10 >= 2 && n % 10 <= 4 && !(n % 100 >= 12 && n % 100 <= 14)) return "few";
                if (n % 10 == 0 || (n % 10 >= 5 && n % 10 <= 9) || (n % 100 >= 11 && n % 100 <= 14)) return "many";
                return "other";
            // South Slavic rules (no "many" for integers in CLDR/ICU).
            case "hr": case "sr": case "bs": case "sh":
                if (n % 10 == 1 && n % 100 != 11) return "one";
                if (n % 10 >= 2 && n % 10 <= 4 && !(n % 100 >= 12 && n % 100 <= 14)) return "few";
                return "other";
            case "pl":
                if (n == 1) return "one";
                if (n % 10 >= 2 && n % 10 <= 4 && !(n % 100 >= 12 && n % 100 <= 14)) return "few";
                if (n % 10 <= 1 || (n % 10 >= 5 && n % 10 <= 9) || (n % 100 >= 12 && n % 100 <= 14)) return "many";
                return "other";
            case "cs": case "sk":
                if (n == 1) return "one";
                if (n >= 2 && n <= 4) return "few";
                return "other";
            case "sl":
                if (n % 100 == 1) return "one";
                if (n % 100 == 2) return "two";
                if ((n % 100 >= 3 && n % 100 <= 4) || n % 100 == 0) return "few";
                return "other";
            case "mk":
                if (n == 1 || (n % 10 == 1 && n % 100 != 11)) return "one";
                return "other";
            case "lv":
                if (n % 10 == 0 || (n % 100 >= 11 && n % 100 <= 19)) return "zero";
                if (n % 10 == 1 && n % 100 != 11) return "one";
                return "other";
            case "lt":
                if (n % 10 == 1 && !(n % 100 >= 11 && n % 100 <= 19)) return "one";
                if (n % 10 >= 2 && n % 10 <= 9 && !(n % 100 >= 11 && n % 100 <= 19)) return "few";
                return "other";
            case "ro":
                if (n == 1) return "one";
                if (n == 0 || (n % 100 >= 1 && n % 100 <= 19)) return "few";
                return "other";
            case "he":
                if (n == 1) return "one";
                if (n == 2) return "two";
                return "other";
            // Celtic.
            case "ga":
                if (n == 1) return "one";
                if (n == 2) return "two";
                if (n >= 3 && n <= 6) return "few";
                if (n >= 7 && n <= 10) return "many";
                return "other";
            case "gd":
                if (n == 1 || n == 11) return "one";
                if (n == 2 || n == 12) return "two";
                if ((n >= 3 && n <= 10) || (n >= 13 && n <= 19)) return "few";
                return "other";
            case "cy":
                if (n == 0) return "zero";
                if (n == 1) return "one";
                if (n == 2) return "two";
                if (n == 3) return "few";
                if (n == 6) return "many";
                return "other";
            case "br":
                if (n % 10 == 1 && n % 100 != 11 && n % 100 != 71 && n % 100 != 91) return "one";
                if (n % 10 == 2 && n % 100 != 12 && n % 100 != 72 && n % 100 != 92) return "two";
                if (((n % 10 >= 3 && n % 10 <= 4) || n % 10 == 9)
                    && !(n % 100 >= 13 && n % 100 <= 19) && n % 100 != 73 && n % 100 != 74
                    && n % 100 != 75 && n % 100 != 79 && n % 100 != 93 && n % 100 != 94 && n % 100 != 95) return "few";
                return "other";
            // French-like: 0 and 1 are "one"; exact millions are "many" (fr).
            case "fr":
                if (n == 0 || n == 1) return "one";
                if (n % 1000000 == 0) return "many";
                return "other";
            case "am": case "gu": case "bh": case "fa":
                return (n == 0 || n == 1) ? "one" : "other";
            // Indic languages where 0 also takes the "one" form.
            case "as": case "bn": case "hi": case "kn":
                return (n == 0 || n == 1) ? "one" : "other";
            // Portuguese: 0/1 are "one"; exact millions are "many".
            case "pt":
                if (n == 0 || n == 1) return "one";
                if (n % 1000000 == 0) return "many";
                return "other";
            // Romance with CLDR "many" for exact millions.
            case "es": case "ca": case "it":
                if (n == 1) return "one";
                if (n != 0 && n % 1000000 == 0) return "many";
                return "other";
            // Filipino/Cebuano/Tagalog: "one" unless last digit is 4, 6 or 9.
            case "fil": case "ceb":
                return (n % 10 == 4 || n % 10 == 6 || n % 10 == 9) ? "other" : "one";
            // Icelandic.
            case "is":
                return (n % 10 == 1 && n % 100 != 11) ? "one" : "other";
            // Simple one/other languages (incl. all remaining shipped locales).
            case "en": case "de": case "nl": case "sv": case "da": case "nb": case "nn":
            case "no": case "fi": case "et": case "el": case "sq": case "kk":
            case "uz": case "tr": case "hu": case "eu": case "gl": case "eo": case "la":
            case "ml": case "mr": case "ne":
            case "or": case "pa": case "si": case "ta": case "te":
            case "bg": case "kmr":
            case "sc": case "sdh": case "sw": case "ur": case "yi": case "af":
            case "fy": case "fo": case "lb": case "rm": case "zu": case "xh":
                return n == 1 ? "one" : "other";
            default:
                return "other";
        }
    }
}
