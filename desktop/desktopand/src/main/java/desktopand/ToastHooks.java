package desktopand;

import java.util.function.Consumer;

/**
 * Process-wide hook delivering Android {@code Toast.show()} messages to the
 * Compose Desktop window overlay.
 */
public final class ToastHooks {
    private static volatile Consumer<String> listener;

    private ToastHooks() {}

    public static void setListener(Consumer<String> l) {
        listener = l;
    }

    public static void post(String message) {
        if (message == null || message.isEmpty()) return;
        Consumer<String> l = listener;
        if (l != null) {
            l.accept(message);
        }
    }
}
