package androidx.recyclerview.widget;

import android.view.View;

/**
 * Desktop Android runtime leaf mirroring the package-private
 * androidx.recyclerview.widget.ViewBoundsCheck holder: Chimahon's
 * WebtoonLayoutManager reads mVerticalBoundCheck.mCallback directly.
 */
class ViewBoundsCheck {

    interface Callback {
        int getParentStart();
        int getParentEnd();
        int getChildStart(View child);
        int getChildEnd(View child);
    }

    Callback mCallback;

    ViewBoundsCheck() {
    }

    ViewBoundsCheck(Callback callback) {
        mCallback = callback;
    }
}
