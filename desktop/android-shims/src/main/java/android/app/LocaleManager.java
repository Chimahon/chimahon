package android.app;

import android.os.LocaleList;

/** Desktop Android runtime leaf: LocaleManager storing application locales. */
public class LocaleManager {
    private volatile LocaleList appLocales = LocaleList.getEmptyLocaleList();

    public LocaleList getApplicationLocales() {
        return appLocales;
    }

    public void setApplicationLocales(LocaleList locales) {
        this.appLocales = locales != null ? locales : LocaleList.getEmptyLocaleList();
    }

    public LocaleList getSystemLocales() {
        return LocaleList.getDefault();
    }
}
