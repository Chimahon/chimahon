package org.json;

/** Desktop Android runtime leaf: org.json exception. */
public class JSONException extends RuntimeException {
    public JSONException(String message) { super(message); }
    public JSONException(String message, Throwable cause) { super(message, cause); }
    public JSONException(Throwable cause) { super(cause); }
}
