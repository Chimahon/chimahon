package android.service.quicksettings;

import android.app.Service;
import android.content.ComponentName;
import android.content.Context;

/** Desktop Android runtime leaf: Quick Settings TileService. */
public class TileService extends Service {
    private final Tile tile = new Tile();

    public TileService() { }

    public Tile getQsTile() { return tile; }
    public void onStartListening() { }
    public void onStopListening() { }
    public void onClick() { }
    public void onTileAdded() { }
    public void onTileRemoved() { }
    public void startActivityAndCollapse(android.content.Intent intent) { }
    public void startActivityAndCollapse(android.app.PendingIntent pendingIntent) { }

    public static void requestListeningState(Context context, ComponentName component) { }
}
