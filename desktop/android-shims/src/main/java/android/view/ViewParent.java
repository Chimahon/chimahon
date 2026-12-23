package android.view;

/** Desktop Android runtime leaf: parent contract used by View/SSIV touch routing. */
public interface ViewParent {
    void requestDisallowInterceptTouchEvent(boolean disallowIntercept);
    default ViewParent getParent() { return null; }
}
