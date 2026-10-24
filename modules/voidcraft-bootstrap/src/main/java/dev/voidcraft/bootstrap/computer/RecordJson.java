package dev.voidcraft.bootstrap.computer;

import dev.voidcraft.model.json.JsonValue;
import java.lang.reflect.Array;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;

/**
 * Renders a client-bound contract record as bounded JSON for a model to read (ADR-0136 D5).
 *
 * <p>The ship computer's read tools answer from the per-observer contract projections a seat is already sent, and
 * those records are client-safe by construction: their module cannot even name a server-only type (ADR-0031 D10).
 * Rendering their components generically means a projection that gains a field is understood by Lumen the day it
 * ships, with no second serializer to keep in step. Every walk is bounded: depth, list length and string length are
 * capped, and what a cap cut is counted in an {@code _omitted} member rather than dropped silently.
 */
public final class RecordJson {

    /**
     * How much one rendering may produce.
     *
     * @param maxDepth the deepest nesting rendered; deeper values become {@code "..."}
     * @param maxItems the most elements of one list rendered
     * @param maxStringChars the longest string rendered
     */
    public record Limits(int maxDepth, int maxItems, int maxStringChars) {

        /** The defaults for a read tool. */
        public static final Limits DEFAULT = new Limits(7, 24, 240);

        public Limits {
            if (maxDepth <= 0 || maxItems <= 0 || maxStringChars <= 0) {
                throw new IllegalArgumentException("limits must be positive");
            }
        }
    }

    private RecordJson() {
    }

    /**
     * Renders one value.
     *
     * @param value a record, enum, number, string, boolean, optional, collection, map or array
     * @param limits what the rendering may produce
     * @return its JSON
     */
    public static JsonValue render(Object value, Limits limits) {
        Objects.requireNonNull(limits, "limits");
        return render(value, limits, 0);
    }

    private static JsonValue render(Object value, Limits limits, int depth) {
        if (value == null) {
            return JsonValue.NULL;
        }
        if (value instanceof Optional<?> optional) {
            return optional.isPresent() ? render(optional.get(), limits, depth) : JsonValue.NULL;
        }
        if (value instanceof OptionalInt optional) {
            return optional.isPresent() ? JsonValue.of(optional.getAsInt()) : JsonValue.NULL;
        }
        if (value instanceof OptionalLong optional) {
            return optional.isPresent() ? JsonValue.of(optional.getAsLong()) : JsonValue.NULL;
        }
        if (value instanceof OptionalDouble optional) {
            return optional.isPresent() ? JsonValue.of(optional.getAsDouble()) : JsonValue.NULL;
        }
        if (value instanceof Boolean bool) {
            return JsonValue.of(bool);
        }
        if (value instanceof Integer || value instanceof Long || value instanceof Short || value instanceof Byte) {
            return JsonValue.of(((Number) value).longValue());
        }
        if (value instanceof Float || value instanceof Double) {
            double number = ((Number) value).doubleValue();
            return Double.isFinite(number) ? new JsonValue.Num(BigDecimal.valueOf(number)
                    .round(new java.math.MathContext(6))) : JsonValue.NULL;
        }
        if (value instanceof BigDecimal || value instanceof BigInteger) {
            return new JsonValue.Num(new BigDecimal(value.toString()));
        }
        if (value instanceof CharSequence text) {
            String string = text.toString();
            return JsonValue.of(string.length() <= limits.maxStringChars() ? string
                    : string.substring(0, limits.maxStringChars()) + "...");
        }
        if (value instanceof Character character) {
            return JsonValue.of(String.valueOf(character));
        }
        if (value instanceof Enum<?> constant) {
            return JsonValue.of(constant.name());
        }
        if (depth >= limits.maxDepth()) {
            return JsonValue.of("...");
        }
        if (value instanceof Collection<?> collection) {
            return list(new ArrayList<>(collection), limits, depth);
        }
        if (value.getClass().isArray()) {
            int length = Array.getLength(value);
            List<JsonValue> rendered = new ArrayList<>(Math.min(length, limits.maxItems()) + 1);
            for (int i = 0; i < length && i < limits.maxItems(); i++) {
                rendered.add(render(Array.get(value, i), limits, depth + 1));
            }
            if (length > limits.maxItems()) {
                rendered.add(JsonValue.object().put("_omitted", length - limits.maxItems()).build());
            }
            return JsonValue.array(rendered);
        }
        if (value instanceof Map<?, ?> map) {
            JsonValue.ObjBuilder object = JsonValue.object();
            int count = 0;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (count++ >= limits.maxItems()) {
                    object.put("_omitted", map.size() - limits.maxItems());
                    break;
                }
                object.put(String.valueOf(entry.getKey()), render(entry.getValue(), limits, depth + 1));
            }
            return object.build();
        }
        if (value instanceof Record record) {
            JsonValue.ObjBuilder object = JsonValue.object();
            for (RecordComponent component : record.getClass().getRecordComponents()) {
                try {
                    component.getAccessor().setAccessible(true);
                    object.put(component.getName(), render(component.getAccessor().invoke(record), limits,
                            depth + 1));
                } catch (IllegalAccessException | InvocationTargetException | RuntimeException unreadable) {
                    object.put(component.getName(), JsonValue.NULL);
                }
            }
            return object.build();
        }
        String text = value.toString();
        return JsonValue.of(text.length() <= limits.maxStringChars() ? text
                : text.substring(0, limits.maxStringChars()) + "...");
    }

    private static JsonValue list(List<?> items, Limits limits, int depth) {
        List<JsonValue> rendered = new ArrayList<>(Math.min(items.size(), limits.maxItems()));
        for (int i = 0; i < items.size() && i < limits.maxItems(); i++) {
            rendered.add(render(items.get(i), limits, depth + 1));
        }
        if (items.size() > limits.maxItems()) {
            rendered.add(JsonValue.object().put("_omitted", items.size() - limits.maxItems()).build());
        }
        return JsonValue.array(rendered);
    }
}
