package jforgame.cache;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Entity cache overrides. Zero inherits the store default; negative expiration
 * values disable expiration. Absence of this annotation still enables caching.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface Cached {

    int initialCapacity() default 0;

    int maximumSize() default 0;

    int expireAfterAccessSeconds() default 0;

    int expireAfterWriteSeconds() default 0;

}
