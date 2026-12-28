// SPDX-License-Identifier: Apache-2.0
package org.example.library;

import ai.metaagentic.validation.FieldOrder;
import ai.metaagentic.validation.NotNull;
import java.time.Instant;

@FieldOrder(from = "lentOn", to = "dueOn")
public record Loan(@NotNull Book book, @NotNull Instant lentOn, @NotNull Instant dueOn) {
    public Loan {}
}
