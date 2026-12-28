// SPDX-License-Identifier: Apache-2.0
package ai.metaagentic.validation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares that the annotated {@link Number} must lie within the range bounded by {@link #min}
 * and {@link #max}. Each bound is inclusive by default; set {@link #minInclusive} /
 * {@link #maxInclusive} to {@code false} for an open bound — e.g. {@code min=0, max=1,
 * maxInclusive=false} for the half-open interval {@code 0 <= x < 1}. A
 * one-annotation shorthand for {@link Min} + {@link Max}. {@code null} is skipped (combine with
 * {@link NotNull}). Framework-free; enforced at runtime by {@link Validated#check(Class, Object...)}.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.RECORD_COMPONENT, ElementType.FIELD, ElementType.PARAMETER})
public @interface MinMax {

    /** Lower bound (default: unbounded). */
    double min() default Double.NEGATIVE_INFINITY;

    /** Upper bound (default: unbounded). */
    double max() default Double.POSITIVE_INFINITY;

    /** {@code true} → {@code min <= x}; {@code false} → strict {@code min < x}. */
    boolean minInclusive() default true;

    /** {@code true} → {@code x <= max}; {@code false} → strict {@code x < max}. */
    boolean maxInclusive() default true;
}
