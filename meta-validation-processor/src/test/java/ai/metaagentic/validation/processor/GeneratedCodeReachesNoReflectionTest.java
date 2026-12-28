// SPDX-License-Identifier: Apache-2.0
package ai.metaagentic.validation.processor;

import static org.assertj.core.api.Assertions.assertThat;

import ai.metaagentic.validation.processor.ValidationFixtures.Build;
import ai.metaagentic.validation.processor.ValidationFixtures.Outcome;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.tools.Diagnostic;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Construction reaches no reflection, proved two independent ways: the constructors'
 * bytecode is followed through {@code Validated} and no reflective call is found; and the types still
 * construct and refuse under a {@code Validated} whose reflective {@code check} methods do not exist.
 * The controls show that both detectors do fire on the old form, so neither can pass by accident.
 */
@DisplayName("A constructor compiled with the processor reaches no reflection")
class GeneratedCodeReachesNoReflectionTest {

    private static final String IMPORTS = "import java.time.Instant;\nimport java.util.*;\nimport ai.metaagentic.validation.*;\n";

    /** Every constraint at once, plus @FieldOrder on a record. */
    private static final String ALL_RECORD = """
            @FieldOrder(from = "from", to = "to")
            public record AllRecord(
                    @NotNull @Length(value = 8, min = 1) @Pattern("[a-z]+") @NotBlank String word,
                    @NonNegative @Min(0) @Max(9) @MinMax(min = 0, max = 9) int count,
                    @NotEmpty @Size(3) List<String> list,
                    @Before("2030-01-01T00:00:00Z") @After("2020-01-01T00:00:00Z") Instant from,
                    Instant to) {
                public AllRecord { }
            }
            """;

    /** Every field constraint, @FieldOrder and @AssertTrue on a final class. */
    private static final String ALL_CLASS = """
            @FieldOrder(from = "count", to = "limit")
            public final class AllClass {
                @NotNull @Length(value = 8, min = 1) @Pattern("[a-z]+") @NotBlank private final String word;
                @NonNegative @Min(0) @Max(9) @MinMax(min = 0, max = 9) private final int count;
                private final int limit;
                @NotNull @NotEmpty @Size(3) private final List<String> list;
                @NotNull @Before("2030-01-01T00:00:00Z") @After("2020-01-01T00:00:00Z") private final Instant when;
                public AllClass(String word, int count, int limit, List<String> list, Instant when) {
                    this.word = word; this.count = count; this.limit = limit; this.list = list; this.when = when;
                }
                @AssertTrue(message = "limit is not nine") private boolean limitIsNotNine() { return limit != 9; }
                @AssertTrue public Boolean boxed() { return true; }
            }
            """;

    private static final String OPEN_CLASS = """
            public class OpenClass {
                @NotBlank private final String word;
                public OpenClass(String word) { this.word = word; }
            }
            """;

    private static final String OPEN_SUB = """
            public final class OpenSub extends OpenClass { public OpenSub(String word) { super(word); } }
            """;

    private static final String MANUAL = """
            public record Manual(@NotNull String s) {
                public Manual { Validated.check(Manual.class, s); }
            }
            """;

    private static final String OLD_FORM = """
            public record OldForm(@NotNull String s) {
                public OldForm { /*OLD:Validated.check(OldForm.class, s);*/ }
            }
            """;

    private static final String SECONDARY = """
            public record Secondary(@NotNull String s, int n) {
                public Secondary { }
                public Secondary(String s) { this(s, 0); }
            }
            """;

    private static final Map<String, String> SOURCES = new LinkedHashMap<>();

    static {
        for (var entry : Map.of(
                "AllRecord", ALL_RECORD, "AllClass", ALL_CLASS, "OpenClass", OPEN_CLASS, "OpenSub", OPEN_SUB,
                "Manual", MANUAL, "OldForm", OLD_FORM, "Secondary", SECONDARY).entrySet()) {
            SOURCES.put("t." + entry.getKey(), "package t;\n" + IMPORTS + entry.getValue());
        }
    }

    @TempDir
    static Path tmp;

    private static Build generated;
    private static Build reflective;
    private static ClassLoader trap;

