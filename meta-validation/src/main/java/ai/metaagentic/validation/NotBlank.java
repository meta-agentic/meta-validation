// SPDX-License-Identifier: Apache-2.0
package ai.metaagentic.validation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares that the annotated string must be non-null and contain at least one
 * non-whitespace character. Framework-free replacement for
 * {@code jakarta.validation.NotBlank}; enforced at runtime by
 * {@link Validated#check(Class, Object...)}.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.RECORD_COMPONENT, ElementType.FIELD, ElementType.PARAMETER})
public @interface NotBlank {
}
