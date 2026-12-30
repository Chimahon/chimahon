package android.content;

import java.awt.Toolkit;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;

/** Desktop Android runtime leaf: ClipboardManager backed by host AWT system clipboard. */
public class ClipboardManager {
    private ClipData primaryClip;

    public void setPrimaryClip(ClipData clip) {
        this.primaryClip = clip;
        if (clip != null && clip.getItemCount() > 0) {
            ClipData.Item item = clip.getItemAt(0);
            CharSequence text = item.getText();
            if (text == null && item.getUri() != null) {
                text = item.getUri().toString();
            }
            if (text != null) {
                try {
                    Toolkit.getDefaultToolkit().getSystemClipboard()
                            .setContents(new StringSelection(text.toString()), null);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    public ClipData getPrimaryClip() {
        try {
            Object data = Toolkit.getDefaultToolkit().getSystemClipboard().getData(DataFlavor.stringFlavor);
            if (data instanceof String s) {
                return ClipData.newPlainText("clipboard", s);
            }
        } catch (Throwable ignored) {
        }
        return primaryClip;
    }

    public boolean hasPrimaryClip() {
        return getPrimaryClip() != null;
    }

    public void clearPrimaryClip() {
        primaryClip = null;
    }
}
