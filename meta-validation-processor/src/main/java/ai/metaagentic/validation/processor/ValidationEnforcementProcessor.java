// SPDX-License-Identifier: Apache-2.0
package ai.metaagentic.validation.processor;

import com.sun.tools.javac.api.JavacTrees;
import com.sun.tools.javac.code.Flags;
import com.sun.tools.javac.processing.JavacProcessingEnvironment;
import com.sun.tools.javac.tree.JCTree;
import com.sun.tools.javac.tree.JCTree.JCBlock;
import com.sun.tools.javac.tree.JCTree.JCClassDecl;
import com.sun.tools.javac.tree.JCTree.JCExpression;
import com.sun.tools.javac.tree.JCTree.JCExpressionStatement;
import com.sun.tools.javac.tree.JCTree.JCFieldAccess;
import com.sun.tools.javac.tree.JCTree.JCMethodDecl;
import com.sun.tools.javac.tree.JCTree.JCMethodInvocation;
import com.sun.tools.javac.tree.JCTree.JCStatement;
import com.sun.tools.javac.tree.JCTree.JCVariableDecl;
import com.sun.tools.javac.tree.TreeMaker;
import com.sun.tools.javac.util.Context;
import com.sun.tools.javac.util.List;
import com.sun.tools.javac.util.ListBuffer;
import com.sun.tools.javac.util.Names;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;

/**
 * Writes the checks for meta-validation's constraint annotations into the constructors of
 * every type carrying them, so that a constructor runs plain code and reads no annotation at runtime.
 *
 * <p>The developer writes <strong>only</strong> the annotations on record components and fields. This
 * processor reads them at compile time and rewrites each constructor's AST, so constraints can never
 * be silently unenforced. A record's checks are prepended (the parameters are in scope before the
 * fields are assigned). An ordinary class's checks are appended (the fields are set by the end of the
 * body). {@link CheckGenerator} emits the calls to the {@code Validated.check*} helpers. A constructor
 * that already calls {@code check} at its top level is left alone (idempotent). So is a record's
 * constructor other than the canonical one: it has to call the canonical one, which checks.</p>
 *
 * <p>Some results depend on what only the runtime knows, or are so unusual that agreeing
 * exactly with the reflective check matters more than speed. For these the processor injects the
 * reflective call, {@code Validated.check(Type.class, p1, p2, ...)} or {@code Validated.check(this)}, and the
 * compiler prints a note naming the type and the reason:</p>
 * <ul>
 *   <li>an instance of a subclass of a non-final class: the reflective check judges the runtime class,
 *       including subclass fields that are not yet assigned, and a non-final class guards its generated
 *       checks with {@code getClass() != Type.class} to keep that; an abstract class is always in this
 *       case;</li>
 *   <li>a class inheriting a constrained field or an {@code @AssertTrue} method, which may be private;</li>
 *   <li>a class whose {@code @FieldOrder} names a static, inherited or unknown field, or with a static
 *       or badly declared {@code @AssertTrue} method;</li>
 *   <li>a record declaring an {@code @AssertTrue} method, which the call refuses;</li>
 *   <li>a record whose only component is an array of references, which the call receives as its whole
 *       varargs array.</li>
 * </ul>
 *
 * <p>Lombok-style mutation via the internal {@code com.sun.tools.javac.*} APIs —
 * only valid on javac; consumers must open {@code jdk.compiler} with the matching
 * {@code --add-exports}.</p>
 */
public class ValidationEnforcementProcessor extends AbstractProcessor {

    private static final Set<String> CONSTRAINTS = Set.of(
            "ai.metaagentic.validation.NotNull",
            "ai.metaagentic.validation.NotBlank",
            "ai.metaagentic.validation.Pattern",
            "ai.metaagentic.validation.NonNegative",
            "ai.metaagentic.validation.NotEmpty",
            "ai.metaagentic.validation.Min",
            "ai.metaagentic.validation.Max",
            "ai.metaagentic.validation.MinMax",
            "ai.metaagentic.validation.Length",
            "ai.metaagentic.validation.Size",
            "ai.metaagentic.validation.Before",
            "ai.metaagentic.validation.After",
            "ai.metaagentic.validation.FieldOrder",
            "ai.metaagentic.validation.FieldOrder.List",
            "ai.metaagentic.validation.AssertTrue");

    private TreeMaker maker;
    private Names names;
    private JavacTrees trees;
    private CheckGenerator generator;
    private final Set<TypeElement> done = new HashSet<>();

    @Override
    public Set<String> getSupportedAnnotationTypes() {
        return CONSTRAINTS;
    }

    @Override
    public SourceVersion getSupportedSourceVersion() {
        return SourceVersion.latestSupported();
    }

