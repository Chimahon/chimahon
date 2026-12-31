package android.view.accessibility;

import java.util.ArrayList;
import java.util.List;

/** Desktop Android runtime leaf: AccessibilityNodeInfo. */
public class AccessibilityNodeInfo {
    public static final int ACTION_CLICK = 0x00000010;
    public static final int ACTION_LONG_CLICK = 0x00000020;
    public static final int ACTION_COPY = 0x00004000;
    public static final int ACTION_SELECT = 0x00000004;

    public static class AccessibilityAction {
        public static final AccessibilityAction ACTION_CLICK = new AccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null);
        public static final AccessibilityAction ACTION_LONG_CLICK = new AccessibilityAction(AccessibilityNodeInfo.ACTION_LONG_CLICK, null);
        public static final AccessibilityAction ACTION_COPY = new AccessibilityAction(AccessibilityNodeInfo.ACTION_COPY, null);

        private final int id;
        private final CharSequence label;

        public AccessibilityAction(int actionId, CharSequence label) {
            this.id = actionId;
            this.label = label;
        }

        public int getId() { return id; }
        public CharSequence getLabel() { return label; }
    }

    private CharSequence className;
    private CharSequence text;
    private CharSequence contentDescription;
    private final List<AccessibilityAction> actions = new ArrayList<>();

    public void setClassName(CharSequence className) { this.className = className; }
    public CharSequence getClassName() { return className; }
    public void setText(CharSequence text) { this.text = text; }
    public CharSequence getText() { return text; }
    public void setContentDescription(CharSequence desc) { this.contentDescription = desc; }
    public CharSequence getContentDescription() { return contentDescription; }
    public void addAction(AccessibilityAction action) { if (action != null) actions.add(action); }
    public void addAction(int action) { actions.add(new AccessibilityAction(action, null)); }
    public List<AccessibilityAction> getActionList() { return actions; }
}
