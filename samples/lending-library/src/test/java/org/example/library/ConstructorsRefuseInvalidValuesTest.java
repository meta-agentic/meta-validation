// SPDX-License-Identifier: Apache-2.0
package org.example.library;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import org.junit.jupiter.api.Test;

/** The sources hold only annotations, so a refusal here proves the processor ran. */
class ConstructorsRefuseInvalidValuesTest {

    private static final Instant MONDAY = Instant.parse("2026-01-05T00:00:00Z");
    private static final Instant FRIDAY = Instant.parse("2026-01-09T00:00:00Z");

    @Test
    void validValuesAreAccepted() {
        assertDoesNotThrow(() -> new Loan(new Book("Emma", 1), MONDAY, FRIDAY));
    }

    @Test
    void aRecordRefusesABlankTitle() {
        var refused = assertThrows(IllegalArgumentException.class, () -> new Book(" ", 1));
        assertEquals("title must not be blank", refused.getMessage());
    }

    @Test
    void aRecordRefusesFieldsInTheWrongOrder() {
        var refused = assertThrows(IllegalArgumentException.class,
                () -> new Loan(new Book("Emma", 1), FRIDAY, MONDAY));
        assertEquals("lentOn must be <= dueOn", refused.getMessage());
    }

    @Test
    void aClassRefusesANegativeNumber() {
        var refused = assertThrows(IllegalArgumentException.class, () -> new Member("Ada", -1));
        assertEquals("openLoans must not be negative", refused.getMessage());
    }
}
