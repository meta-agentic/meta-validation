// SPDX-License-Identifier: Apache-2.0
package ai.metaagentic.validation;

import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Field;
import java.lang.reflect.InaccessibleObjectException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Enforcer for the framework-free validation annotations.
 *
 * <p>There are two ways in, with one behaviour. The annotation processor reads the annotations at
 * compile time and calls the reflection-free {@code check*} helpers at the end of this class
 * directly from the constructor. The two {@code check} methods described below read the
 * annotations by reflection on every call: they serve hand-written calls, code compiled without the
 * processor, and the few shapes the processor cannot decide at compile time (see its Javadoc).
 * {@code GeneratedValidationDifferentialTest} holds the two paths to the same results.</p>
 *
 * <p>Single-field constraints ({@link NotNull}, {@link NotBlank}, {@link NonNegative},
 * {@link Pattern}, {@link NotEmpty}, {@link Min}/{@link Max}/{@link MinMax} with optional open
 * bounds, {@link Length}, {@link Size}, {@link Before}/{@link After}) are evaluated by a small
 * {@link FieldConstraint} registry — table-driven rather than a hand-written {@code if}-ladder, so
 * adding a constraint is one registration. Cross-field ({@link FieldOrder}) and whole-object
 * ({@link AssertTrue}) invariants run after the per-field pass.</p>
 *
 * <h2>Records — {@link #check(Class, Object...)}</h2>
 * <p>A record's compact constructor runs <em>before</em> its fields are assigned, so component
 * values are supplied explicitly, in declaration order, and matched positionally:</p>
 * <pre>{@code
 * @FieldOrder(from = "min", to = "max")
 * public record Range(@Min(0) int min, int max) {
 *     public Range { Validated.check(Range.class, min, max); }
 * }
 * }</pre>
 *
 * <h2>Ordinary classes — {@link #check(Object)}</h2>
 * <p>A normal class's fields are set by the end of its constructor, so the annotations are enforced
 * by reflecting over the instance — and {@link AssertTrue} instance methods can be invoked:</p>
 * <pre>{@code
 * public final class Money {
 *     @NotNull private final String currency;
 *     @NonNegative private final long minorUnits;
 *     public Money(String currency, long minorUnits) {
 *         this.currency = currency; this.minorUnits = minorUnits;
 *         Validated.check(this);
 *     }
 * }
 * }</pre>
 *
 * <p>Both forms keep the construct-invalid-is-impossible guarantee (validation in the constructor).
 * Argument violations throw {@link IllegalArgumentException}; a non-record passed to the record
 * form, an arity mismatch, a non-{@link Comparable} {@link FieldOrder} operand, or an
 * {@link AssertTrue} on a record are programming errors and throw {@link IllegalStateException}.</p>
 */
public final class Validated {

    private static final Map<String, java.util.regex.Pattern> PATTERN_CACHE = new ConcurrentHashMap<>();

    /** Parsed {@link Before}/{@link After} limits for the generated path, keyed by annotation text. */
    private static final Map<String, Instant> INSTANT_CACHE = new ConcurrentHashMap<>();

    /**
     * A single-field constraint: returns the violation detail to append after the field name, or
     * {@code null} when the value satisfies the constraint (or the annotation is absent / N/A).
     */
    @FunctionalInterface
    private interface FieldConstraint {
        String violation(AnnotatedElement element, Object value);
    }

    /** Ordered registry of single-field constraints (replaces the per-annotation if-ladder). */
    private static final List<FieldConstraint> FIELD_CONSTRAINTS = List.of(
            Validated::notNull,
            Validated::notBlank,
            Validated::nonNegative,
            Validated::pattern,
            Validated::notEmpty,
            Validated::min,
            Validated::max,
            Validated::minMax,
            Validated::length,
            Validated::size,
            Validated::before,
            Validated::after);

    private Validated() {
    }

    /**
     * Validates {@code values} (in record-declaration order) against the annotations on
     * {@code recordType}'s components, then any {@link FieldOrder} invariants.
     *
     * @param recordType the record class carrying the validation annotations
     * @param values     the component values in declaration order
     * @throws IllegalArgumentException if any value violates its component's annotations
     * @throws IllegalStateException    if {@code recordType} is not a record, the arity mismatches,
     *                                  or the record carries an unsupported {@link AssertTrue}
     */
    public static void check(Class<?> recordType, Object... values) {
        RecordComponent[] components = recordType.getRecordComponents();
        if (components == null) {
            throw new IllegalStateException(recordType.getName() + " is not a record");
        }
        if (components.length != values.length) {
            throw new IllegalStateException(
                    "Validated.check for " + recordType.getSimpleName() + " expected "
                    + components.length + " values but got " + values.length);
        }
        Map<String, Object> byName = new HashMap<>();
        for (int i = 0; i < components.length; i++) {
            validate(components[i], components[i].getName(), values[i]);
            byName.put(components[i].getName(), values[i]);
        }
        checkFieldOrder(recordType, byName::get);
        rejectRecordInvariants(recordType);
    }

    /**
     * Validates an already-constructed object by reflecting over its annotated instance fields
     * (including inherited ones), then its {@link FieldOrder} and {@link AssertTrue} invariants.
     *
     * @param instance the object to validate
     * @throws IllegalArgumentException if any field value or invariant is violated
     * @throws IllegalStateException    if a constrained field cannot be read or an invariant invoked
     */
    public static void check(Object instance) {
        if (instance == null) {
            throw new IllegalArgumentException("instance must not be null");
        }
        Class<?> runtime = instance.getClass();
        for (Class<?> type = runtime; type != null && type != Object.class; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (field.isSynthetic() || Modifier.isStatic(field.getModifiers())
                        || !isConstrained(field)) {
                    continue;
                }
                validate(field, field.getName(), readField(field, instance));
            }
        }
        checkFieldOrder(runtime, name -> readNamedField(runtime, instance, name));
        checkInvariants(instance);
    }

    private static boolean isConstrained(AnnotatedElement element) {
        return element.isAnnotationPresent(NotNull.class)
                || element.isAnnotationPresent(NotBlank.class)
                || element.isAnnotationPresent(NonNegative.class)
                || element.isAnnotationPresent(Pattern.class);
    }

    // ── Per-field pass ──────────────────────────────────────────────────────────

    private static void validate(AnnotatedElement element, String name, Object value) {
        for (FieldConstraint constraint : FIELD_CONSTRAINTS) {
            String violation = constraint.violation(element, value);
            if (violation != null) {
                throw new IllegalArgumentException(name + " " + violation);
            }
        }
    }

    private static String notNull(AnnotatedElement el, Object value) {
        return el.isAnnotationPresent(NotNull.class) && value == null ? "must not be null" : null;
    }

    private static String notBlank(AnnotatedElement el, Object value) {
        boolean bad = el.isAnnotationPresent(NotBlank.class)
                && (value == null || (value instanceof String s && s.isBlank()));
        return bad ? "must not be blank" : null;
    }

    private static String nonNegative(AnnotatedElement el, Object value) {
        boolean bad = el.isAnnotationPresent(NonNegative.class)
                && value instanceof Number number && number.longValue() < 0L;
        return bad ? "must not be negative" : null;
    }

    private static String pattern(AnnotatedElement el, Object value) {
        Pattern pattern = el.getAnnotation(Pattern.class);
        if (pattern == null || value == null) {
            return null;
        }
        java.util.regex.Pattern compiled =
                PATTERN_CACHE.computeIfAbsent(pattern.value(), java.util.regex.Pattern::compile);
        if (compiled.matcher(value.toString()).matches()) {
            return null;
        }
        return pattern.message().isBlank() ? "must match " + pattern.value() : pattern.message();
    }

    private static String notEmpty(AnnotatedElement el, Object value) {
        return el.isAnnotationPresent(NotEmpty.class) && isEmpty(value) ? "must not be empty" : null;
    }

    private static String min(AnnotatedElement el, Object value) {
        Min min = el.getAnnotation(Min.class);
        if (min == null || !(value instanceof Number number)) {
            return null;
        }
        double x = number.doubleValue();
        boolean bad = min.inclusive() ? x < min.value() : x <= min.value();
        return bad ? "must be " + (min.inclusive() ? ">= " : "> ") + min.value() : null;
    }

    private static String max(AnnotatedElement el, Object value) {
        Max max = el.getAnnotation(Max.class);
        if (max == null || !(value instanceof Number number)) {
            return null;
        }
        double x = number.doubleValue();
        boolean bad = max.inclusive() ? x > max.value() : x >= max.value();
        return bad ? "must be " + (max.inclusive() ? "<= " : "< ") + max.value() : null;
    }

    private static String minMax(AnnotatedElement el, Object value) {
        MinMax range = el.getAnnotation(MinMax.class);
        if (range == null || !(value instanceof Number number)) {
            return null;
        }
        double x = number.doubleValue();
        boolean lowBad = range.minInclusive() ? x < range.min() : x <= range.min();
        boolean highBad = range.maxInclusive() ? x > range.max() : x >= range.max();
        if (!lowBad && !highBad) {
            return null;
        }
        return "must be in " + (range.minInclusive() ? "[" : "(")
                + range.min() + ", " + range.max() + (range.maxInclusive() ? "]" : ")");
    }

    private static String length(AnnotatedElement el, Object value) {
        Length length = el.getAnnotation(Length.class);
        boolean bad = length != null && value instanceof CharSequence text
                && (text.length() < length.min() || text.length() > length.value());
        return bad ? "length must be between " + length.min() + " and " + length.value() : null;
    }

    private static String size(AnnotatedElement el, Object value) {
        Size size = el.getAnnotation(Size.class);
        if (size == null) {
            return null;
        }
        int count = sizeOf(value);
        boolean bad = count >= 0 && (count < size.min() || count > size.value());
        return bad ? "size must be between " + size.min() + " and " + size.value() : null;
    }

    private static String before(AnnotatedElement el, Object value) {
        Before before = el.getAnnotation(Before.class);
        boolean bad = before != null && value instanceof Instant instant
                && !instant.isBefore(Instant.parse(before.value()));
        return bad ? "must be before " + before.value() : null;
    }

    private static String after(AnnotatedElement el, Object value) {
        After after = el.getAnnotation(After.class);
        boolean bad = after != null && value instanceof Instant instant
                && !instant.isAfter(Instant.parse(after.value()));
        return bad ? "must be after " + after.value() : null;
    }

    // ── Cross-field ordering (@FieldOrder) ──────────────────────────────────────

    private static void checkFieldOrder(Class<?> type, Function<String, Object> resolve) {
        for (FieldOrder order : type.getAnnotationsByType(FieldOrder.class)) {
            Object from = resolve.apply(order.from());
            Object to = resolve.apply(order.to());
            if (from == null || to == null) {
                continue;
            }
            int cmp = compareOperands(order, from, to);
            boolean ok = order.inclusive() ? cmp <= 0 : cmp < 0;
            if (!ok) {
                throw new IllegalArgumentException(order.message().isBlank()
                        ? order.from() + " must be " + (order.inclusive() ? "<= " : "< ") + order.to()
                        : order.message());
            }
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static int compareOperands(FieldOrder order, Object from, Object to) {
        if (!(from instanceof Comparable)) {
            throw new IllegalStateException("@FieldOrder(from=\"" + order.from() + "\") value of type "
                    + from.getClass().getName() + " is not Comparable");
        }
        try {
            return ((Comparable) from).compareTo(to);
        } catch (ClassCastException ex) {
            throw new IllegalStateException("@FieldOrder cannot compare '" + order.from()
                    + "' and '" + order.to() + "': " + ex.getMessage(), ex);
        }
    }

    // ── Whole-object invariants (@AssertTrue) ───────────────────────────────────

    private static void checkInvariants(Object instance) {
        for (Class<?> type = instance.getClass(); type != null && type != Object.class;
                type = type.getSuperclass()) {
            for (Method method : type.getDeclaredMethods()) {
                AssertTrue invariant = method.getAnnotation(AssertTrue.class);
                if (invariant == null) {
                    continue;
                }
                if (method.getParameterCount() != 0
                        || (method.getReturnType() != boolean.class
                                && method.getReturnType() != Boolean.class)) {
                    throw new IllegalStateException("@AssertTrue method '" + method.getName()
                            + "' must be a no-argument boolean method");
                }
                if (!invokeInvariant(method, instance)) {
                    throw new IllegalArgumentException(invariant.message().isBlank()
                            ? "invariant " + method.getName() + " must hold" : invariant.message());
                }
            }
        }
    }

    private static boolean invokeInvariant(Method method, Object instance) {
        try {
            method.setAccessible(true);
            return method.invoke(instance) instanceof Boolean result && result;
        } catch (ReflectiveOperationException | InaccessibleObjectException ex) {
            throw new IllegalStateException("Validated.check cannot invoke @AssertTrue method '"
                    + method.getName() + "' on " + instance.getClass().getName()
                    + " — open the package to meta-validation", ex);
        }
    }

    private static void rejectRecordInvariants(Class<?> recordType) {
        for (Method method : recordType.getDeclaredMethods()) {
            if (method.isAnnotationPresent(AssertTrue.class)) {
                throw new IllegalStateException("@AssertTrue on record " + recordType.getSimpleName()
                        + " is not supported (a record validates in its compact constructor, before its "
                        + "components are assigned) — use @FieldOrder or an explicit Require call");
            }
        }
    }

    // ── Reflection helpers ──────────────────────────────────────────────────────

    private static Object readField(Field field, Object instance) {
        try {
            field.setAccessible(true);
            return field.get(instance);
        } catch (IllegalAccessException | InaccessibleObjectException ex) {
            throw new IllegalStateException(
                    "Validated.check cannot read field " + field.getName()
                    + " on " + instance.getClass().getName()
                    + " — open the package to meta-validation or use the record form", ex);
        }
    }

    /** Reads a field by name (walking the hierarchy) for {@link FieldOrder} on an ordinary class. */
    private static Object readNamedField(Class<?> type, Object instance, String name) {
        for (Class<?> t = type; t != null && t != Object.class; t = t.getSuperclass()) {
            try {
                return readField(t.getDeclaredField(name), instance);
            } catch (NoSuchFieldException ignored) {
                // try the superclass
            }
        }
        // The type is a live instance's class, never null; the null check above ends the superclass walk.
        //noinspection DataFlowIssue
        throw new IllegalStateException("@FieldOrder references unknown field '" + name
                + "' on " + type.getName());
    }

    private static boolean isEmpty(Object value) {
        if (value == null) {
            return true;
        }
        if (value instanceof Collection<?> collection) {
            return collection.isEmpty();
        }
        if (value instanceof Map<?, ?> map) {
            return map.isEmpty();
        }
        return false;
    }

    /** Element count of a Collection/Map, or {@code -1} when {@code value} is neither. */
    private static int sizeOf(Object value) {
        if (value instanceof Collection<?> collection) {
            return collection.size();
        }
        if (value instanceof Map<?, ?> map) {
            return map.size();
        }
        return -1;
    }

    // ── Reflection-free checks, called from processor-generated constructors ─────────
    //
    // Each takes the value and the annotation's arguments directly, and matches the reflective
    // constraint of the same name above in exception type and message. Numeric overloads spare the
    // generated code a boxing allocation. The processor emits these in the order of FIELD_CONSTRAINTS.

    /**
     * {@link NotNull}.
     *
     * @param name  the component or field name
     * @param value the value
     * @throws IllegalArgumentException if the constraint is violated
     */
    public static void checkNotNull(String name, Object value) {
        if (value == null) {
            throw new IllegalArgumentException(name + " must not be null");
        }
    }

    /**
     * {@link NotBlank}.
     *
     * @param name  the component or field name
     * @param value the value
     * @throws IllegalArgumentException if the constraint is violated
     */
    public static void checkNotBlank(String name, Object value) {
        if (value == null || (value instanceof String s && s.isBlank())) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }

    /**
     * {@link NonNegative} on an integral primitive.
     *
     * @param name  the component or field name
     * @param value the value
     * @throws IllegalArgumentException if the constraint is violated
     */
    public static void checkNonNegative(String name, long value) {
        if (value < 0L) {
            throw new IllegalArgumentException(name + " must not be negative");
        }
    }

    /**
     * {@link NonNegative} on a floating-point primitive. The value is judged by its {@code long}
     * conversion, as {@link Number#longValue()} does on the reflective path, so {@code -0.5} passes.
     *
     * @param name  the component or field name
     * @param value the value
     * @throws IllegalArgumentException if the constraint is violated
     */
    public static void checkNonNegative(String name, double value) {
        checkNonNegative(name, (long) value);
    }

    /**
     * {@link NonNegative} on a reference: only a {@link Number} can violate it.
     *
     * @param name  the component or field name
     * @param value the value
     * @throws IllegalArgumentException if the constraint is violated
     */
    public static void checkNonNegative(String name, Object value) {
        if (value instanceof Number number) {
            checkNonNegative(name, number.longValue());
        }
    }

    /**
     * {@link Pattern}. Each regular expression is compiled once, on first use.
     *
     * @param name    the component or field name
     * @param value   the value; {@code null} passes
     * @param regex   the annotation's regular expression
     * @param message the annotation's message, blank for the default
     * @throws IllegalArgumentException if the constraint is violated
     */
    public static void checkPattern(String name, Object value, String regex, String message) {
        if (value == null) {
            return;
        }
        java.util.regex.Pattern compiled =
                PATTERN_CACHE.computeIfAbsent(regex, java.util.regex.Pattern::compile);
        if (!compiled.matcher(value.toString()).matches()) {
            throw new IllegalArgumentException(
                    name + " " + (message.isBlank() ? "must match " + regex : message));
        }
    }

    /**
     * {@link NotEmpty}.
     *
     * @param name  the component or field name
     * @param value the value
     * @throws IllegalArgumentException if the constraint is violated
     */
    public static void checkNotEmpty(String name, Object value) {
        if (isEmpty(value)) {
            throw new IllegalArgumentException(name + " must not be empty");
        }
    }

    /**
     * {@link Min} on a numeric primitive.
     *
     * @param name      the component or field name
     * @param value     the value
     * @param limit     the annotation's limit
     * @param inclusive whether the limit itself is allowed
     * @throws IllegalArgumentException if the constraint is violated
     */
    public static void checkMin(String name, double value, double limit, boolean inclusive) {
        if (inclusive ? value < limit : value <= limit) {
            throw new IllegalArgumentException(name + " must be " + (inclusive ? ">= " : "> ") + limit);
        }
    }

    /**
     * {@link Min} on a reference: only a {@link Number} can violate it.
     *
     * @param name      the component or field name
     * @param value     the value
     * @param limit     the annotation's limit
     * @param inclusive whether the limit itself is allowed
     * @throws IllegalArgumentException if the constraint is violated
     */
    public static void checkMin(String name, Object value, double limit, boolean inclusive) {
        if (value instanceof Number number) {
            checkMin(name, number.doubleValue(), limit, inclusive);
        }
    }

    /**
     * {@link Max} on a numeric primitive.
     *
     * @param name      the component or field name
     * @param value     the value
     * @param limit     the annotation's limit
     * @param inclusive whether the limit itself is allowed
     * @throws IllegalArgumentException if the constraint is violated
     */
    public static void checkMax(String name, double value, double limit, boolean inclusive) {
        if (inclusive ? value > limit : value >= limit) {
            throw new IllegalArgumentException(name + " must be " + (inclusive ? "<= " : "< ") + limit);
        }
    }

    /**
     * {@link Max} on a reference: only a {@link Number} can violate it.
     *
     * @param name      the component or field name
     * @param value     the value
     * @param limit     the annotation's limit
     * @param inclusive whether the limit itself is allowed
     * @throws IllegalArgumentException if the constraint is violated
     */
    public static void checkMax(String name, Object value, double limit, boolean inclusive) {
        if (value instanceof Number number) {
            checkMax(name, number.doubleValue(), limit, inclusive);
        }
    }

    /**
     * {@link MinMax} on a numeric primitive.
     *
     * @param name         the component or field name
     * @param value        the value
     * @param min          the lower limit
     * @param max          the upper limit
     * @param minInclusive whether the lower limit itself is allowed
     * @param maxInclusive whether the upper limit itself is allowed
     * @throws IllegalArgumentException if the constraint is violated
     */
    public static void checkMinMax(String name, double value, double min, double max,
            boolean minInclusive, boolean maxInclusive) {
        boolean lowBad = minInclusive ? value < min : value <= min;
        boolean highBad = maxInclusive ? value > max : value >= max;
        if (lowBad || highBad) {
            throw new IllegalArgumentException(name + " must be in " + (minInclusive ? "[" : "(")
                    + min + ", " + max + (maxInclusive ? "]" : ")"));
        }
    }

    /**
     * {@link MinMax} on a reference: only a {@link Number} can violate it.
     *
     * @param name         the component or field name
     * @param value        the value
     * @param min          the lower limit
     * @param max          the upper limit
     * @param minInclusive whether the lower limit itself is allowed
     * @param maxInclusive whether the upper limit itself is allowed
     * @throws IllegalArgumentException if the constraint is violated
     */
    public static void checkMinMax(String name, Object value, double min, double max,
            boolean minInclusive, boolean maxInclusive) {
        if (value instanceof Number number) {
            checkMinMax(name, number.doubleValue(), min, max, minInclusive, maxInclusive);
        }
    }

    /**
     * {@link Length}: only a {@link CharSequence} can violate it.
     *
     * @param name  the component or field name
     * @param value the value
     * @param max   the annotation's {@code value}
     * @param min   the annotation's {@code min}
     * @throws IllegalArgumentException if the constraint is violated
     */
    public static void checkLength(String name, Object value, int max, int min) {
        if (value instanceof CharSequence text && (text.length() < min || text.length() > max)) {
            throw new IllegalArgumentException(name + " length must be between " + min + " and " + max);
        }
    }

    /**
     * {@link Size}: only a {@link Collection} or a {@link Map} can violate it.
     *
     * @param name  the component or field name
     * @param value the value
     * @param max   the annotation's {@code value}
     * @param min   the annotation's {@code min}
     * @throws IllegalArgumentException if the constraint is violated
     */
    public static void checkSize(String name, Object value, int max, int min) {
        int count = sizeOf(value);
        if (count >= 0 && (count < min || count > max)) {
            throw new IllegalArgumentException(name + " size must be between " + min + " and " + max);
        }
    }

    /**
     * {@link Before}: only an {@link Instant} can violate it.
     *
     * @param name  the component or field name
     * @param value the value
     * @param limit the annotation's ISO-8601 limit, parsed once on first use
     * @throws IllegalArgumentException if the constraint is violated
     */
    public static void checkBefore(String name, Object value, String limit) {
        if (value instanceof Instant instant
                && !instant.isBefore(INSTANT_CACHE.computeIfAbsent(limit, Instant::parse))) {
            throw new IllegalArgumentException(name + " must be before " + limit);
        }
    }

    /**
     * {@link After}: only an {@link Instant} can violate it.
     *
     * @param name  the component or field name
     * @param value the value
     * @param limit the annotation's ISO-8601 limit, parsed once on first use
     * @throws IllegalArgumentException if the constraint is violated
     */
    public static void checkAfter(String name, Object value, String limit) {
        if (value instanceof Instant instant
                && !instant.isAfter(INSTANT_CACHE.computeIfAbsent(limit, Instant::parse))) {
            throw new IllegalArgumentException(name + " must be after " + limit);
        }
    }

    /**
     * {@link FieldOrder} on references, or on primitives of two different types, which box to values
     * that refuse to compare as they do on the reflective path.
     *
     * @param from      the annotation's {@code from}
     * @param to        the annotation's {@code to}
     * @param fromValue the value of {@code from}; {@code null} passes
     * @param toValue   the value of {@code to}; {@code null} passes
     * @param inclusive whether equal values are allowed
     * @param message   the annotation's message, blank for the default
     * @throws IllegalArgumentException if the order is violated
     * @throws IllegalStateException    if the two values cannot be compared
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void checkFieldOrder(String from, String to, Object fromValue, Object toValue,
            boolean inclusive, String message) {
        if (fromValue == null || toValue == null) {
            return;
        }
        if (!(fromValue instanceof Comparable)) {
            throw new IllegalStateException("@FieldOrder(from=\"" + from + "\") value of type "
                    + fromValue.getClass().getName() + " is not Comparable");
        }
        int cmp;
        try {
            cmp = ((Comparable) fromValue).compareTo(toValue);
        } catch (ClassCastException ex) {
            throw new IllegalStateException("@FieldOrder cannot compare '" + from
                    + "' and '" + to + "': " + ex.getMessage(), ex);
        }
        requireOrdered(cmp, from, to, inclusive, message);
    }

    /**
     * {@link FieldOrder} on two integral primitives of one type.
     *
     * @param from      the annotation's {@code from}
     * @param to        the annotation's {@code to}
     * @param fromValue the value of {@code from}
     * @param toValue   the value of {@code to}
     * @param inclusive whether equal values are allowed
     * @param message   the annotation's message, blank for the default
     * @throws IllegalArgumentException if the order is violated
     */
    public static void checkFieldOrderLong(String from, String to, long fromValue, long toValue,
            boolean inclusive, String message) {
        requireOrdered(Long.compare(fromValue, toValue), from, to, inclusive, message);
    }

    /**
     * {@link FieldOrder} on two floating-point primitives of one type, ordered as
     * {@link Double#compareTo} orders them, {@code NaN} and {@code -0.0} included.
     *
     * @param from      the annotation's {@code from}
     * @param to        the annotation's {@code to}
     * @param fromValue the value of {@code from}
     * @param toValue   the value of {@code to}
     * @param inclusive whether equal values are allowed
     * @param message   the annotation's message, blank for the default
     * @throws IllegalArgumentException if the order is violated
     */
    public static void checkFieldOrderDouble(String from, String to, double fromValue, double toValue,
            boolean inclusive, String message) {
        requireOrdered(Double.compare(fromValue, toValue), from, to, inclusive, message);
    }

    private static void requireOrdered(int cmp, String from, String to, boolean inclusive, String message) {
        if (inclusive ? cmp > 0 : cmp >= 0) {
            throw new IllegalArgumentException(message.isBlank()
                    ? from + " must be " + (inclusive ? "<= " : "< ") + to
                    : message);
        }
    }

    /**
     * The result of an {@link AssertTrue} method returning {@link Boolean}: {@code null} counts as
     * false, as it does on the reflective path.
     *
     * @param result what the method returned
     * @return whether the invariant holds
     */
    public static boolean isTrue(Boolean result) {
        return Boolean.TRUE.equals(result);
    }

    /**
     * {@link AssertTrue}, given the method's result.
     *
     * @param holds   what the method returned
     * @param method  the method's name
     * @param message the annotation's message, blank for the default
     * @throws IllegalArgumentException if the invariant does not hold
     */
    public static void checkInvariant(boolean holds, String method, String message) {
        if (!holds) {
            throw new IllegalArgumentException(
                    message.isBlank() ? "invariant " + method + " must hold" : message);
        }
    }

    /**
     * The failure of an {@link AssertTrue} method that threw: the same exception, wrapping the same
     * {@link InvocationTargetException}, that the reflective path raises for it.
     *
     * @param method   the method's name
     * @param instance the object under construction
     * @param thrown   what the method threw
     * @return the exception for the generated code to throw
     */
    public static IllegalStateException invariantThrew(String method, Object instance, Throwable thrown) {
        return new IllegalStateException("Validated.check cannot invoke @AssertTrue method '"
                + method + "' on " + instance.getClass().getName()
                + " — open the package to meta-validation", new InvocationTargetException(thrown));
    }
}
