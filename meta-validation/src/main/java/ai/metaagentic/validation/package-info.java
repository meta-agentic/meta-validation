// SPDX-License-Identifier: Apache-2.0
/**
 * Framework-free preconditions for pure-Java domain types.
 *
 * <p>The annotations state what a valid value is. The annotation processor of
 * {@code meta-validation-processor} writes the checks into the constructor at compile time, by
 * calling {@link ai.metaagentic.validation.Validated}. {@link ai.metaagentic.validation.Require}
 * holds the same kind of guard for code outside a constructor.</p>
 */
package ai.metaagentic.validation;
