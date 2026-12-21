package android.app.assist;

import android.net.Uri;

/** Desktop Android runtime leaf: AssistContent carrier. */
public class AssistContent {
    private Uri webUri;

    public void setWebUri(Uri uri) { this.webUri = uri; }
    public Uri getWebUri() { return webUri; }
}
