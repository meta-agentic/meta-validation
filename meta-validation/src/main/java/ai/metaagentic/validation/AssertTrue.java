// SPDX-License-Identifier: Apache-2.0
package ai.metaagentic.validation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Whole-object invariant escape hatch: the annotated no-argument {@code boolean} method
 * must return {@code true}. The declarative form of an imperative {@link Require} check, mirroring
 * Bean Validation's {@code @AssertTrue} — for arbitrary predicates that shouldn't be encoded as an
 * annotation grammar (shares that add up to a whole, a total that matches its lines, …).
 *
 * <p>Enforced by the <strong>class form</strong> {@link Validated#check(Object)} only: it needs a
 * fully-constructed instance to invoke the method. A record validates in its compact constructor
 * <em>before</em> its components are assigned, so an instance method would read unset fields —
 * {@link Validated#check(Class, Object...)} therefore rejects a record carrying {@code @AssertTrue}
 * with clear guidance (use {@link FieldOrder} or an explicit {@link Require}).</p>
 *
 * <pre>{@code
 * public final class Shares {
 *     private final int mine, yours;
 *     public Shares(int mine, int yours) {
 *         this.mine = mine; this.yours = yours;
 *         Validated.check(this);
 *     }
 *     @AssertTrue(message = "shares must add up to 100")
 *     boolean isWhole() { return mine + yours == 100; }
 * }
 * }</pre>
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface AssertTrue {

    /** Optional override for the violation message; defaults to a generated one. */
    String message() default "";
}
