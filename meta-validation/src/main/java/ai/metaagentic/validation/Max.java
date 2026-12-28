// SPDX-License-Identifier: Apache-2.0
package ai.metaagentic.validation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares that the annotated {@link Number} (int, long, float, double, …) must be
 * {@code <= value} (or strictly {@code < value} when {@link #inclusive} is {@code false},
 * e.g. an open upper bound such as {@code e < 1}). {@code null} is skipped (combine with
 * {@link NotNull}). Framework-free; enforced at runtime by {@link Validated#check(Class, Object...)}.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.RECORD_COMPONENT, ElementType.FIELD, ElementType.PARAMETER})
public @interface Max {

    /** Upper bound. */
    double value();

    /** {@code true} → {@code x <= value}; {@code false} → strict {@code x < value}. */
    boolean inclusive() default true;
}
