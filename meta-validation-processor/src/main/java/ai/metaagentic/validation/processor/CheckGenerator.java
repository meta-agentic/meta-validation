// SPDX-License-Identifier: Apache-2.0
package ai.metaagentic.validation.processor;

import com.sun.tools.javac.code.Flags;
import com.sun.tools.javac.code.TypeTag;
import com.sun.tools.javac.tree.JCTree;
import com.sun.tools.javac.tree.JCTree.JCClassDecl;
import com.sun.tools.javac.tree.JCTree.JCExpression;
import com.sun.tools.javac.tree.JCTree.JCMethodDecl;
import com.sun.tools.javac.tree.JCTree.JCStatement;
import com.sun.tools.javac.tree.TreeMaker;
import com.sun.tools.javac.util.List;
import com.sun.tools.javac.util.ListBuffer;
import com.sun.tools.javac.util.Name;
import com.sun.tools.javac.util.Names;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;

/**
 * Builds the statements that enforce a type's constraints, from its annotations as the compiler sees
 * them. The statements call the {@code Validated.check*} helpers, which hold the conditions and the
 * messages, so the trees stay small.
 *
 * <p>The reflective path is the specification. The per-field pass here has the order of
 * {@code Validated.FIELD_CONSTRAINTS}, then {@code @FieldOrder}, then {@code @AssertTrue}. A primitive
 * skips what no primitive can violate, and passes a numeric value without boxing it.</p>
 */
final class CheckGenerator {

    private static final String PACKAGE = "ai.metaagentic.validation.";
    private static final String FIELD_ORDER = PACKAGE + "FieldOrder";
    private static final String FIELD_ORDER_LIST = FIELD_ORDER + ".List";
    private static final String ASSERT_TRUE = PACKAGE + "AssertTrue";

    /** The four constraints that make {@code Validated.check(Object)} look at a field at all. */
    private static final java.util.List<String> CLASS_GATE = java.util.List.of(
            PACKAGE + "NotNull", PACKAGE + "NotBlank", PACKAGE + "NonNegative", PACKAGE + "Pattern");

    private final TreeMaker maker;
    private final Names names;
    private final Elements elements;

    CheckGenerator(TreeMaker maker, Names names, Elements elements) {
        this.maker = maker;
        this.names = names;
        this.elements = elements;
    }

    // ── Which types keep the reflective call ────────────────────────────────────

    /**
     * @return why the record's canonical constructor keeps the reflective call, or {@code null}
     */
    String whyRecordIsReflective(TypeElement type) {
        for (ExecutableElement method : ElementFilter.methodsIn(type.getEnclosedElements())) {
            if (annotation(method, ASSERT_TRUE) != null) {
                return "a record refuses @AssertTrue when constructed";
            }
        }
        java.util.List<? extends RecordComponentElement> components = type.getRecordComponents();
        if (components.size() == 1 && isReferenceArray(components.get(0).asType())) {
            return "its only component is an array of references, passed as the varargs array";
        }
        return null;
    }

    private static boolean isReferenceArray(TypeMirror type) {
        return type.getKind() == TypeKind.ARRAY
                && !((ArrayType) type).getComponentType().getKind().isPrimitive();
    }

    /**
     * @return why the class keeps only the reflective call, or {@code null}
     */
    String whyClassIsReflective(TypeElement type) {
        if (type.getModifiers().contains(Modifier.ABSTRACT)) {
            return "an abstract class is only ever constructed as a subclass";
        }
        for (ExecutableElement method : ElementFilter.methodsIn(type.getEnclosedElements())) {
            if (annotation(method, ASSERT_TRUE) != null
                    && (method.getModifiers().contains(Modifier.STATIC)
                            || !method.getParameters().isEmpty()
                            || !isBoolean(method.getReturnType()))) {
                return "@AssertTrue method '" + method.getSimpleName() + "' is static or badly declared";
            }
        }
        for (AnnotationMirror order : fieldOrders(type)) {
            Map<String, Object> attributes = attributes(order);
            for (String key : java.util.List.of("from", "to")) {
                VariableInfo field = ownFields(type).get(String.valueOf(attributes.get(key)));
                if (field == null || field.isStatic) {
                    return "@FieldOrder names '" + attributes.get(key) + "', not an instance field of this class";
                }
            }
        }
        TypeMirror superclass = type.getSuperclass();
        while (superclass instanceof DeclaredType declared
                && declared.asElement() instanceof TypeElement ancestor) {
            for (Element member : ancestor.getEnclosedElements()) {
                if (member.getKind() == ElementKind.METHOD && annotation(member, ASSERT_TRUE) != null) {
                    return "it inherits @AssertTrue method '" + member.getSimpleName() + "'";
                }
                if (member.getKind() == ElementKind.FIELD
                        && !member.getModifiers().contains(Modifier.STATIC)
                        && isGated(member)) {
                    return "it inherits constrained field '" + member.getSimpleName() + "'";
                }
            }
            superclass = ancestor.getSuperclass();
        }
        return null;
    }

