// SPDX-License-Identifier: Apache-2.0
package org.example.library;

import ai.metaagentic.validation.Min;
import ai.metaagentic.validation.NotBlank;

public record Book(@NotBlank String title, @Min(1) int copies) {
    public Book {}
}
