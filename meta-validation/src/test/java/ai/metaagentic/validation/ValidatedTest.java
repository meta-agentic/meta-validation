// SPDX-License-Identifier: Apache-2.0
package ai.metaagentic.validation;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Validated — declarative validation annotations")
class ValidatedTest {

    /** Sample record exercising every annotation, validated in its compact constructor. */
    record Sample(
            @NotNull String id,
            @NotBlank String name,
            @Pattern(value = "[a-z]+", message = "must be lowercase letters") String code,
            @NonNegative long quantity) {
        Sample {
            Validated.check(Sample.class, id, name, code, quantity);
        }
    }

    @Test
    @DisplayName("accepts a fully valid record")
    void acceptsValid() {
        assertThatCode(() -> new Sample("x", "Name", "abc", 0L)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("@NotNull rejects null and names the field")
    void rejectsNull() {
        assertThatThrownBy(() -> new Sample(null, "Name", "abc", 1L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("id")
                .hasMessageContaining("must not be null");
    }

    @Test
    @DisplayName("@NotBlank rejects blank")
    void rejectsBlank() {
        assertThatThrownBy(() -> new Sample("x", "  ", "abc", 1L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("name")
                .hasMessageContaining("must not be blank");
    }

    @Test
    @DisplayName("@Pattern rejects a non-matching value with the custom message")
    void rejectsPatternMismatch() {
        assertThatThrownBy(() -> new Sample("x", "Name", "ABC9", 1L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("code")
                .hasMessageContaining("must be lowercase letters");
    }

    @Test
    @DisplayName("@NonNegative rejects a negative number")
    void rejectsNegative() {
        assertThatThrownBy(() -> new Sample("x", "Name", "abc", -1L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("quantity")
                .hasMessageContaining("must not be negative");
    }

    @Test
    @DisplayName("arity mismatch is a programming error (IllegalStateException)")
    void rejectsArityMismatch() {
        assertThatThrownBy(() -> Validated.check(Sample.class, "x", "Name"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("expected 4 values");
    }

    @Test
    @DisplayName("a non-record type is a programming error (IllegalStateException)")
    void rejectsNonRecord() {
        assertThatThrownBy(() -> Validated.check(String.class, "x"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not a record");
    }

    /** Ordinary (non-record) class validating itself via the reflective overload. */
    static final class Money {
        @NotBlank
        @Pattern(value = "[A-Z]{3}", message = "must be an ISO-4217 code")
        private final String currency;

        @NonNegative
        private final long minorUnits;

        Money(String currency, long minorUnits) {
            this.currency = currency;
            this.minorUnits = minorUnits;
            Validated.check(this);
        }
    }

    @Test
    @DisplayName("check(Object) validates an ordinary class's annotated fields")
    void normalClassValid() {
        assertThatCode(() -> new Money("EUR", 0L)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("check(Object) enforces @Pattern on an ordinary class field")
    void normalClassPattern() {
        assertThatThrownBy(() -> new Money("eur", 1L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("currency")
                .hasMessageContaining("ISO-4217");
    }

    @Test
    @DisplayName("check(Object) enforces @NonNegative on an ordinary class field")
    void normalClassNegative() {
        assertThatThrownBy(() -> new Money("EUR", -5L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("minorUnits")
                .hasMessageContaining("must not be negative");
    }

    @Test
    @DisplayName("check(Object) rejects a null instance")
    void normalClassNullInstance() {
        assertThatThrownBy(() -> Validated.check(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("instance");
    }

    /** Record exercising the bound / size / temporal annotations. */
    record Bounds(
            @Min(0) int score,
            @MinMax(min = 1, max = 5) int rating,
            @Length(10) String code,
            @NotEmpty @Size(3) List<String> tags,
            @After("2020-01-01T00:00:00Z") Instant when) {
        Bounds {
            Validated.check(Bounds.class, score, rating, code, tags, when);
        }
    }

    private static final Instant T = Instant.parse("2026-06-17T00:00:00Z");

    @Test
    @DisplayName("accepts a valid bounded record")
    void boundsValid() {
        assertThatCode(() -> new Bounds(50, 3, "abc", List.of("a"), T)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("@Min rejects below the lower bound")
    void minRejected() {
        assertThatThrownBy(() -> new Bounds(-1, 3, "abc", List.of("a"), T))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("score");
    }

    @Test
    @DisplayName("@MinMax rejects outside the range")
    void minMaxRejected() {
        assertThatThrownBy(() -> new Bounds(50, 9, "abc", List.of("a"), T))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("rating");
    }

    @Test
    @DisplayName("@Length rejects a too-long string")
    void lengthRejected() {
        assertThatThrownBy(() -> new Bounds(50, 3, "12345678901", List.of("a"), T))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("code");
    }

    @Test
    @DisplayName("@NotEmpty rejects an empty collection")
    void notEmptyRejected() {
        assertThatThrownBy(() -> new Bounds(50, 3, "abc", List.of(), T))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("tags");
    }

    @Test
    @DisplayName("@Size rejects an oversized collection")
    void sizeRejected() {
        assertThatThrownBy(() -> new Bounds(50, 3, "abc", List.of("a", "b", "c", "d"), T))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("tags");
    }

    @Test
    @DisplayName("@After rejects an instant before the reference")
    void afterRejected() {
        assertThatThrownBy(() -> new Bounds(50, 3, "abc", List.of("a"), Instant.parse("2019-01-01T00:00:00Z")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("when");
    }

    // ── open bounds (inclusivity) ──────────────────────────────────────

    record OpenBounds(
            @Min(value = 0, inclusive = false) double positive,
            @MinMax(min = 0, max = 1, maxInclusive = false) double discount) {
        OpenBounds {
            Validated.check(OpenBounds.class, positive, discount);
        }
    }

    @Test
    @DisplayName("@Min(inclusive=false) rejects the boundary value")
    void exclusiveMinRejectsBoundary() {
        assertThatCode(() -> new OpenBounds(0.1, 0.5)).doesNotThrowAnyException();
        assertThatThrownBy(() -> new OpenBounds(0.0, 0.5))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("positive")
                .hasMessageContaining("> 0.0");
    }

    @Test
    @DisplayName("@MinMax(maxInclusive=false) accepts the half-open [0,1) and rejects 1")
    void halfOpenIntervalRejectsUpperBound() {
        assertThatCode(() -> new OpenBounds(0.1, 0.0)).doesNotThrowAnyException();
        assertThatThrownBy(() -> new OpenBounds(0.1, 1.0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("discount");
    }

    // ── cross-field ordering (@FieldOrder) ─────────────────────────────

    @FieldOrder(from = "min", to = "max")
    record NumRange(int min, int max) {
        NumRange {
            Validated.check(NumRange.class, min, max);
        }
    }

    @Test
    @DisplayName("@FieldOrder accepts from <= to (inclusive) and rejects from > to on a record")
    void fieldOrderRecord() {
        assertThatCode(() -> new NumRange(1, 5)).doesNotThrowAnyException();
        assertThatCode(() -> new NumRange(3, 3)).doesNotThrowAnyException();
        assertThatThrownBy(() -> new NumRange(5, 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("min must be <= max");
    }

    @FieldOrder(from = "start", to = "end", inclusive = false)
    static final class Interval {
        private final Instant start;
        private final Instant end;

        Interval(Instant start, Instant end) {
            this.start = start;
            this.end = end;
            Validated.check(this);
        }
    }

    @Test
    @DisplayName("@FieldOrder(inclusive=false) enforces a strict from < to on a class (Instants)")
    void fieldOrderClassStrict() {
        Instant a = Instant.parse("2025-01-01T00:00:00Z");
        Instant b = Instant.parse("2025-01-02T00:00:00Z");
        assertThatCode(() -> new Interval(a, b)).doesNotThrowAnyException();
        assertThatThrownBy(() -> new Interval(a, a))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("start must be < end");
    }

    // ── whole-object invariant (@AssertTrue) ───────────────────────────

    static final class Shares {
        private final int mine;
        private final int yours;

        Shares(int mine, int yours) {
            this.mine = mine;
            this.yours = yours;
            Validated.check(this);
        }

        @AssertTrue(message = "shares must add up to 100")
        boolean isWhole() {
            return mine + yours == 100;
        }
    }

    @Test
    @DisplayName("@AssertTrue passes a satisfied invariant and rejects a violated one")
    void assertTrueClass() {
        assertThatCode(() -> new Shares(60, 40)).doesNotThrowAnyException();
        assertThatThrownBy(() -> new Shares(60, 50))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("add up to 100");
    }

    record BadInvariant(int value) {
        BadInvariant {
            Validated.check(BadInvariant.class, value);
        }

        @AssertTrue
        boolean isPositive() {
            return value > 0;
        }
    }

    @Test
    @DisplayName("@AssertTrue on a record is a programming error (compact-constructor timing)")
    void assertTrueOnRecordRejected() {
        assertThatThrownBy(() -> new BadInvariant(5))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("@AssertTrue on record");
    }
}
