// SPDX-License-Identifier: Apache-2.0
package org.example.library;

import ai.metaagentic.validation.NonNegative;
import ai.metaagentic.validation.NotBlank;

public final class Member {
    @NotBlank private final String name;
    @NonNegative private final int openLoans;

    public Member(String name, int openLoans) {
        this.name = name;
        this.openLoans = openLoans;
    }

    public String name() {
        return name;
    }

    public int openLoans() {
        return openLoans;
    }
}
