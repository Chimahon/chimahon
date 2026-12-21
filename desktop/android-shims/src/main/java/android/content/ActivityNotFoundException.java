package android.content;

/** Desktop Android runtime leaf. */
public class ActivityNotFoundException extends RuntimeException {
    public ActivityNotFoundException() { super(); }
    public ActivityNotFoundException(String message) { super(message); }
}