    private static boolean isBoolean(TypeMirror type) {
        return type.getKind() == TypeKind.BOOLEAN
                || (type instanceof DeclaredType declared
                        && declared.asElement() instanceof TypeElement element
                        && element.getQualifiedName().contentEquals("java.lang.Boolean"));
    }

    private boolean isGated(Element field) {
        for (String gate : CLASS_GATE) {
            if (annotation(field, gate) != null) {
                return true;
            }
        }
        return false;
    }

    // ── Statements for a record ─────────────────────────────────────────────────

    /** The checks for a record's canonical constructor, whose parameters are its components. */
    List<JCStatement> recordChecks(TypeElement type, JCMethodDecl constructor) {
        ListBuffer<JCStatement> out = new ListBuffer<>();
        java.util.List<? extends RecordComponentElement> components = type.getRecordComponents();
        Map<String, VariableInfo> variables = new LinkedHashMap<>();
        int index = 0;
        for (RecordComponentElement component : components) {
            String name = component.getSimpleName().toString();
            Name parameter = constructor.params.get(index++).name;
            VariableInfo variable = new VariableInfo(() -> maker.Ident(parameter), component.asType().getKind(), false);
            variables.put(name, variable);
            fieldChecks(out, component, name, variable);
        }
        for (AnnotationMirror order : fieldOrders(type)) {
            Map<String, Object> attributes = attributes(order);
            VariableInfo from = variables.get(String.valueOf(attributes.get("from")));
            VariableInfo to = variables.get(String.valueOf(attributes.get("to")));
            // The reflective path reads an unknown name as null, which passes.
            if (from != null && to != null) {
                out.append(fieldOrderCheck(attributes, from, to));
            }
        }
        return out.toList();
    }

    // ── Statements for an ordinary class ────────────────────────────────────────

    /** The checks for the end of an ordinary class's constructor. */
    List<JCStatement> classChecks(TypeElement type, JCClassDecl classDecl) {
        ListBuffer<JCStatement> out = new ListBuffer<>();
        Map<String, VariableInfo> fields = ownFields(type);
        for (VariableElementAndInfo field : ownFieldList(type)) {
            if (!field.info.isStatic && isGated(field.element)) {
                fieldChecks(out, field.element, field.element.getSimpleName().toString(), field.info);
            }
        }
        for (AnnotationMirror order : fieldOrders(type)) {
            Map<String, Object> attributes = attributes(order);
            out.append(fieldOrderCheck(attributes,
                    fields.get(String.valueOf(attributes.get("from"))),
                    fields.get(String.valueOf(attributes.get("to")))));
        }
        for (ExecutableElement method : ElementFilter.methodsIn(type.getEnclosedElements())) {
            AnnotationMirror invariant = annotation(method, ASSERT_TRUE);
            if (invariant != null) {
                invariantCheck(out, method, attributes(invariant));
            }
        }
        if (type.getModifiers().contains(Modifier.FINAL)) {
            return out.toList();
        }
        // if (this.getClass() != Type.class) Validated.check(this); else { ...generated... }
        JCExpression runtimeClass = maker.Apply(List.nil(), maker.Select(self(), names.fromString("getClass")), List.nil());
        JCExpression thisType = maker.Select(maker.Ident(classDecl.name), names._class);
        return List.of(maker.If(
                maker.Binary(JCTree.Tag.NE, runtimeClass, thisType),
                reflectiveClassCheck(),
                maker.Block(0L, out.toList())));
    }

    /** {@code Validated.check(this)}. */
    JCStatement reflectiveClassCheck() {
        return maker.Exec(maker.Apply(List.nil(),
                maker.Select(validated(), names.fromString("check")), List.of(self())));
    }

