// SPDX-License-Identifier: Apache-2.0
package ai.metaagentic.validation;

/**
 * Tiny framework-free precondition helper for domain invariants.
 *
 * <p>A framework-free domain module cannot use {@code jakarta.validation}. For a check
 * outside a constructor, or one no annotation expresses, {@code Require} offers short
 * guard clauses that throw plain {@code java.lang} exceptions.</p>
 *
 * <p>Argument guards throw {@link IllegalArgumentException}; state guards throw
 * {@link IllegalStateException}. Each guard returns the validated value so it can
 * be used inline in field assignments.</p>
 */
public final class Require {

    private Require() {
    }

    /**
     * Requires that {@code value} is non-null.
     *
     * @param value the value to check
     * @param name  the field/argument name, used in the failure message
     * @param <T>   the value type
     * @return {@code value}, guaranteed non-null
     * @throws IllegalArgumentException if {@code value} is {@code null}
     */
    public static <T> T notNull(T value, String name) {
        if (value == null) {
            throw new IllegalArgumentException(name + " must not be null");
        }
        return value;
    }

    /**
     * Requires that {@code value} is a non-null, non-blank string.
     *
     * @param value the string to check
     * @param name  the field/argument name, used in the failure message
     * @return {@code value}, guaranteed non-blank
     * @throws IllegalArgumentException if {@code value} is {@code null} or blank
     */
    public static String notBlank(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    /**
     * Requires that a domain-state {@code condition} holds.
     *
     * @param condition the condition that must be {@code true}
     * @param message   the failure message
     * @throws IllegalStateException if {@code condition} is {@code false}
     */
    public static void state(boolean condition, String message) {
        if (!condition) {
            throw new IllegalStateException(message);
        }
    }

    /**
     * Requires that an {@code argument} condition holds.
     *
     * @param condition the condition that must be {@code true}
     * @param message   the failure message
     * @throws IllegalArgumentException if {@code condition} is {@code false}
     */
    public static void argument(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }
}
