package android.view;

/** Desktop Android runtime leaf: Menu interface. */
public interface Menu {
    int NONE = 0;
    int FIRST = 1;
    int CATEGORY_CONTAINER = 0x00010000;
    int CATEGORY_SYSTEM = 0x00020000;
    int CATEGORY_SECONDARY = 0x00030000;
    int CATEGORY_ALTERNATIVE = 0x00040000;

    MenuItem add(CharSequence title);
    MenuItem add(int titleRes);
    MenuItem add(int groupId, int itemId, int order, CharSequence title);
    MenuItem add(int groupId, int itemId, int order, int titleRes);
    MenuItem findItem(int id);
    MenuItem getItem(int index);
    int size();
    void clear();
    void removeItem(int id);
    void removeGroup(int groupId);
}
