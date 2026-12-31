package android.widget;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;

import java.awt.MouseInfo;
import java.awt.Point;
import java.awt.Window;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.SwingUtilities;

/** Desktop shim for android.widget.PopupMenu backed by Swing JPopupMenu. */
public class PopupMenu {
    public interface OnMenuItemClickListener {
        boolean onMenuItemClick(MenuItem item);
    }

    public interface OnDismissListener {
        void onDismiss(PopupMenu menu);
    }

    private final Context context;
    private final View anchor;
    private final SimpleMenu menu = new SimpleMenu();
    private OnMenuItemClickListener menuItemClickListener;
    private OnDismissListener dismissListener;
    private JPopupMenu activePopup;

    public PopupMenu(Context context, View anchor) {
        this.context = context;
        this.anchor = anchor;
    }

    public PopupMenu(Context context, View anchor, int gravity) {
        this(context, anchor);
    }

    public Menu getMenu() {
        return menu;
    }

    public MenuInflater getMenuInflater() {
        return new MenuInflater(context);
    }

    public void setOnMenuItemClickListener(OnMenuItemClickListener listener) {
        this.menuItemClickListener = listener;
    }

    public void setOnDismissListener(OnDismissListener listener) {
        this.dismissListener = listener;
    }

    public void show() {
        Runnable showTask = () -> {
            JPopupMenu popup = new JPopupMenu();
            for (SimpleMenuItem item : menu.items) {
                if (!item.isVisible()) continue;
                JMenuItem jItem = new JMenuItem(item.getTitle() != null ? item.getTitle().toString() : "");
                jItem.setEnabled(item.isEnabled());
                jItem.addActionListener(e -> {
                    if (menuItemClickListener != null) {
                        menuItemClickListener.onMenuItemClick(item);
                    }
                });
                popup.add(jItem);
            }
            activePopup = popup;
            Window focused = null;
            for (Window w : Window.getWindows()) {
                if (w.isVisible() && (w.isActive() || focused == null)) {
                    focused = w;
                }
            }
            if (focused != null) {
                Point mouse = null;
                try {
                    mouse = MouseInfo.getPointerInfo() != null ? MouseInfo.getPointerInfo().getLocation() : null;
                } catch (Throwable ignored) {}
                int x = 100;
                int y = 100;
                if (mouse != null) {
                    Point p = new Point(mouse);
                    SwingUtilities.convertPointFromScreen(p, focused);
                    x = p.x;
                    y = p.y;
                }
                popup.show(focused, x, y);
            }
        };
        if (SwingUtilities.isEventDispatchThread()) {
            showTask.run();
        } else {
            SwingUtilities.invokeLater(showTask);
        }
    }

    public void dismiss() {
        JPopupMenu p = activePopup;
        if (p != null) {
            SwingUtilities.invokeLater(() -> p.setVisible(false));
        }
        if (dismissListener != null) {
            dismissListener.onDismiss(this);
        }
    }

    private static final class SimpleMenu implements Menu {
        final List<SimpleMenuItem> items = new ArrayList<>();

        @Override
        public MenuItem add(CharSequence title) {
            return add(NONE, NONE, items.size(), title);
        }

        @Override
        public MenuItem add(int titleRes) {
            return add(NONE, NONE, items.size(), String.valueOf(titleRes));
        }

        @Override
        public MenuItem add(int groupId, int itemId, int order, CharSequence title) {
            SimpleMenuItem item = new SimpleMenuItem(groupId, itemId, order, title);
            items.add(item);
            return item;
        }

        @Override
        public MenuItem add(int groupId, int itemId, int order, int titleRes) {
            return add(groupId, itemId, order, String.valueOf(titleRes));
        }

        @Override
        public MenuItem findItem(int id) {
            for (SimpleMenuItem item : items) {
                if (item.itemId == id) return item;
            }
            return null;
        }

        @Override
        public MenuItem getItem(int index) {
            return items.get(index);
        }

        @Override
        public int size() {
            return items.size();
        }

        @Override
        public void clear() {
            items.clear();
        }

        @Override
        public void removeItem(int id) {
            items.removeIf(i -> i.itemId == id);
        }

        @Override
        public void removeGroup(int groupId) {
            items.removeIf(i -> i.groupId == groupId);
        }
    }

    private static final class SimpleMenuItem implements MenuItem {
        final int groupId;
        final int itemId;
        final int order;
        CharSequence title;
        Drawable icon;
        boolean visible = true;
        boolean enabled = true;
        boolean checked = false;

        SimpleMenuItem(int groupId, int itemId, int order, CharSequence title) {
            this.groupId = groupId;
            this.itemId = itemId;
            this.order = order;
            this.title = title;
        }

        @Override public int getItemId() { return itemId; }
        @Override public int getGroupId() { return groupId; }
        @Override public int getOrder() { return order; }
        @Override public MenuItem setTitle(CharSequence title) { this.title = title; return this; }
        @Override public MenuItem setTitle(int title) { this.title = String.valueOf(title); return this; }
        @Override public CharSequence getTitle() { return title; }
        @Override public MenuItem setIcon(Drawable icon) { this.icon = icon; return this; }
        @Override public MenuItem setIcon(int iconRes) { return this; }
        @Override public Drawable getIcon() { return icon; }
        @Override public MenuItem setVisible(boolean visible) { this.visible = visible; return this; }
        @Override public boolean isVisible() { return visible; }
        @Override public MenuItem setEnabled(boolean enabled) { this.enabled = enabled; return this; }
        @Override public boolean isEnabled() { return enabled; }
        @Override public MenuItem setChecked(boolean checked) { this.checked = checked; return this; }
        @Override public boolean isChecked() { return checked; }
        @Override public void setShowAsAction(int actionEnum) {}
        @Override public MenuItem setShowAsActionFlags(int actionEnum) { return this; }
    }
}
