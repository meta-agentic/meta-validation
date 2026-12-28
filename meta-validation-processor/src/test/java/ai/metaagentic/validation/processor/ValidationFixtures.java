// SPDX-License-Identifier: Apache-2.0
package ai.metaagentic.validation.processor;

import static org.assertj.core.api.Assertions.assertThat;

import ai.metaagentic.validation.Validated;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.StandardLocation;
import javax.tools.ToolProvider;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * Compiles validation fixtures in the two ways the tests compare, and runs and inspects the result.
 *
 * <p>A fixture marks where a reflective call belongs as
 * {@code /*OLD:Validated.check(this);*}{@code /}. The <b>generated</b> build drops the marker and runs
 * the processor. The <b>reflective</b> build turns the marker into that very statement and runs no
 * processor, so it is the reference.</p>
 */
final class ValidationFixtures {

    private static final Pattern MARKER = Pattern.compile("/\\*OLD:(.*?)\\*/");

    private ValidationFixtures() {
    }

    /** What one construction did: nothing thrown, or the exception with its message and causes. */
    record Outcome(String type, String message, List<String> causes) {
        static final Outcome OK = new Outcome("ok", "", List.of());

        static Outcome of(Throwable thrown) {
            List<String> causes = new ArrayList<>();
            for (Throwable c = thrown.getCause(); c != null; c = c.getCause()) {
                causes.add(c.getClass().getName());
            }
            return new Outcome(thrown.getClass().getName(), normalise(thrown.getMessage()), causes);
        }

        /** A ClassCastException names the loader's identity hash, which differs between the builds. */
        private static String normalise(String message) {
            return message == null ? null : message.replaceAll("@[0-9a-f]+", "@loader");
        }
    }

    /** Compile output plus any compiler output, for failure messages and diagnostics. */
    record Build(Path classes, boolean ok, String log, DiagnosticCollector<JavaFileObject> diagnostics) {
    }

    static Build generated(Map<String, String> sources, Path dir) throws IOException {
        Map<String, String> plain = new LinkedHashMap<>();
        sources.forEach((fqn, code) -> plain.put(fqn, MARKER.matcher(code).replaceAll("")));
        return compile(plain, dir, true);
    }

    static Build reflective(Map<String, String> sources, Path dir) throws IOException {
        Map<String, String> plain = new LinkedHashMap<>();
        sources.forEach((fqn, code) -> plain.put(fqn, MARKER.matcher(code)
                .replaceAll(result -> Matcher.quoteReplacement(result.group(1)))));
        return compile(plain, dir, false);
    }

    private static Build compile(Map<String, String> sources, Path dir, boolean withProcessor)
            throws IOException {
        Files.createDirectories(dir);
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        StringWriter log = new StringWriter();
        try (StandardJavaFileManager files = compiler.getStandardFileManager(null, null, null)) {
            files.setLocation(StandardLocation.CLASS_OUTPUT, List.of(dir.toFile()));
            List<JavaFileObject> units = new ArrayList<>();
            sources.forEach((fqn, code) -> units.add(new SimpleJavaFileObject(
                    URI.create("string:///" + fqn.replace('.', '/') + ".java"), JavaFileObject.Kind.SOURCE) {
                @Override
                public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                    return code;
                }
            }));
            List<String> options = new ArrayList<>(List.of(
                    "-classpath", System.getProperty("java.class.path"), "-Xlint:-options"));
            if (!withProcessor) {
                options.add("-proc:none");
            }
            JavaCompiler.CompilationTask task =
                    compiler.getTask(new PrintWriter(log), files, diagnostics, options, null, units);
            if (withProcessor) {
                task.setProcessors(List.of(new ValidationEnforcementProcessor()));
            }
            return new Build(dir, task.call(), log.toString(), diagnostics);
        }
    }

    static URLClassLoader loader(Path classes) throws IOException {
        return new URLClassLoader(new URL[] {classes.toUri().toURL()},
                ValidationFixtures.class.getClassLoader());
    }

    /**
     * A loader whose {@link Validated} has lost both reflective {@code check} methods, so a
     * construction that reaches either dies with {@link NoSuchMethodError}.
     */
    static ClassLoader reflectionTrap(Path classes) throws IOException {
        ClassNode stripped = parse(Validated.class);
        stripped.methods.removeIf(method -> method.name.equals("check"));
        ClassWriter writer = new ClassWriter(0);
        stripped.accept(writer);
        byte[] trapped = writer.toByteArray();
        String validated = Validated.class.getName();
        return new URLClassLoader(new URL[] {classes.toUri().toURL()},
                ValidationFixtures.class.getClassLoader()) {
            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (!name.equals(validated) && !name.startsWith(validated + "$")) {
                    return super.loadClass(name, resolve);
                }
                // Nested types follow Validated into this loader, or their private access breaks.
                synchronized (getClassLoadingLock(name)) {
                    Class<?> loaded = findLoadedClass(name);
                    if (loaded != null) {
                        return loaded;
                    }
                    byte[] bytes = name.equals(validated) ? trapped : parentBytes(name);
                    return defineClass(name, bytes, 0, bytes.length);
                }
            }

            private byte[] parentBytes(String name) throws ClassNotFoundException {
                try (InputStream in = getParent().getResourceAsStream(name.replace('.', '/') + ".class")) {
                    if (in == null) {
                        throw new ClassNotFoundException(name);
                    }
                    return in.readAllBytes();
                } catch (IOException ex) {
                    throw new ClassNotFoundException(name, ex);
                }
            }
        };
    }

    /**
     * Runs a constructor chosen by arity, or the static method named after {@code #}.
     *
     * @return what the call did
     */
    static Outcome run(ClassLoader loader, String target, Object... args) throws Exception {
        int hash = target.indexOf('#');
        Class<?> type = Class.forName(hash < 0 ? target : target.substring(0, hash), true, loader);
        try {
            if (hash >= 0) {
                String name = target.substring(hash + 1);
                for (Method method : type.getDeclaredMethods()) {
                    if (method.getName().equals(name)) {
                        method.setAccessible(true);
                        method.invoke(null, args);
                        return Outcome.OK;
                    }
                }
                throw new IllegalArgumentException("no method " + target);
            }
            for (Constructor<?> constructor : type.getDeclaredConstructors()) {
                if (constructor.getParameterCount() == args.length && accepts(constructor, args)) {
                    constructor.setAccessible(true);
                    constructor.newInstance(args);
                    return Outcome.OK;
                }
            }
            throw new IllegalArgumentException("no constructor of " + target + " for " + List.of(args));
        } catch (InvocationTargetException ex) {
            return Outcome.of(ex.getCause());
        }
    }

    private static boolean accepts(Constructor<?> constructor, Object[] args) {
        Class<?>[] types = constructor.getParameterTypes();
        for (int i = 0; i < args.length; i++) {
            if (args[i] == null ? types[i].isPrimitive() : !box(types[i]).isInstance(args[i])) {
                return false;
            }
        }
        return true;
    }

    private static Class<?> box(Class<?> type) {
        return type.isPrimitive() ? java.lang.invoke.MethodType.methodType(type).wrap().returnType() : type;
    }

    /** A call found by {@link #reflectiveCalls}. */
    static String describe(MethodInsnNode call) {
        return call.owner + "." + call.name;
    }

    /**
     * The reflective calls a compiled class's constructors can reach: their own bytecode, followed
     * through every method of {@link Validated} they call.
     *
     * @return the calls, in {@code owner.method} form; empty when construction reaches no reflection
     */
    static Set<String> reflectiveCalls(Path classFile) throws IOException {
        ClassNode validated = parse(Validated.class);
        Set<String> found = new HashSet<>();
        Set<String> visited = new HashSet<>();
        Deque<MethodNode> pending = new ArrayDeque<>();
        for (MethodNode method : read(Files.readAllBytes(classFile)).methods) {
            if (method.name.equals("<init>")) {
                pending.add(method);
            }
        }
        while (!pending.isEmpty()) {
            for (AbstractInsnNode instruction : pending.poll().instructions) {
                if (!(instruction instanceof MethodInsnNode call)) {
                    continue;
                }
                if (isReflective(call.owner, call.name)) {
                    found.add(describe(call));
                }
                if (call.owner.equals(validated.name)) {
                    for (MethodNode target : validated.methods) {
                        if (target.name.equals(call.name)
                                && target.desc.equals(call.desc)
                                && visited.add(call.name + call.desc)) {
                            pending.add(target);
                        }
                    }
                }
            }
        }
        return found;
    }

    private static boolean isReflective(String owner, String name) {
        // Only constructed to report a throwing @AssertTrue, as the reflective path reports it.
        if (owner.equals("java/lang/reflect/InvocationTargetException")) {
            return false;
        }
        if (owner.startsWith("java/lang/reflect/")) {
            return true;
        }
        if (owner.equals("ai/metaagentic/validation/Validated") && name.equals("check")) {
            return true;
        }
        return owner.equals("java/lang/Class") && !name.equals("getName") && !name.equals("desiredAssertionStatus");
    }

    private static ClassNode parse(Class<?> type) throws IOException {
        try (InputStream in = type.getResourceAsStream("/" + type.getName().replace('.', '/') + ".class")) {
            assertThat(in).as("class bytes of %s", type).isNotNull();
            return read(in.readAllBytes());
        }
    }

    private static ClassNode read(byte[] bytes) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        return node;
    }
}
