package dev.voidcraft.verification.issue2.tick;

import java.lang.reflect.RecordComponent;
import java.util.Collection;
import java.util.Map;

/**
 * Executable form of the ADR-0002 rule that only immutable, self-describing
 * value types cross a thread boundary.
 *
 * <p>A payload must be a record whose components are primitives, boxed
 * primitives, {@code String}, enums, other approved records, or a collection
 * produced by an unmodifiable factory. A mutable collection, an array, or an
 * arbitrary object is refused, which is how a mutable graph or a Minecraft
 * handle would be caught in the real adapter.</p>
 */
public final class Immutability {

    private Immutability() {
    }

    public static void assertCrossThreadSafe(String what, Object payload) {
        assertCrossThreadSafe(what, payload, 0);
    }

    private static void assertCrossThreadSafe(String what, Object payload, int depth) {
        if (depth > 8) {
            throw new SpecViolation("cross-thread payload " + what + " nests deeper than the approved bound");
        }
        if (payload == null) {
            return;
        }
        Class<?> type = payload.getClass();
        if (isValue(type)) {
            return;
        }
        if (payload instanceof Collection<?> collection) {
            requireUnmodifiable(what, type);
            for (Object element : collection) {
                assertCrossThreadSafe(what + "[]", element, depth + 1);
            }
            return;
        }
        if (payload instanceof Map<?, ?> map) {
            requireUnmodifiable(what, type);
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                assertCrossThreadSafe(what + ".key", entry.getKey(), depth + 1);
                assertCrossThreadSafe(what + ".value", entry.getValue(), depth + 1);
            }
            return;
        }
        if (type.isArray()) {
            throw new SpecViolation("cross-thread payload " + what + " contains a mutable array of "
                    + type.getComponentType().getName());
        }
        if (!type.isRecord()) {
            throw new SpecViolation("cross-thread payload " + what + " is " + type.getName()
                    + ", which is not a record; ADR-0002 permits only immutable value types across a thread boundary");
        }
        for (RecordComponent component : type.getRecordComponents()) {
            Object value;
            try {
                value = component.getAccessor().invoke(payload);
            } catch (ReflectiveOperationException failure) {
                throw new SpecViolation("cross-thread payload " + what + " component " + component.getName()
                        + " could not be inspected: " + failure);
            }
            assertCrossThreadSafe(what + "." + component.getName(), value, depth + 1);
        }
    }

    private static void requireUnmodifiable(String what, Class<?> type) {
        String name = type.getName();
        if (name.startsWith("java.util.Collections$Unmodifiable")) {
            // An unmodifiable wrapper is a read-only *view* over a collection the
            // producer still holds and can mutate while the physics thread reads
            // it. That is exactly the aliasing this gate exists to stop.
            throw new SpecViolation("cross-thread payload " + what + " carries " + name
                    + ", which is an unmodifiable view over a collection the sender still owns; "
                    + "copy it with List.copyOf or Map.copyOf instead");
        }
        boolean immutable = name.startsWith("java.util.ImmutableCollections")
                || name.equals("java.util.Collections$EmptyList")
                || name.equals("java.util.Collections$EmptyMap")
                || name.equals("java.util.Collections$EmptySet")
                || name.startsWith("java.util.Collections$Singleton");
        if (!immutable) {
            throw new SpecViolation("cross-thread payload " + what + " carries mutable collection " + name
                    + "; use List.of, List.copyOf, Map.of, or Map.copyOf");
        }
    }

    private static boolean isValue(Class<?> type) {
        return type.isPrimitive()
                || type.isEnum()
                || type == String.class
                || type == Boolean.class
                || type == Byte.class
                || type == Short.class
                || type == Integer.class
                || type == Long.class
                || type == Float.class
                || type == Double.class
                || type == Character.class;
    }
}
