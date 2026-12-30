package android.app;

import android.content.Intent;
import android.os.Bundle;

/** Desktop Android runtime leaf: RemoteInput value carrier for Notification.Action. */
public class RemoteInput {
    private final String resultKey;
    private final CharSequence label;
    private final CharSequence[] choices;
    private final boolean allowFreeFormInput;
    private final Bundle extras;

    private RemoteInput(Builder b) {
        this.resultKey = b.resultKey;
        this.label = b.label;
        this.choices = b.choices;
        this.allowFreeFormInput = b.allowFreeFormInput;
        this.extras = b.extras;
    }

    public String getResultKey() { return resultKey; }
    public CharSequence getLabel() { return label; }
    public CharSequence[] getChoices() { return choices; }
    public boolean getAllowFreeFormInput() { return allowFreeFormInput; }
    public Bundle getExtras() { return extras; }

    public static Bundle getResultsFromIntent(Intent intent) {
        return null;
    }

    public static void addResultsToIntent(RemoteInput[] remoteInputs, Intent intent, Bundle results) {
    }

    public static class Builder {
        private final String resultKey;
        private CharSequence label;
        private CharSequence[] choices;
        private boolean allowFreeFormInput = true;
        private final Bundle extras = new Bundle();

        public Builder(String resultKey) { this.resultKey = resultKey; }
        public Builder setLabel(CharSequence label) { this.label = label; return this; }
        public Builder setChoices(CharSequence[] choices) { this.choices = choices; return this; }
        public Builder setAllowFreeFormInput(boolean allow) { this.allowFreeFormInput = allow; return this; }
        public Builder setEditChoicesBeforeSending(int mode) { return this; }
        public Builder addExtras(Bundle extras) { if (extras != null) this.extras.putAll(extras); return this; }
        public RemoteInput build() { return new RemoteInput(this); }
    }
}
