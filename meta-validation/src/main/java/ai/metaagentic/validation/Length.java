// SPDX-License-Identifier: Apache-2.0
package ai.metaagentic.validation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares that the annotated {@link CharSequence}'s length must lie within
 * {@code [min, value]} — {@code value} is the maximum length. {@code null} is
 * skipped (combine with {@link NotNull} / {@link NotBlank}). Framework-free;
 * enforced at runtime by {@link Validated#check(Class, Object...)}.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.RECORD_COMPONENT, ElementType.FIELD, ElementType.PARAMETER})
public @interface Length {

    /** Maximum length (inclusive). */
    int value();

    /** Minimum length (inclusive); defaults to 0. */
    int min() default 0;
}
