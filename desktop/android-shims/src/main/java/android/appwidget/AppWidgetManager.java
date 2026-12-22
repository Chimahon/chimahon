package android.appwidget;

import android.content.ComponentName;
import android.content.Context;
import android.os.Bundle;

import java.util.Collections;
import java.util.List;

/** Desktop Android runtime leaf: no home-screen widgets on desktop. */
public class AppWidgetManager {
    private static final AppWidgetManager INSTANCE = new AppWidgetManager();

    public static AppWidgetManager getInstance(Context context) {
        return INSTANCE;
    }

    public int[] getAppWidgetIds(ComponentName provider) { return new int[0]; }
    public Bundle getAppWidgetOptions(int appWidgetId) { return new Bundle(); }
    public AppWidgetProviderInfo getAppWidgetInfo(int appWidgetId) { return null; }
    public List<AppWidgetProviderInfo> getInstalledProviders() { return Collections.emptyList(); }
    public void updateAppWidget(int[] appWidgetIds, android.widget.RemoteViews views) { }
    public void updateAppWidget(int appWidgetId, android.widget.RemoteViews views) { }
}
