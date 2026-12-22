package android.view.accessibility;

/** Desktop Android runtime leaf: accessibility services are unavailable on desktop. */
public class AccessibilityManager {
    public boolean isEnabled() { return false; }
    public boolean isTouchExplorationEnabled() { return false; }
    public void addAccessibilityStateChangeListener(AccessibilityStateChangeListener listener) { }
    public void removeAccessibilityStateChangeListener(AccessibilityStateChangeListener listener) { }

    public interface AccessibilityStateChangeListener {
        void onAccessibilityStateChanged(boolean enabled);
    }
}
