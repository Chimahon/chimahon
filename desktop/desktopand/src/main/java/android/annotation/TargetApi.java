package android.annotation;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/** Desktop Android runtime leaf: TargetApi annotation. */
@Retention(RetentionPolicy.CLASS)
public @interface TargetApi {
    int value();
}
