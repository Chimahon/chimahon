package android.content;

import java.util.ArrayList;
import java.util.List;

/** Desktop Android runtime leaf: intent filter descriptor (registration only). */
public class IntentFilter {

    private final List<String> actions = new ArrayList<>();
    private final List<String> dataSchemes = new ArrayList<>();
    private final List<String> categories = new ArrayList<>();

    public IntentFilter() { }

    public IntentFilter(String action) {
        actions.add(action);
    }

    public IntentFilter(String action, String dataType) {
        actions.add(action);
    }

    public final void addAction(String action) {
        if (!actions.contains(action)) actions.add(action);
    }

    public final int countActions() {
        return actions.size();
    }

    public final String getAction(int index) {
        return actions.get(index);
    }

    public final boolean hasAction(String action) {
        return actions.contains(action);
    }

    public final void addDataScheme(String scheme) {
        if (!dataSchemes.contains(scheme)) dataSchemes.add(scheme);
    }

    public final void addCategory(String category) {
        if (!categories.contains(category)) categories.add(category);
    }

    public final boolean matchAction(String action) {
        return actions.contains(action);
    }
}
