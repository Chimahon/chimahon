package android.appwidget;

import android.content.ComponentName;

/** Desktop Android runtime leaf: provider metadata for app widgets. */
public class AppWidgetProviderInfo {
    public ComponentName provider;
    public int minWidth;
    public int minHeight;
    public int updatePeriodMillis;
    public int initialLayout;
}