    private record VariableElementAndInfo(Element element, VariableInfo info) {
    }

    private java.util.List<VariableElementAndInfo> ownFieldList(TypeElement type) {
        java.util.List<VariableElementAndInfo> fields = new ArrayList<>();
        for (Element field : ElementFilter.fieldsIn(type.getEnclosedElements())) {
            Name name = names.fromString(field.getSimpleName().toString());
            // Selected from this, so a constructor parameter or local of the same name cannot shadow it.
            fields.add(new VariableElementAndInfo(field, new VariableInfo(
                    () -> maker.Select(self(), name),
                    field.asType().getKind(),
                    field.getModifiers().contains(Modifier.STATIC))));
        }
        return fields;
    }

    private Map<String, VariableInfo> ownFields(TypeElement type) {
        Map<String, VariableInfo> fields = new LinkedHashMap<>();
        for (VariableElementAndInfo field : ownFieldList(type)) {
            fields.put(field.element.getSimpleName().toString(), field.info);
        }
        return fields;
    }

    // ── The per-field pass ──────────────────────────────────────────────────────

    /** How generated code reads a value, and what the compiler knows of its type. */
    private record VariableInfo(Supplier<JCExpression> read, TypeKind kind, boolean isStatic) {
        boolean isPrimitive() {
            return kind.isPrimitive();
        }

        /** A boolean or char boxes to something other than a Number, so no numeric limit applies. */
        boolean canBeNumber() {
            return !isPrimitive() || (kind != TypeKind.BOOLEAN && kind != TypeKind.CHAR);
        }
    }

    private void fieldChecks(ListBuffer<JCStatement> out, Element element, String name, VariableInfo value) {
        if (!value.isPrimitive()) {
            check(out, element, "NotNull", "checkNotNull", name, value);
            check(out, element, "NotBlank", "checkNotBlank", name, value);
        }
        if (value.canBeNumber()) {
            check(out, element, "NonNegative", "checkNonNegative", name, value);
        }
        check(out, element, "Pattern", "checkPattern", name, value, "value", "message");
        if (!value.isPrimitive()) {
            check(out, element, "NotEmpty", "checkNotEmpty", name, value);
        }
        if (value.canBeNumber()) {
            check(out, element, "Min", "checkMin", name, value, "value", "inclusive");
            check(out, element, "Max", "checkMax", name, value, "value", "inclusive");
            check(out, element, "MinMax", "checkMinMax", name, value, "min", "max", "minInclusive", "maxInclusive");
        }
        if (!value.isPrimitive()) {
            check(out, element, "Length", "checkLength", name, value, "value", "min");
            check(out, element, "Size", "checkSize", name, value, "value", "min");
            check(out, element, "Before", "checkBefore", name, value, "value");
            check(out, element, "After", "checkAfter", name, value, "value");
        }
    }

    private void check(ListBuffer<JCStatement> out, Element element, String annotationName, String helper,
            String name, VariableInfo value, String... attributeNames) {
        AnnotationMirror annotation = annotation(element, PACKAGE + annotationName);
        if (annotation == null) {
            return;
        }
        ListBuffer<JCExpression> args = new ListBuffer<>();
        args.append(maker.Literal(name));
        args.append(value.read().get());
        Map<String, Object> attributes = attributes(annotation);
        for (String attribute : attributeNames) {
            args.append(maker.Literal(attributes.get(attribute)));
        }
        out.append(call(helper, args.toList()));
    }

    // ── @FieldOrder ─────────────────────────────────────────────────────────────

    private JCStatement fieldOrderCheck(Map<String, Object> attributes, VariableInfo from, VariableInfo to) {
        String helper = "checkFieldOrder";
        if (from.kind() == to.kind()) {
            helper = switch (from.kind()) {
                case BYTE, SHORT, INT, LONG, CHAR -> "checkFieldOrderLong";
                case FLOAT, DOUBLE -> "checkFieldOrderDouble";
                default -> helper;
            };
        }
        return call(helper, List.of(
                maker.Literal(attributes.get("from")),
                maker.Literal(attributes.get("to")),
                from.read().get(),
                to.read().get(),
                maker.Literal(attributes.get("inclusive")),
                maker.Literal(attributes.get("message"))));
    }

