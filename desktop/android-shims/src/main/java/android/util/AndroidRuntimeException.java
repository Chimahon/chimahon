package android.util;

/** Desktop Android runtime leaf: base for framework misuse exceptions. */
public class AndroidRuntimeException extends RuntimeException {
    public AndroidRuntimeException() { }

    public AndroidRuntimeException(String name) { super(name); }

    public AndroidRuntimeException(String name, Throwable cause) { super(name, cause); }

    public AndroidRuntimeException(Exception cause) { super(cause); }
}
