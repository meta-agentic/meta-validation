// SPDX-License-Identifier: Apache-2.0
package ai.metaagentic.validation.processor;

import static org.assertj.core.api.Assertions.assertThat;

import ai.metaagentic.validation.processor.ValidationFixtures.Build;
import ai.metaagentic.validation.processor.ValidationFixtures.Outcome;
import java.math.BigDecimal;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Every constraint, on every kind of value, on a record, a final class and a non-final class: the
 * compile-time checks must end exactly where the reflective checks end.
 */
@DisplayName("Generated validation agrees with reflective validation, constraint by constraint")
class GeneratedValidationDifferentialTest {

    private static final String EARLY = "2020-01-01T00:00:00Z";
    private static final String LIMIT = "2026-01-01T00:00:00Z";
    private static final String LATE = "2030-01-01T00:00:00Z";

    /** Every constraint and every attribute that changes its meaning or its message. */
    private static final List<String> ANNOTATIONS = List.of(
            "@NotNull",
            "@NotBlank",
            "@NonNegative",
            "@Pattern(\"[a-z]+\")",
            "@Pattern(value = \"[a-z]+\", message = \"is not lower case\")",
            "@NotEmpty",
            "@Min(0)",
            "@Min(value = 0, inclusive = false)",
            "@Max(5)",
            "@Max(value = 5.5, inclusive = false)",
            "@MinMax(min = 0, max = 5)",
            "@MinMax(min = 0, max = 5, minInclusive = false, maxInclusive = false)",
            "@MinMax(max = 5)",
            "@Length(3)",
            "@Length(value = 3, min = 1)",
            "@Size(2)",
            "@Size(value = 2, min = 1)",
            "@Before(\"" + LIMIT + "\")",
            "@After(\"" + LIMIT + "\")");

    private record ValueKind(String declaration, String typeParameters, List<Object> values) {
    }

    private static final List<ValueKind> KINDS = List.of(
            kind("byte", (byte) -1, (byte) 0, (byte) 3, (byte) 7),
            kind("short", (short) -1, (short) 0, (short) 3, (short) 7),
            kind("int", -1, 0, 3, 5, 7),
            kind("long", Long.MIN_VALUE, -1L, 0L, 5L, Long.MAX_VALUE),
            kind("float", -1f, -0.5f, -0f, 0f, 5f, 5.5f, Float.NaN, Float.POSITIVE_INFINITY),
            kind("double", -1d, -0.5d, -0d, 0d, 5d, 5.5d, Double.NaN, Double.NEGATIVE_INFINITY),
            kind("char", 'a', '-'),
            kind("boolean", true, false),
            kind("Integer", null, -1, 0, 7),
            kind("Long", null, -1L, 0L, 7L),
            kind("Double", null, -1d, -0.5d, Double.NaN, 5.5d),
            kind("BigDecimal", null, new BigDecimal("-1"), new BigDecimal("-0.5"), new BigDecimal("9")),
            kind("Number", null, -1, -0.5d, 9L),
            kind("String", null, "", "  ", "abc", "ABC", "abcdef"),
            kind("CharSequence", null, "", new StringBuilder("  "), new StringBuilder("abcdef"), "abc"),
            kind("Object", null, "", "abc", 7, -1, List.of(), Map.of(), List.of(1, 2, 3),
                    Instant.parse(EARLY), Instant.parse(LATE)),
            kind("List<String>", null, List.of(), List.of("a"), List.of("a", "b", "c")),
            kind("Map<String, String>", null, Map.of(), Map.of("a", "b"), Map.of("a", "b", "c", "d", "e", "f")),
            kind("Set<String>", null, Set.of(), Set.of("a", "b", "c")),
            kind("Instant", null, Instant.parse(EARLY), Instant.parse(LIMIT), Instant.parse(LATE)),
            generic("T", "<T>", null, "abc", -1, List.of()),
            generic("T", "<T extends Number>", null, -1, 7),
            generic("T", "<T extends Comparable<T>>", null, "abc", -1),
            kind("int[]", null, new int[0], new int[] {1}),
            kind("String[]", null, new String[0], new String[] {"a"}, new String[] {"a", "b"}, new String[] {null}));

