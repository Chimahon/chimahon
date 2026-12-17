package android.app;

import android.graphics.drawable.Icon;

/** Desktop Android runtime leaf: Person value carrier used by NotificationCompat. */
public class Person {
    private CharSequence name;
    private Icon icon;
    private String uri;
    private String key;
    private boolean isBot;
    private boolean isImportant;

    private Person(Builder b) {
        this.name = b.name;
        this.icon = b.icon;
        this.uri = b.uri;
        this.key = b.key;
        this.isBot = b.isBot;
        this.isImportant = b.isImportant;
    }

    public CharSequence getName() { return name; }
    public Icon getIcon() { return icon; }
    public String getUri() { return uri; }
    public String getKey() { return key; }
    public boolean isBot() { return isBot; }
    public boolean isImportant() { return isImportant; }

    public static class Builder {
        private CharSequence name;
        private Icon icon;
        private String uri;
        private String key;
        private boolean isBot;
        private boolean isImportant;

        public Builder setName(CharSequence name) { this.name = name; return this; }
        public Builder setIcon(Icon icon) { this.icon = icon; return this; }
        public Builder setUri(String uri) { this.uri = uri; return this; }
        public Builder setKey(String key) { this.key = key; return this; }
        public Builder setBot(boolean isBot) { this.isBot = isBot; return this; }
        public Builder setImportant(boolean isImportant) { this.isImportant = isImportant; return this; }
        public Person build() { return new Person(this); }
    }
}
