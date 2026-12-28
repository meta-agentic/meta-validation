// SPDX-License-Identifier: Apache-2.0
package ai.metaagentic.validation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Class/record-level cross-field ordering constraint: the field named {@link #from}
 * must be {@code <=} the field named {@link #to} (or strictly {@code <} when {@link #inclusive}
 * is {@code false}). Makes the {@code min <= max} / {@code start <= end} shapes
 * <em>declarative</em>, where an imperative {@link Require} call would otherwise be needed.
 *
 * <p>Both fields must hold mutually {@link Comparable} values (numbers, {@link java.time.Instant},
 * {@link java.time.Duration}, …); {@code null} on either side is skipped (combine with
 * {@link NotNull}). Repeatable — declare one per invariant. Framework-free; enforced at runtime by
 * {@link Validated} (record form: {@link Validated#check(Class, Object...)}; class form:
 * {@link Validated#check(Object)}).</p>
 *
 * <pre>{@code
 * @FieldOrder(from = "lentOn", to = "dueOn")            // lentOn <= dueOn
 * public record Loan(Instant lentOn, Instant dueOn) {
 *     public Loan {}
 * }
 * }</pre>
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@Repeatable(FieldOrder.List.class)
public @interface FieldOrder {

    /** Name of the field/component that must be the lower (or equal) value. */
    String from();

    /** Name of the field/component that must be the higher (or equal) value. */
    String to();

    /** {@code true} → {@code from <= to}; {@code false} → strict {@code from < to}. */
    boolean inclusive() default true;

    /** Optional override for the violation message; defaults to a generated one. */
    String message() default "";

    /** Container for repeated {@link FieldOrder} declarations on one type. */
    @Documented
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.TYPE)
    @interface List {
        FieldOrder[] value();
    }
}