    @Override
    public synchronized void init(ProcessingEnvironment processingEnv) {
        super.init(processingEnv);
        Context context = ((JavacProcessingEnvironment) processingEnv).getContext();
        this.maker = TreeMaker.instance(context);
        this.names = Names.instance(context);
        this.trees = JavacTrees.instance(processingEnv);
        this.generator = new CheckGenerator(maker, names, processingEnv.getElementUtils());
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
        if (roundEnv.processingOver()) {
            return false;
        }
        Set<TypeElement> constrainedTypes = new LinkedHashSet<>();
        for (TypeElement annotation : annotations) {
            for (Element element : roundEnv.getElementsAnnotatedWith(annotation)) {
                TypeElement type = switch (element.getKind()) {
                    // Field / component constraints, and @AssertTrue methods, live on the enclosing type.
                    case FIELD, RECORD_COMPONENT, METHOD -> enclosingType(element);
                    // Type-level @FieldOrder (and its repeatable container) is already the type.
                    case CLASS, RECORD, INTERFACE, ENUM -> (TypeElement) element;
                    default -> null;
                };
                if (type != null) {
                    constrainedTypes.add(type);
                }
            }
        }
        for (TypeElement type : constrainedTypes) {
            if (done.add(type)) {
                inject(type);
            }
        }
        return false;
    }

    private void inject(TypeElement type) {
        JCClassDecl classDecl = trees.getTree(type);
        if (classDecl == null) {
            return;
        }
        boolean isRecord = (classDecl.mods.flags & Flags.RECORD) != 0L;
        String reflectiveReason = isRecord ? generator.whyRecordIsReflective(type) : generator.whyClassIsReflective(type);
        boolean injected = false;
        for (JCTree def : classDecl.defs) {
            if (!(def instanceof JCMethodDecl method)
                    || method.name != names.init
                    || method.body == null) {
                continue;
            }
            // Skip javac-generated constructors (e.g. a record's implicit canonical
            // ctor): javac regenerates them past this point, so an injected call
            // would be silently discarded — leaving the constraints unenforced.
            if ((method.mods.flags & Flags.GENERATEDCONSTR) != 0L) {
                continue;
            }
            // A record's other constructors must call the canonical one, which checks every
            // component. A check of their own would judge the wrong arguments.
            if (isRecord && (method.sym.flags_field & Flags.RECORD) == 0L) {
                continue;
            }
            injected = true;
            if (alreadyChecks(method.body)) {
                continue;
            }
            maker.at(method.pos);
            if (isRecord) {
                method.body.stats = reflectiveReason == null
                        ? method.body.stats.prependList(generator.recordChecks(type, method))
                        : method.body.stats.prepend(recordCheck(classDecl, method));
            } else {
                method.body.stats = method.body.stats.appendList(
                        reflectiveReason == null
                                ? generator.classChecks(type, classDecl)
                                : List.of(generator.reflectiveClassCheck()));
            }
        }
        if (reflectiveReason == null && !isRecord && !type.getModifiers().contains(Modifier.FINAL)) {
            reflectiveReason = "an instance of a subclass depends on the runtime class";
        }
        if (reflectiveReason != null && injected) {
            processingEnv.getMessager().printMessage(
                    Diagnostic.Kind.NOTE,
                    "Validation of '" + type.getSimpleName() + "' can use reflection: " + reflectiveReason,
                    type);
        }
        // A record without a canonical constructor in the source has no injection point (javac's canonical
        // constructor is generated past the reach of a normal processor) — and no
        // way to enforce its constraints. Fail the build with clear guidance.
        if (isRecord && !injected) {
            processingEnv.getMessager().printMessage(
                    Diagnostic.Kind.ERROR,
                    "Record '" + type.getSimpleName() + "' has validation annotations but no "
                    + "canonical constructor to enforce them — add a compact constructor 'public "
                    + type.getSimpleName() + " {}' so Validated.check(...) is injected.",
                    type);
        }
    }

    /** {@code Validated.check(Type.class, p1, p2, ...)} for a record's components. */
    private JCStatement recordCheck(JCClassDecl classDecl, JCMethodDecl constructor) {
        ListBuffer<JCExpression> args = new ListBuffer<>();
        args.append(maker.Select(maker.Ident(classDecl.name), names._class));
        for (JCVariableDecl param : constructor.params) {
            args.append(maker.Ident(param.name));
        }
        return maker.Exec(maker.Apply(List.nil(), checkSelect(), args.toList()));
    }

    private JCExpression checkSelect() {
        return maker.Select(generator.validated(), names.fromString("check"));
    }

    private boolean alreadyChecks(JCBlock body) {
        for (JCStatement statement : body.stats) {
            if (statement instanceof JCExpressionStatement exec
                    && exec.expr instanceof JCMethodInvocation invocation
                    && invocation.meth instanceof JCFieldAccess access
                    && access.name.contentEquals("check")) {
                return true;
            }
        }
        return false;
    }

    private static TypeElement enclosingType(Element element) {
        Element current = element.getEnclosingElement();
        while (current != null && !(current instanceof TypeElement)) {
            current = current.getEnclosingElement();
        }
        return (TypeElement) current;
    }
}