    @BeforeAll
    static void compile() throws Exception {
        generated = ValidationFixtures.generated(SOURCES, tmp.resolve("generated"));
        assertThat(generated.ok()).as("%s", generated.diagnostics().getDiagnostics()).isTrue();
        reflective = ValidationFixtures.reflective(SOURCES, tmp.resolve("reflective"));
        assertThat(reflective.ok()).as("%s", reflective.diagnostics().getDiagnostics()).isTrue();
        trap = ValidationFixtures.reflectionTrap(generated.classes());
    }

    private static Path classFile(Build build, String simpleName) {
        return build.classes().resolve("t").resolve(simpleName + ".class");
    }

    @Test
    @DisplayName("bytecode: a record and a final class using every constraint reach no reflective call")
    void bytecodeOfEveryConstraintIsReflectionFree() throws Exception {
        assertThat(ValidationFixtures.reflectiveCalls(classFile(generated, "AllRecord"))).isEmpty();
        assertThat(ValidationFixtures.reflectiveCalls(classFile(generated, "AllClass"))).isEmpty();
    }

    @Test
    @DisplayName("control: the bytecode scan finds the old injected call, and a hand-written one")
    void bytecodeScanFiresOnTheOldForm() throws Exception {
        assertThat(ValidationFixtures.reflectiveCalls(classFile(reflective, "OldForm")))
                .contains("ai/metaagentic/validation/Validated.check", "java/lang/Class.getRecordComponents");
        assertThat(ValidationFixtures.reflectiveCalls(classFile(generated, "Manual")))
                .contains("ai/metaagentic/validation/Validated.check");
    }

    @Test
    @DisplayName("runtime: with the reflective check methods gone, every shape still constructs and refuses")
    void constructsUnderTheTrap() throws Exception {
        List<String> list = List.of("a");
        java.time.Instant at = java.time.Instant.parse("2026-01-01T00:00:00Z");

        assertThat(ValidationFixtures.run(trap, "t.AllRecord", "abc", 1, list, at, at)).isEqualTo(Outcome.OK);
        assertThat(ValidationFixtures.run(trap, "t.AllRecord", null, 1, list, at, at).message())
                .isEqualTo("word must not be null");
        assertThat(ValidationFixtures.run(trap, "t.AllRecord", "abc", 1, list, at.plusSeconds(1), at).message())
                .isEqualTo("from must be <= to");

        assertThat(ValidationFixtures.run(trap, "t.AllClass", "abc", 1, 2, list, at)).isEqualTo(Outcome.OK);
        assertThat(ValidationFixtures.run(trap, "t.AllClass", "abc", -1, 2, list, at).message())
                .isEqualTo("count must not be negative");
        assertThat(ValidationFixtures.run(trap, "t.AllClass", "abc", 1, 9, list, at).message())
                .isEqualTo("limit is not nine");

        assertThat(ValidationFixtures.run(trap, "t.OpenClass", "abc")).isEqualTo(Outcome.OK);
        assertThat(ValidationFixtures.run(trap, "t.OpenClass", " ").message()).isEqualTo("word must not be blank");

        assertThat(ValidationFixtures.run(trap, "t.Secondary", "abc")).isEqualTo(Outcome.OK);
    }

    @Test
    @DisplayName("control: under the trap, a subclass instance and a hand-written call die")
    void trapFiresOnEveryReflectivePath() throws Exception {
        String noSuchMethod = NoSuchMethodError.class.getName();
        assertThat(ValidationFixtures.run(trap, "t.OpenSub", "abc").type()).isEqualTo(noSuchMethod);
        assertThat(ValidationFixtures.run(trap, "t.Manual", "abc").type()).isEqualTo(noSuchMethod);
    }

    @Test
    @DisplayName("the processor notes each type it leaves on the reflective path, and only those")
    void reflectiveFallbackIsNoted() {
        List<String> notes = generated.diagnostics().getDiagnostics().stream()
                .filter(d -> d.getKind() == Diagnostic.Kind.NOTE)
                .map(d -> d.getMessage(null))
                .toList();
        assertThat(notes).noneMatch(n -> n.contains("AllRecord") || n.contains("AllClass") || n.contains("Secondary"));
        assertThat(notes).anyMatch(n -> n.contains("OpenClass") && n.contains("subclass"));
    }
}
