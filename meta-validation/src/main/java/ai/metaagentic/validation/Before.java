// SPDX-License-Identifier: Apache-2.0
package ai.metaagentic.validation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares that the annotated {@link java.time.Instant} must be strictly before the
 * reference instant given as an ISO-8601 string ({@code value}, e.g.
 * {@code "2030-01-01T00:00:00Z"}). {@code null} is skipped (combine with
 * {@link NotNull}). Framework-free; enforced at runtime by
 * {@link Validated#check(Class, Object...)}.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.RECORD_COMPONENT, ElementType.FIELD, ElementType.PARAMETER})
public @interface Before {

    /** ISO-8601 reference instant the value must be strictly before. */
    String value();
}
