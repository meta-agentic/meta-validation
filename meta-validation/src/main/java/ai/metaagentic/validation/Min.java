// SPDX-License-Identifier: Apache-2.0
package ai.metaagentic.validation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares that the annotated {@link Number} (int, long, float, double, …) must be
 * {@code >= value} (or strictly {@code > value} when {@link #inclusive} is {@code false},
 * e.g. an open lower bound). {@code null} is skipped (combine with {@link NotNull}).
 * Framework-free; enforced at runtime by {@link Validated#check(Class, Object...)}.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.RECORD_COMPONENT, ElementType.FIELD, ElementType.PARAMETER})
public @interface Min {

    /** Lower bound. */
    double value();

    /** {@code true} → {@code value <= x}; {@code false} → strict {@code value < x}. */
    boolean inclusive() default true;
}
