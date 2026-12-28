// SPDX-License-Identifier: Apache-2.0
package ai.metaagentic.validation.processor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.List;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.StandardLocation;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@DisplayName("ValidationEnforcementProcessor — injects Validated.check / fails closed")
class ValidationEnforcementProcessorTest {

    @TempDir
    Path out;

    /** Compiles one in-memory source through the injecting processor into {@code out}. */
    private boolean compile(String fqn, String code, DiagnosticCollector<JavaFileObject> diagnostics)
            throws Exception {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        StandardJavaFileManager fileManager = compiler.getStandardFileManager(null, null, null);
        fileManager.setLocation(StandardLocation.CLASS_OUTPUT, List.of(out.toFile()));
        JavaFileObject source = new SimpleJavaFileObject(
                URI.create("string:///" + fqn.replace('.', '/') + ".java"), JavaFileObject.Kind.SOURCE) {
            @Override
            public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                return code;
            }
        };
        JavaCompiler.CompilationTask task = compiler.getTask(
                null, fileManager, diagnostics,
                List.of("-classpath", System.getProperty("java.class.path")),
                null, List.of(source));
        task.setProcessors(List.of(new ValidationEnforcementProcessor()));
        boolean ok = task.call();
        fileManager.close();
        return ok;
    }

    private Object construct(String fqn, Class<?>[] paramTypes, Object... args) throws Exception {
        try (URLClassLoader loader =
                new URLClassLoader(new URL[] {out.toUri().toURL()}, getClass().getClassLoader())) {
            Class<?> type = Class.forName(fqn, true, loader);
            Constructor<?> constructor = type.getDeclaredConstructor(paramTypes);
            constructor.setAccessible(true);
            try {
                return constructor.newInstance(args);
            } catch (InvocationTargetException ex) {
                throw (Exception) ex.getCause();
            }
        }
    }

    @Test
    @DisplayName("a record with a compact constructor gets Validated.check injected")
    void injectsIntoRecord() throws Exception {
        boolean ok = compile("t.R", """
                package t;
                import ai.metaagentic.validation.NotBlank;
                public record R(@NotBlank String name) { public R {} }
                """, null);
        assertThat(ok).as("record compiles").isTrue();

        assertThatCode(() -> construct("t.R", new Class<?>[] {String.class}, "valid"))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> construct("t.R", new Class<?>[] {String.class}, "  "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("name");
    }

    @Test
    @DisplayName("an ordinary class gets Validated.check injected")
    void injectsIntoClass() throws Exception {
        boolean ok = compile("t.Bean", """
                package t;
                import ai.metaagentic.validation.NonNegative;
                public final class Bean {
                    @NonNegative private final long qty;
                    public Bean(long qty) { this.qty = qty; }
                    public long qty() { return qty; }
                }
                """, null);
        assertThat(ok).as("class compiles").isTrue();

        assertThatCode(() -> construct("t.Bean", new Class<?>[] {long.class}, 0L))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> construct("t.Bean", new Class<?>[] {long.class}, -1L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("qty");
    }

    @Test
    @DisplayName("a @FieldOrder-only record (no field constraint) still gets Validated.check injected")
    void injectsForFieldOrderOnlyRecord() throws Exception {
        boolean ok = compile("t.Rng", """
                package t;
                import ai.metaagentic.validation.FieldOrder;
                @FieldOrder(from = "min", to = "max")
                public record Rng(int min, int max) { public Rng {} }
                """, null);
        assertThat(ok).as("record compiles").isTrue();

        assertThatCode(() -> construct("t.Rng", new Class<?>[] {int.class, int.class}, 1, 5))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> construct("t.Rng", new Class<?>[] {int.class, int.class}, 5, 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("min must be <= max");
    }

    @Test
    @DisplayName("a record with constraints but NO constructor fails the build with guidance")
    void recordWithoutConstructorFailsClosed() throws Exception {
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        boolean ok = compile("t.Bad", """
                package t;
                import ai.metaagentic.validation.NotBlank;
                public record Bad(@NotBlank String name) { }
                """, diagnostics);

        assertThat(ok).as("compilation fails closed").isFalse();
        assertThat(diagnostics.getDiagnostics())
                .anySatisfy(d -> {
                    assertThat(d.getKind()).isEqualTo(Diagnostic.Kind.ERROR);
                    assertThat(d.getMessage(null)).contains("compact constructor");
                });
    }

    @Test
    @DisplayName("a record's secondary constructor accepts a value the canonical one accepts")
    void secondaryConstructorConstructs() throws Exception {
        assertThat(compile("t.Two", TWO_CONSTRUCTORS, null)).isTrue();

        assertThatCode(() -> construct("t.Two", new Class<?>[] {String.class}, "valid"))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("a record's secondary constructor refuses what the canonical one refuses")
    void secondaryConstructorIsStillChecked() throws Exception {
        assertThat(compile("t.Two", TWO_CONSTRUCTORS, null)).isTrue();

        assertThatThrownBy(() -> construct("t.Two", new Class<?>[] {String.class}, " "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("name must not be blank");
    }

    @Test
    @DisplayName("a record with only a secondary constructor fails the build: nothing would check it")
    void onlySecondaryConstructorFailsClosed() throws Exception {
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        boolean ok = compile("t.Half", """
                package t;
                import ai.metaagentic.validation.NotBlank;
                public record Half(@NotBlank String name, int count) {
                    public Half(String name) { this(name, 0); }
                }
                """, diagnostics);

        assertThat(ok).isFalse();
        assertThat(diagnostics.getDiagnostics()).anySatisfy(
                d -> assertThat(d.getMessage(null)).contains("compact constructor"));
    }

    private static final String TWO_CONSTRUCTORS = """
            package t;
            import ai.metaagentic.validation.NotBlank;
            public record Two(@NotBlank String name, int count) {
                public Two {}
                public Two(String name) { this(name, 0); }
            }
            """;
}