    private java.util.List<AnnotationMirror> fieldOrders(TypeElement type) {
        java.util.List<AnnotationMirror> orders = new ArrayList<>();
        for (AnnotationMirror mirror : type.getAnnotationMirrors()) {
            String name = qualifiedName(mirror);
            if (name.equals(FIELD_ORDER)) {
                orders.add(mirror);
            } else if (name.equals(FIELD_ORDER_LIST)
                    && attributes(mirror).get("value") instanceof java.util.List<?> contained) {
                for (Object item : contained) {
                    if (item instanceof AnnotationValue value && value.getValue() instanceof AnnotationMirror order) {
                        orders.add(order);
                    }
                }
            }
        }
        return orders;
    }

    // ── @AssertTrue ─────────────────────────────────────────────────────────────

    /**
     * <pre>{@code
     * { boolean $holds;
     *   try { $holds = this.m(); } catch (Throwable $thrown) { throw Validated.invariantThrew("m", this, $thrown); }
     *   Validated.checkInvariant($holds, "m", message); }
     * }</pre>
     * Reflection reports whatever the method throws as a failure to invoke it, and so does this.
     */
    private void invariantCheck(ListBuffer<JCStatement> out, ExecutableElement method, Map<String, Object> attributes) {
        String methodName = method.getSimpleName().toString();
        Name holds = names.fromString("$validationHolds");
        Name thrown = names.fromString("$validationThrown");

        JCExpression result = maker.Apply(List.nil(), maker.Select(self(), names.fromString(methodName)), List.nil());
        if (method.getReturnType().getKind() != TypeKind.BOOLEAN) {
            result = maker.Apply(List.nil(), helper("isTrue"), List.of(result));
        }
        JCStatement attempt = maker.Exec(maker.Assign(maker.Ident(holds), result));
        JCTree.JCVariableDecl caught = maker.VarDef(
                maker.Modifiers(Flags.FINAL | Flags.PARAMETER), thrown, dotted("java", "lang", "Throwable"), null);
        JCStatement rethrow = maker.Throw(maker.Apply(List.nil(), helper("invariantThrew"),
                List.of(maker.Literal(methodName), self(), maker.Ident(thrown))));

        out.append(maker.Block(0L, List.of(
                maker.VarDef(maker.Modifiers(0L), holds, maker.TypeIdent(TypeTag.BOOLEAN), null),
                maker.Try(maker.Block(0L, List.of(attempt)),
                        List.of(maker.Catch(caught, maker.Block(0L, List.of(rethrow)))),
                        null),
                call("checkInvariant", List.of(
                        maker.Ident(holds), maker.Literal(methodName), maker.Literal(attributes.get("message")))))));
    }

    // ── Trees and annotations ───────────────────────────────────────────────────

    private JCStatement call(String helper, List<JCExpression> args) {
        return maker.Exec(maker.Apply(List.nil(), helper(helper), args));
    }

    private JCExpression helper(String name) {
        return maker.Select(validated(), names.fromString(name));
    }

    private JCExpression self() {
        return maker.Ident(names._this);
    }

    /** The helper class, built segment by segment. Keep in step with Validated's actual package. */
    JCExpression validated() {
        return dotted("ai", "metaagentic", "validation", "Validated");
    }

    private JCExpression dotted(String... parts) {
        JCExpression expression = maker.Ident(names.fromString(parts[0]));
        for (int i = 1; i < parts.length; i++) {
            expression = maker.Select(expression, names.fromString(parts[i]));
        }
        return expression;
    }

    private static AnnotationMirror annotation(Element element, String qualifiedName) {
        for (AnnotationMirror mirror : element.getAnnotationMirrors()) {
            if (qualifiedName(mirror).equals(qualifiedName)) {
                return mirror;
            }
        }
        return null;
    }

    private static String qualifiedName(AnnotationMirror mirror) {
        return ((TypeElement) mirror.getAnnotationType().asElement()).getQualifiedName().toString();
    }

    /** Attribute values by name, defaults included. An unresolved value only ever meets a failing build. */
    private Map<String, Object> attributes(AnnotationMirror mirror) {
        Map<String, Object> values = new LinkedHashMap<>();
        elements.getElementValuesWithDefaults(mirror).forEach(
                (method, value) -> values.put(method.getSimpleName().toString(), value.getValue()));
        return values;
    }
}
