// SPDX-License-Identifier: Apache-2.0
package ai.metaagentic.validation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares that the annotated value's {@code toString()} must fully match the
 * given regular expression. {@code null} values are skipped (combine with
 * {@link NotNull} / {@link NotBlank} to forbid null). Framework-free replacement
 * for {@code jakarta.validation.Pattern}; enforced at runtime by
 * {@link Validated#check(Class, Object...)}.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.RECORD_COMPONENT, ElementType.FIELD, ElementType.PARAMETER})
public @interface Pattern {

    /** The regular expression the value must fully match. */
    String value();

    /** Optional clause appended to the failure message (e.g. "must be a kebab-case slug"). */
    String message() default "";
}
