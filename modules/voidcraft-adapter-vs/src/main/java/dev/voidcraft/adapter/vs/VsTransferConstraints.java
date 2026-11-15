package dev.voidcraft.adapter.vs;

import java.lang.reflect.Field;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.valkyrienskies.core.impl.shadow.Ek;
import org.valkyrienskies.core.impl.shadow.Et;

/** Pinned, read-only access to the live per-body joint index; ADR-0128. Never traverses a connected component. */
final class VsTransferConstraints {
    enum State { CLEAR, ATTACHED, UNKNOWN }

    private static final Field BODY_JOINTS = findIndex();

    private VsTransferConstraints() { }

    static State inspectWorld(Object world, long engineId) {
        return world instanceof Et pinned ? inspect(pinned.b, engineId) : State.UNKNOWN;
    }

    static State inspect(Object registry, long engineId) {
        if (!(registry instanceof Ek) || BODY_JOINTS == null) { return State.UNKNOWN; }
        try {
            Object value = BODY_JOINTS.get(registry);
            if (!(value instanceof ConcurrentHashMap<?, ?> index)) { return State.UNKNOWN; }
            Object entry = index.get(engineId);
            if (entry == null) { return State.CLEAR; }
            if (!(entry instanceof Set<?> joints)) { return State.UNKNOWN; }
            return joints.isEmpty() ? State.CLEAR : State.ATTACHED;
        } catch (IllegalAccessException | RuntimeException unavailable) {
            return State.UNKNOWN;
        }
    }

    private static Field findIndex() {
        try {
            Field field = Ek.class.getDeclaredField("d");
            if (field.getType() != ConcurrentHashMap.class
                    || !field.getGenericType().getTypeName().equals(
                            "java.util.concurrent.ConcurrentHashMap<java.lang.Long, java.util.Set<java.lang.Integer>>")
                    || !field.trySetAccessible()) {
                return null;
            }
            return field;
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            return null;
        }
    }
}
