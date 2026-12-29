package android.annotation;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/** Desktop Android runtime leaf: SuppressLint annotation. */
@Retention(RetentionPolicy.CLASS)
public @interface SuppressLint {
    String[] value();
}
