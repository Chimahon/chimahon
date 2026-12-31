package android.view;

import android.content.Context;
import android.widget.FrameLayout;

/**
 * Desktop Android runtime leaf: minimal ViewBinding-compatible inflater.
 * Real layouts are Compose in this product; reader error overlays only need a
 * root view, and their optional action views bind to null without crashing.
 */
public class LayoutInflater {
    public interface Factory {
        View onCreateView(String name, Context context, android.util.AttributeSet attrs);
    }

    public interface Factory2 extends Factory {
        View onCreateView(View parent, String name, Context context, android.util.AttributeSet attrs);
    }

    private final Context context;

    protected LayoutInflater(Context context) {
        this.context = context;
    }

    public static LayoutInflater from(Context context) {
        return new LayoutInflater(context);
    }

    public Context getContext() {
        return context;
    }

    public View inflate(int resource, ViewGroup root) {
        return inflate(resource, root, root != null);
    }

    public View inflate(int resource, ViewGroup root, boolean attachToRoot) {
        FrameLayout view = new FrameLayout(context);
        if (attachToRoot && root != null) {
            root.addView(view, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
        }
        return view;
    }

    public LayoutInflater cloneInContext(Context newContext) {
        return new LayoutInflater(newContext);
    }
}
