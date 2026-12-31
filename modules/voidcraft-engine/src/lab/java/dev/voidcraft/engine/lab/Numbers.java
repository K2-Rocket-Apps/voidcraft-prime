package dev.voidcraft.engine.lab;

import java.lang.reflect.RecordComponent;
import java.util.Map;
import java.util.Optional;

/** Looks through a whole answer of the engine for a number that is not one. */
final class Numbers {

    // Class.getRecordComponents creates a fresh descriptor and method per field on every call.
    // Reuse just the schema. Read the actual record, including every nested value, on every step.
    private static final ClassValue<RecordComponent[]> COMPONENTS = new ClassValue<>() {
        @Override
        protected RecordComponent[] computeValue(Class<?> type) {
            return type.getRecordComponents();
        }
    };

    private Numbers() {
    }

    /** Where the first bad number is, or empty when every number is fine. */
    static Optional<String> firstBad(Object value) {
        if (value instanceof Double number) {
            return Double.isFinite(number) ? Optional.empty() : Optional.of(number.toString());
        }
        if (value instanceof Optional<?> optional) {
            return optional.flatMap(Numbers::firstBad);
        }
        if (value instanceof Iterable<?> list) {
            for (Object each : list) {
                Optional<String> bad = firstBad(each);
                if (bad.isPresent()) {
                    return bad;
                }
            }
        } else if (value instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                Optional<String> bad = firstBad(entry.getValue());
                if (bad.isPresent()) {
                    return Optional.of(entry.getKey() + ": " + bad.get());
                }
            }
        } else if (value instanceof Record) {
            for (RecordComponent part : COMPONENTS.get(value.getClass())) {
                try {
                    Optional<String> bad = firstBad(part.getAccessor().invoke(value));
                    if (bad.isPresent()) {
                        return Optional.of(value.getClass().getSimpleName() + "." + part.getName() + ": " + bad.get());
                    }
                } catch (ReflectiveOperationException failed) {
                    throw new IllegalStateException(failed);
                }
            }
        }
        return Optional.empty();
    }
}