    private static final String IMPORTS = """
            import java.math.BigDecimal;
            import java.time.Instant;
            import java.util.List;
            import java.util.Map;
            import java.util.Set;
            import ai.metaagentic.validation.*;
            """;

    @TempDir
    static Path tmp;

    private static URLClassLoader generated;
    private static URLClassLoader reflective;
    private static final List<Case> MATRIX = new ArrayList<>();
    private static final List<Case> SCENARIOS = new ArrayList<>();

    private record Case(String target, Object... args) {
        @Override
        public String toString() {
            return target + List.of(java.util.Arrays.stream(args).map(String::valueOf).toArray());
        }
    }

    private static ValueKind kind(String declaration, Object... values) {
        return new ValueKind(declaration, "", java.util.Arrays.asList(values));
    }

    private static ValueKind generic(String declaration, String typeParameters, Object... values) {
        return new ValueKind(declaration, typeParameters, java.util.Arrays.asList(values));
    }

    @BeforeAll
    static void compileBothWays() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        matrixSources(sources);
        scenarioSources(sources);
        Build generatedBuild = ValidationFixtures.generated(sources, tmp.resolve("generated"));
        assertThat(generatedBuild.ok()).as("generated build: %s", generatedBuild.diagnostics().getDiagnostics()).isTrue();
        Build reflectiveBuild = ValidationFixtures.reflective(sources, tmp.resolve("reflective"));
        assertThat(reflectiveBuild.ok()).as("reflective build: %s", reflectiveBuild.diagnostics().getDiagnostics()).isTrue();
        generated = ValidationFixtures.loader(generatedBuild.classes());
        reflective = ValidationFixtures.loader(reflectiveBuild.classes());
    }

    private static void matrixSources(Map<String, String> sources) {
        int id = 0;
        for (String annotation : ANNOTATIONS) {
            for (ValueKind kind : KINDS) {
                id++;
                String record = "t.R" + id;
                String finalClass = "t.F" + id;
                String openClass = "t.N" + id;
                String typeArgs = kind.typeParameters();
                sources.put(record, "package t;\n" + IMPORTS + "public record R" + id + typeArgs + "("
                        + annotation + " " + kind.declaration() + " v) { public R" + id
                        + " { /*OLD:Validated.check(R" + id + ".class, v);*/ } }\n");
                sources.put(finalClass, "package t;\n" + IMPORTS + "public final class F" + id + typeArgs + " { "
                        + annotation + " private final " + kind.declaration() + " v; public F" + id + "("
                        + kind.declaration() + " v) { this.v = v; /*OLD:Validated.check(this);*/ } }\n");
                sources.put(openClass, "package t;\n" + IMPORTS + "public class N" + id + typeArgs + " { "
                        + annotation + " private final " + kind.declaration() + " v; public N" + id + "("
                        + kind.declaration() + " v) { this.v = v; /*OLD:Validated.check(this);*/ } }\n");
                for (Object value : kind.values()) {
                    for (String target : List.of(record, finalClass, openClass)) {
                        MATRIX.add(new Case(target, new Object[] {value}));
                    }
                }
            }
        }
    }

    private static void scenario(Map<String, String> sources, String fqn, String body, Case... cases) {
        sources.put(fqn, "package t;\n" + IMPORTS + body);
        SCENARIOS.addAll(List.of(cases));
    }

    private static void scenarioSources(Map<String, String> sources) {
        Instant early = Instant.parse(EARLY);
        Instant late = Instant.parse(LATE);

        // Which violation wins: the fixed constraint order, not the order written in the source.
        scenario(sources, "t.Wins", """
                public record Wins(
                        @Length(2) @Pattern("a+") @NotBlank String s,
                        @Before("2026-01-01T00:00:00Z") @After("2028-01-01T00:00:00Z") Instant t,
                        @MinMax(min = 2, max = 3) @Max(1) @Min(5) @NonNegative double d) {
                    public Wins { /*OLD:Validated.check(Wins.class, s, t, d);*/ }
                }
                """,
                new Case("t.Wins", " ", early, -7d),
                new Case("t.Wins", "bbb", early, -7d),
                new Case("t.Wins", "aaa", early, -7d),
                new Case("t.Wins", "aa", early, -7d),
                new Case("t.Wins", "aa", late, -7d),
                new Case("t.Wins", "aa", null, -7d),
                new Case("t.Wins", "aa", null, 0d),
                new Case("t.Wins", "aa", null, 5d),
                new Case("t.Wins", "aa", null, 1d));

        // One value violating two constraints at once, for each neighbouring pair in the fixed order.
        String[][] pairs = {
            {"@NotEmpty @NotBlank @NotNull", "String"},
            {"@NotEmpty @NotBlank", "String"},
            {"@Length(0) @Pattern(\"x\") @NotBlank", "String"},
            {"@Pattern(\"x\") @NonNegative", "Integer"},
            {"@Min(5) @Pattern(\"x\")", "Integer"},
            {"@Min(5) @NonNegative", "Integer"},
            {"@Max(1) @Min(5)", "Integer"},
            {"@MinMax(min = 5, max = 9) @Max(1)", "Integer"},
            {"@MinMax(min = 5, max = 9) @Min(5.5)", "Integer"},
            {"@Size(value = 2, min = 1) @NotEmpty", "List<String>"},
            {"@Size(0) @Pattern(\"x\")", "List<String>"},
            {"@Length(0) @Pattern(\"x\")", "String"},
            {"@After(\"2030-01-01T00:00:00Z\") @Before(\"2020-01-01T00:00:00Z\")", "Instant"},
            {"@Before(\"2020-01-01T00:00:00Z\") @Pattern(\"x\")", "Instant"},
        };
        Object[][] pairValues = {
            {null}, {null}, {" ", "b"}, {-1, 3}, {3}, {-1}, {3}, {3}, {3},
            {List.of()}, {List.of("a")}, {"b"}, {Instant.parse(LIMIT)}, {Instant.parse(LIMIT)},
        };
        for (int i = 0; i < pairs.length; i++) {
            String name = "PairR" + i;
            sources.put("t." + name, "package t;\n" + IMPORTS + "public record " + name + "(" + pairs[i][0] + " "
                    + pairs[i][1] + " v) { public " + name + " { /*OLD:Validated.check(" + name + ".class, v);*/ } }\n");
            for (Object value : pairValues[i]) {
                SCENARIOS.add(new Case("t." + name, new Object[] {value}));
            }
        }

        // On a class: the per-field pass, then the order, then the invariant.
        scenario(sources, "t.Stages", """
                @FieldOrder(from = "lo", to = "hi")
                public final class Stages {
                    @NonNegative private final int lo;
                    private final int hi;
                    public Stages(int lo, int hi) { this.lo = lo; this.hi = hi; /*OLD:Validated.check(this);*/ }
                    @AssertTrue boolean never() { return false; }
                }
                """, new Case("t.Stages", -1, -2), new Case("t.Stages", 2, 1), new Case("t.Stages", 1, 2));
        scenario(sources, "t.RecordStages", """
                @FieldOrder(from = "lo", to = "hi")
                public record RecordStages(int lo, @NonNegative int hi) {
                    public RecordStages { /*OLD:Validated.check(RecordStages.class, lo, hi);*/ }
                }
                """, new Case("t.RecordStages", 2, -1), new Case("t.RecordStages", 2, 1));

        // The reflective class path looks only at fields carrying one of four constraints.
        scenario(sources, "t.Gate", """
                public final class Gate {
                    @Min(5) @NotNull private final Integer gated;
                    @Max(1) private final Integer ungated;
                    @Size(1) private final List<String> ungatedList;
                    public Gate(Integer gated, Integer ungated, List<String> list) {
                        this.gated = gated; this.ungated = ungated; this.ungatedList = list;
                        /*OLD:Validated.check(this);*/
                    }
                }
                """,
                new Case("t.Gate", 7, 9, List.of("a", "b")),
                new Case("t.Gate", 1, 0, List.of()),
                new Case("t.Gate", null, 0, List.of()));

        fieldOrderScenarios(sources, early, late);
        invariantScenarios(sources);
        shapeScenarios(sources, late);
    }

    private static void fieldOrderScenarios(Map<String, String> sources, Instant early, Instant late) {
        String[][] kinds = {
            {"int", "int"}, {"long", "long"}, {"short", "short"}, {"byte", "byte"}, {"char", "char"},
            {"double", "double"}, {"float", "float"}, {"boolean", "boolean"}, {"int", "long"},
            {"long", "int"}, {"double", "float"}, {"Integer", "Integer"}, {"Integer", "int"},
            {"Instant", "Instant"}, {"String", "Integer"}, {"Object", "Object"}, {"String", "String"},
        };
        Object[][][] values = {
            {{1, 2}, {2, 2}, {3, 2}},
            {{1L, 2L}, {2L, 2L}, {Long.MAX_VALUE, Long.MIN_VALUE}},
            {{(short) 1, (short) 2}, {(short) 3, (short) 2}},
            {{(byte) 1, (byte) 2}, {(byte) 3, (byte) 2}},
            {{'a', 'b'}, {'b', 'a'}},
            {{1d, 2d}, {Double.NaN, 2d}, {2d, Double.NaN}, {0d, -0d}, {-0d, 0d}, {Double.NaN, Double.NaN}},
            {{1f, 2f}, {Float.NaN, 2f}, {0f, -0f}},
            {{false, true}, {true, false}},
            {{1, 2L}},
            {{1L, 2}},
            {{1d, 2f}},
            {{null, 1}, {1, null}, {1, 2}, {3, 2}},
            {{null, 1}, {3, 2}, {1, 2}},
            {{early, late}, {late, early}, {null, early}},
            {{"a", 1}, {null, 1}},
            {{new Object(), new Object()}, {"a", "b"}, {"b", "a"}, {"a", 1}, {null, null}},
            {{"a", "b"}, {"b", "a"}},
        };
        for (int i = 0; i < kinds.length; i++) {
            String a = kinds[i][0];
            String b = kinds[i][1];
            String record = "OrderR" + i;
            String exclusive = "OrderX" + i;
            String finalClass = "OrderF" + i;
            sources.put("t." + record, "package t;\n" + IMPORTS + "@FieldOrder(from = \"lo\", to = \"hi\")\n"
                    + "public record " + record + "(" + a + " lo, " + b + " hi) { public " + record
                    + " { /*OLD:Validated.check(" + record + ".class, lo, hi);*/ } }\n");
            sources.put("t." + exclusive, "package t;\n" + IMPORTS
                    + "@FieldOrder(from = \"lo\", to = \"hi\", inclusive = false, message = \"lo is not under hi\")\n"
                    + "public record " + exclusive + "(" + a + " lo, " + b + " hi) { public " + exclusive
                    + " { /*OLD:Validated.check(" + exclusive + ".class, lo, hi);*/ } }\n");
            sources.put("t." + finalClass, "package t;\n" + IMPORTS + "@FieldOrder(from = \"lo\", to = \"hi\")\n"
                    + "public final class " + finalClass + " { private final " + a + " lo; private final " + b
                    + " hi; public " + finalClass + "(" + a + " lo, " + b + " hi) { this.lo = lo; this.hi = hi;"
                    + " /*OLD:Validated.check(this);*/ } }\n");
            for (Object[] pair : values[i]) {
                SCENARIOS.add(new Case("t." + record, pair));
                SCENARIOS.add(new Case("t." + exclusive, pair));
                SCENARIOS.add(new Case("t." + finalClass, pair));
            }
        }

        // Repeated, in declaration order, after the per-field pass; unknown names on a record pass.
        scenario(sources, "t.Repeated", """
                @FieldOrder(from = "a", to = "b", message = "first")
                @FieldOrder(from = "b", to = "c", message = "second")
                @FieldOrder(from = "nope", to = "c", message = "unknown on a record passes")
                public record Repeated(int a, int b, @Max(5) int c) {
                    public Repeated { /*OLD:Validated.check(Repeated.class, a, b, c);*/ }
                }
                """,
                new Case("t.Repeated", 1, 2, 3),
                new Case("t.Repeated", 3, 2, 1),
                new Case("t.Repeated", 1, 3, 2),
                new Case("t.Repeated", 3, 2, 9));
        scenario(sources, "t.Contained", """
                @FieldOrder.List({@FieldOrder(from = "a", to = "b", message = "first"),
                                  @FieldOrder(from = "b", to = "a", message = "second")})
                public record Contained(int a, int b) {
                    public Contained { /*OLD:Validated.check(Contained.class, a, b);*/ }
                }
                """, new Case("t.Contained", 1, 2), new Case("t.Contained", 2, 1), new Case("t.Contained", 1, 1));
        scenario(sources, "t.UnknownOnClass", """
                @FieldOrder(from = "nope", to = "hi")
                public final class UnknownOnClass {
                    private final int hi;
                    public UnknownOnClass(int hi) { this.hi = hi; /*OLD:Validated.check(this);*/ }
                }
                """, new Case("t.UnknownOnClass", 1));
        scenario(sources, "t.OrderBase", """
                public class OrderBase { private final int hidden; protected OrderBase(int h) { hidden = h; } }
                """);
        scenario(sources, "t.InheritedOperand", """
                @FieldOrder(from = "hidden", to = "hi")
                public final class InheritedOperand extends OrderBase {
                    private final int hi;
                    public InheritedOperand(int h, int hi) { super(h); this.hi = hi; /*OLD:Validated.check(this);*/ }
                }
                """, new Case("t.InheritedOperand", 1, 2), new Case("t.InheritedOperand", 3, 2));
        scenario(sources, "t.StaticOperand", """
                @FieldOrder(from = "S", to = "hi")
                public final class StaticOperand {
                    private static final int S = 2;
                    private final int hi;
                    public StaticOperand(int hi) { this.hi = hi; /*OLD:Validated.check(this);*/ }
                }
                """, new Case("t.StaticOperand", 3), new Case("t.StaticOperand", 1));
    }

    private static void invariantScenarios(Map<String, String> sources) {
        scenario(sources, "t.Inv", """
                public final class Inv {
                    @NotNull private final String s;
                    private final Boolean boxed;
                    public Inv(String s, Boolean boxed) { this.s = s; this.boxed = boxed; /*OLD:Validated.check(this);*/ }
                    @AssertTrue private boolean privateHolds() { return !"private".equals(s); }
                    @AssertTrue(message = "boxed must hold") public Boolean boxedHolds() { return boxed; }
                    @AssertTrue boolean throwsRuntime() {
                        if ("runtime".equals(s)) { throw new IllegalArgumentException("boom"); }
                        return true;
                    }
                    @AssertTrue boolean throwsError() {
                        if ("error".equals(s)) { throw new AssertionError("bang"); }
                        return true;
                    }
                }
                """,
                new Case("t.Inv", "x", true),
                new Case("t.Inv", null, true),
                new Case("t.Inv", "private", true),
                new Case("t.Inv", "x", false),
                new Case("t.Inv", "x", null),
                new Case("t.Inv", "runtime", true),
                new Case("t.Inv", "error", true));
        scenario(sources, "t.BadArgs", """
                public final class BadArgs {
                    public BadArgs() { /*OLD:Validated.check(this);*/ }
                    @AssertTrue boolean holds(int a) { return a > 0; }
                }
                """, new Case("t.BadArgs"));
        scenario(sources, "t.BadReturn", """
                public final class BadReturn {
                    public BadReturn() { /*OLD:Validated.check(this);*/ }
                    @AssertTrue String holds() { return "yes"; }
                }
                """, new Case("t.BadReturn"));
        scenario(sources, "t.StaticInv", """
                public final class StaticInv {
                    public StaticInv() { /*OLD:Validated.check(this);*/ }
                    @AssertTrue static boolean holds() { return false; }
                }
                """, new Case("t.StaticInv"));
        scenario(sources, "t.RecordInv", """
                public record RecordInv(@NotNull String s) {
                    public RecordInv { /*OLD:Validated.check(RecordInv.class, s);*/ }
                    @AssertTrue public boolean holds() { return false; }
                }
                """, new Case("t.RecordInv", "a"), new Case("t.RecordInv", new Object[] {null}));
        scenario(sources, "t.InvBase", """
                public class InvBase {
                    protected InvBase() { /*OLD:Validated.check(this);*/ }
                    @AssertTrue private boolean hiddenHolds() { return value() > 0; }
                    int value() { return 1; }
                }
                """);
        scenario(sources, "t.InvSub", """
                public final class InvSub extends InvBase {
                    private final int v;
                    public InvSub(int v) { this.v = v; /*OLD:Validated.check(this);*/ }
                    @Override int value() { return v; }
                }
                """, new Case("t.InvSub", 1), new Case("t.InvSub", 0));
    }

    private static void shapeScenarios(Map<String, String> sources, Instant late) {
        // Hierarchies: the reflective check judges the runtime class, even from the base constructor.
        scenario(sources, "t.Base", """
                public class Base {
                    @NotNull private final String id;
                    public Base(String id) { this.id = id; /*OLD:Validated.check(this);*/ }
                }
                """, new Case("t.Base", "a"), new Case("t.Base", new Object[] {null}));
        scenario(sources, "t.PlainSub", """
                public class PlainSub extends Base { public PlainSub(String id) { super(id); } }
                """, new Case("t.PlainSub", "a"), new Case("t.PlainSub", new Object[] {null}));
        scenario(sources, "t.ConstrainedSub", """
                public class ConstrainedSub extends Base {
                    @NotNull private final String extra;
                    public ConstrainedSub(String id, String extra) {
                        super(id); this.extra = extra; /*OLD:Validated.check(this);*/
                    }
                }
                """, new Case("t.ConstrainedSub", "a", "b"), new Case("t.ConstrainedSub", "a", null));
        scenario(sources, "t.ZeroBase", """
                public abstract class ZeroBase {
                    @NonNegative private final int n;
                    @AssertTrue boolean ok() { return n != 3 && subOk(); }
                    abstract boolean subOk();
                    protected ZeroBase(int n) { this.n = n; /*OLD:Validated.check(this);*/ }
                }
                """);
        scenario(sources, "t.ZeroSub", """
                public final class ZeroSub extends ZeroBase {
                    @NonNegative private final int m;
                    public ZeroSub(int n, int m) { super(n); this.m = m; /*OLD:Validated.check(this);*/ }
                    @Override boolean subOk() { return m == 0; }
                }
                """, new Case("t.ZeroSub", 1, 0), new Case("t.ZeroSub", -1, 0), new Case("t.ZeroSub", 3, 0),
                new Case("t.ZeroSub", 1, -1), new Case("t.ZeroSub", 1, 1));
        scenario(sources, "t.OrderInBase", """
                @FieldOrder(from = "a", to = "b")
                public class OrderInBase {
                    private final int a; private final int b;
                    public OrderInBase(int a, int b) { this.a = a; this.b = b; /*OLD:Validated.check(this);*/ }
                }
                """, new Case("t.OrderInBase", 2, 1));
        scenario(sources, "t.OrderInBaseSub", """
                public final class OrderInBaseSub extends OrderInBase {
                    public OrderInBaseSub(int a, int b) { super(a, b); }
                }
                """, new Case("t.OrderInBaseSub", 2, 1));

        // A lone array component is passed as the whole varargs array on the reflective path.
        scenario(sources, "t.Pair", """
                public record Pair(@NotEmpty String[] names, @Min(1) int n) {
                    public Pair { /*OLD:Validated.check(Pair.class, names, n);*/ }
                }
                """, new Case("t.Pair", new String[0], 1), new Case("t.Pair", null, 1), new Case("t.Pair", new String[] {"a"}, 0));

        // Secondary record constructors rely on the canonical one.
        scenario(sources, "t.Secondary", """
                public record Secondary(@NotBlank String a, @Min(0) int b) {
                    public Secondary { /*OLD:Validated.check(Secondary.class, a, b);*/ }
                    public Secondary(String a) { this(a, 0); }
                    public Secondary(int x, String y) { this(y, x); }
                }
                """,
                new Case("t.Secondary", "x", 1),
                new Case("t.Secondary", " ", 1),
                new Case("t.Secondary", "x"),
                new Case("t.Secondary", 1, "x"),
                new Case("t.Secondary", -1, "x"));

        // Explicit canonical constructor; the check sees the arguments, before any normalising.
        scenario(sources, "t.Canonical", """
                public record Canonical(@NotBlank String a, @Length(2) String b) {
                    public Canonical(String a, String b) {
                        /*OLD:Validated.check(Canonical.class, a, b);*/
                        this.a = a; this.b = b == null ? null : b.trim();
                    }
                }
                """, new Case("t.Canonical", "x", "yy"), new Case("t.Canonical", "x", " yy "), new Case("t.Canonical", " ", "yy"));
        scenario(sources, "t.Normalising", """
                public record Normalising(@Length(2) String b) {
                    public Normalising { /*OLD:Validated.check(Normalising.class, b);*/ b = b == null ? null : b.trim(); }
                }
                """, new Case("t.Normalising", " yy "), new Case("t.Normalising", "yy"));

        // Class shapes: several constructors, delegation, shadowing, early return, initialisers.
        scenario(sources, "t.Ctors", """
                public final class Ctors {
                    @NotBlank private final String a;
                    @NonNegative private int b = 7;
                    private String shadow;
                    public Ctors(String a) { this(a, -1); /*OLD:Validated.check(this);*/ }
                    public Ctors(String a, int b) { this.a = a; this.b = b; /*OLD:Validated.check(this);*/ }
                    public Ctors(String a, String shadow) {
                        this.a = a; this.shadow = shadow;
                        String b = "local shadows the field";
                        if (shadow == null) { return; }
                        /*OLD:Validated.check(this);*/
                    }
                }
                """,
                new Case("t.Ctors", "x"),
                new Case("t.Ctors", "x", 1),
                new Case("t.Ctors", " ", 1),
                new Case("t.Ctors", "x", -1),
                new Case("t.Ctors", " ", "y"),
                new Case("t.Ctors", " ", (Object) null));
        scenario(sources, "t.Holder", """
                public final class Holder {
                    public record Nested<T>(@NotNull T v) { public Nested { /*OLD:Validated.check(Nested.class, v);*/ } }
                    public static final class Static { @NotNull private final Object v;
                        public Static(Object v) { this.v = v; /*OLD:Validated.check(this);*/ } }
                    public final class Inner { @NotNull private final Object v;
                        Inner(Object v) { this.v = v; /*OLD:Validated.check(this);*/ } }
                    static void inner(Object v) { new Holder().new Inner(v); }
                    private static final int MAX = 2;
                    private static final String WORD = "[a-z]+";
                    public record Constants(@Length(MAX) @Pattern(WORD) String s) {
                        public Constants { /*OLD:Validated.check(Constants.class, s);*/ }
                    }
                }
                """,
                new Case("t.Holder$Nested", "a"),
                new Case("t.Holder$Nested", new Object[] {null}),
                new Case("t.Holder$Static", new Object[] {null}),
                new Case("t.Holder#inner", new Object[] {null}),
                new Case("t.Holder#inner", "a"),
                new Case("t.Holder$Constants", "abc"),
                new Case("t.Holder$Constants", "A1"),
                new Case("t.Holder$Constants", "ab"));
        scenario(sources, "t.Kind", """
                public enum Kind {
                    ONE("a");
                    @NotBlank private final String label;
                    Kind(String label) { this.label = label; /*OLD:Validated.check(this);*/ }
                    static void touch() { values(); }
                }
                """, new Case("t.Kind#touch"));
        scenario(sources, "t.BodyKind", """
                public enum BodyKind {
                    ONE("a") { @Override int n() { return 1; } };
                    @NotBlank private final String label;
                    BodyKind(String label) { this.label = label; /*OLD:Validated.check(this);*/ }
                    abstract int n();
                    static void touch() { values(); }
                }
                """, new Case("t.BodyKind#touch"));
        scenario(sources, "t.Ordered", """
                @FieldOrder(from = "a", to = "b")
                public record Ordered<T extends Comparable<T>>(@NotNull T a, T b) {
                    public Ordered { /*OLD:Validated.check(Ordered.class, a, b);*/ }
                }
                """, new Case("t.Ordered", 1, 2), new Case("t.Ordered", 2, 1), new Case("t.Ordered", null, 1), new Case("t.Ordered", 1, null));

        // A bad annotation argument fails when a value first needs it, not at compile time.
        scenario(sources, "t.BadArgsAtRuntime", """
                public record BadArgsAtRuntime(@Pattern("(") String s, @Before("not an instant") Instant t) {
                    public BadArgsAtRuntime { /*OLD:Validated.check(BadArgsAtRuntime.class, s, t);*/ }
                }
                """,
                new Case("t.BadArgsAtRuntime", null, null),
                new Case("t.BadArgsAtRuntime", "a", null),
                new Case("t.BadArgsAtRuntime", null, late));
    }

    private static void assertAgree(List<Case> cases) throws Exception {
        List<String> disagreements = new ArrayList<>();
        for (Case c : cases) {
            Outcome expected = ValidationFixtures.run(reflective, c.target(), c.args());
            Outcome actual = ValidationFixtures.run(generated, c.target(), c.args());
            if (!expected.equals(actual)) {
                disagreements.add(c + "\n  reflective: " + expected + "\n  generated:  " + actual);
            }
        }
        assertThat(disagreements).as("%d cases", cases.size()).isEmpty();
    }

    @Test
    @DisplayName("every constraint on every kind of value on a record, a final class and a non-final class")
    void everyConstraintAgrees() throws Exception {
        assertThat(MATRIX).hasSizeGreaterThan(5_000);
        assertAgree(MATRIX);
    }

    @Test
    @DisplayName("the matrix exercises both accepted and refused values, for every constraint")
    void matrixIsNotVacuous() throws Exception {
        long refused = 0;
        Set<String> messages = new java.util.TreeSet<>();
        for (Case c : MATRIX) {
            Outcome outcome = ValidationFixtures.run(generated, c.target(), c.args());
            if (!outcome.equals(Outcome.OK)) {
                refused++;
                messages.add(outcome.message().replaceAll("^\\S+ ", ""));
            }
        }
        assertThat(refused).isGreaterThan(500);
        assertThat(messages).contains(
                "must not be null", "must not be blank", "must not be negative", "must match [a-z]+",
                "is not lower case", "must not be empty", "must be >= 0.0", "must be > 0.0", "must be <= 5.0",
                "must be < 5.5", "must be in [0.0, 5.0]", "must be in (0.0, 5.0)",
                "must be in [-Infinity, 5.0]", "length must be between 0 and 3", "length must be between 1 and 3",
                "size must be between 0 and 2", "size must be between 1 and 2",
                "must be before " + LIMIT, "must be after " + LIMIT);
    }

    @Test
    @DisplayName("which violation wins, @FieldOrder, @AssertTrue, hierarchies and every constructor shape")
    void scenariosAgree() throws Exception {
        assertThat(SCENARIOS).hasSizeGreaterThan(100);
        assertAgree(SCENARIOS);
    }

    @Test
    @DisplayName("a field carrying only @Min, @Max, @Size and the like stays unenforced on a class, as before")
    void ungatedClassFieldsStayUnenforced() throws Exception {
        assertThat(ValidationFixtures.run(generated, "t.Gate", 7, 9, List.of("a", "b"))).isEqualTo(Outcome.OK);
        assertThat(ValidationFixtures.run(generated, "t.Gate", 1, 0, List.of()).message())
                .isEqualTo("gated must be >= 5.0");
    }
}
