package android.content;

import android.net.Uri;
import java.util.ArrayList;
import java.util.List;

/** Desktop Android runtime leaf: clipboard payload carrier. */
public class ClipData {
    public static class Item {
        private final CharSequence text;
        private final Uri uri;

        public Item(CharSequence text) {
            this.text = text;
            this.uri = null;
        }

        public Item(Uri uri) {
            this.text = null;
            this.uri = uri;
        }

        public CharSequence getText() { return text; }
        public Uri getUri() { return uri; }
        public CharSequence coerceToText(Context context) {
            if (text != null) return text;
            return uri != null ? uri.toString() : "";
        }
    }

    private final CharSequence label;
    private final List<Item> items = new ArrayList<>();

    public ClipData(CharSequence label, Item item) {
        this.label = label;
        if (item != null) items.add(item);
    }

    public static ClipData newPlainText(CharSequence label, CharSequence text) {
        return new ClipData(label, new Item(text));
    }

    public static ClipData newRawUri(CharSequence label, Uri uri) {
        return new ClipData(label, new Item(uri));
    }

    public static ClipData newUri(ContentResolver resolver, CharSequence label, Uri uri) {
        return new ClipData(label, new Item(uri));
    }

    public int getItemCount() { return items.size(); }
    public Item getItemAt(int index) { return items.get(index); }
    public void addItem(Item item) { if (item != null) items.add(item); }
    public CharSequence getLabel() { return label; }
}
