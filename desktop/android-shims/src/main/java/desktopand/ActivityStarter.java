package desktopand;

import android.content.Context;
import android.content.Intent;

import java.util.function.Consumer;

/**
 * Compiled against the desktop Context leaf (not android.jar), so Kotlin
 * callers routing activity starts through the desktop host resolve this
 * helper instead of the stub Context signature.
 */
public final class ActivityStarter {
    private ActivityStarter() {
    }

    public static void setHandler(Consumer<Intent> handler) {
        Context.activityStartHandler = handler;
    }

    public static void start(Intent intent) {
        Consumer<Intent> handler = Context.activityStartHandler;
        if (handler != null && intent != null) {
            handler.accept(intent);
        }
    }
}
