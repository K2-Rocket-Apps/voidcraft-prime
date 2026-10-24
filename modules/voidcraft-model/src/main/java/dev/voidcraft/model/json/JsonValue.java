package dev.voidcraft.model.json;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * One immutable JSON value: the shape the ship computer's tool arguments and results travel in (ADR-0136).
 *
 * <p>A language model writes JSON, so a tool's arguments arrive as JSON text whatever the model and whatever the
 * provider. The server parses that text with {@link JsonParser}, which is strict and bounded, and never trusts it
 * further than a tool's own schema allows. Objects keep their members in insertion order so a result renders the same
 * way every time it is written.
 */
public sealed interface JsonValue permits JsonValue.Obj, JsonValue.Arr, JsonValue.Str, JsonValue.Num,
        JsonValue.Bool, JsonValue.Null {

    /**
     * Writes this value as compact JSON text.
     *
     * @return the text
     */
    default String toJson() {
        return JsonWriter.write(this);
    }

    /** The JSON {@code null}. */
    Null NULL = new Null();

    /** {@code true}. */
    Bool TRUE = new Bool(true);

    /** {@code false}. */
    Bool FALSE = new Bool(false);

    /**
     * A string value.
     *
     * @param value the text
     * @return the value
     */
    static Str of(String value) {
        return new Str(value);
    }

    /**
     * A number value.
     *
     * @param value the number
     * @return the value
     */
    static Num of(long value) {
        return new Num(BigDecimal.valueOf(value));
    }

    /**
     * A number value; a non-finite double is written as {@code null} rather than as invalid JSON.
     *
     * @param value the number
     * @return the value
     */
    static JsonValue of(double value) {
        if (!Double.isFinite(value)) {
            return NULL;
        }
        return new Num(BigDecimal.valueOf(value));
    }

    /**
     * A boolean value.
     *
     * @param value the flag
     * @return the value
     */
    static Bool of(boolean value) {
        return value ? TRUE : FALSE;
    }

    /**
     * A builder for an object, members kept in the order they are put.
     *
     * @return a fresh builder
     */
    static ObjBuilder object() {
        return new ObjBuilder();
    }

    /**
     * An array of the given values.
     *
     * @param values the elements
     * @return the array
     */
    static Arr array(List<? extends JsonValue> values) {
        return new Arr(List.copyOf(values));
    }

    /**
     * A JSON object.
     *
     * @param members the members, in order
     */
    record Obj(Map<String, JsonValue> members) implements JsonValue {

        public Obj {
            Objects.requireNonNull(members, "members");
            LinkedHashMap<String, JsonValue> copy = new LinkedHashMap<>();
            members.forEach((key, value) -> copy.put(Objects.requireNonNull(key, "key"),
                    Objects.requireNonNull(value, "value")));
            members = Collections.unmodifiableMap(copy);
        }

        /**
         * One member.
         *
         * @param key the member name
         * @return the member, if present
         */
        public Optional<JsonValue> get(String key) {
            return Optional.ofNullable(members.get(key));
        }

        /**
         * A string member.
         *
         * @param key the member name
         * @return its text, if the member is present and is a string
         */
        public Optional<String> string(String key) {
            return get(key).filter(Str.class::isInstance).map(value -> ((Str) value).value());
        }

        /**
         * A number member.
         *
         * @param key the member name
         * @return the number, if the member is present and is a number
         */
        public Optional<BigDecimal> number(String key) {
            return get(key).filter(Num.class::isInstance).map(value -> ((Num) value).value());
        }

        /**
         * A boolean member.
         *
         * @param key the member name
         * @return the flag, if the member is present and is a boolean
         */
        public Optional<Boolean> bool(String key) {
            return get(key).filter(Bool.class::isInstance).map(value -> ((Bool) value).value());
        }
    }

    /**
     * A JSON array.
     *
     * @param values the elements
     */
    record Arr(List<JsonValue> values) implements JsonValue {

        public Arr {
            values = List.copyOf(values);
        }
    }

    /**
     * A JSON string.
     *
     * @param value the text
     */
    record Str(String value) implements JsonValue {

        public Str {
            Objects.requireNonNull(value, "value");
        }
    }

    /**
     * A JSON number, held exactly.
     *
     * @param value the number
     */
    record Num(BigDecimal value) implements JsonValue {

        public Num {
            Objects.requireNonNull(value, "value");
        }
    }

    /**
     * A JSON boolean.
     *
     * @param value the flag
     */
    record Bool(boolean value) implements JsonValue {
    }

    /** The JSON {@code null}. */
    record Null() implements JsonValue {
    }

    /** Builds an {@link Obj} with its members in the order they are put. */
    final class ObjBuilder {

        private final LinkedHashMap<String, JsonValue> members = new LinkedHashMap<>();

        private ObjBuilder() {
        }

        /**
         * Puts a member.
         *
         * @param key the name
         * @param value the value
         * @return this builder
         */
        public ObjBuilder put(String key, JsonValue value) {
            members.put(Objects.requireNonNull(key, "key"), Objects.requireNonNull(value, "value"));
            return this;
        }

        /**
         * Puts a string member.
         *
         * @param key the name
         * @param value the text
         * @return this builder
         */
        public ObjBuilder put(String key, String value) {
            return put(key, JsonValue.of(value));
        }

        /**
         * Puts a number member.
         *
         * @param key the name
         * @param value the number
         * @return this builder
         */
        public ObjBuilder put(String key, long value) {
            return put(key, JsonValue.of(value));
        }

        /**
         * Puts a number member; a non-finite value is written as {@code null}.
         *
         * @param key the name
         * @param value the number
         * @return this builder
         */
        public ObjBuilder put(String key, double value) {
            return put(key, JsonValue.of(value));
        }

        /**
         * Puts a boolean member.
         *
         * @param key the name
         * @param value the flag
         * @return this builder
         */
        public ObjBuilder put(String key, boolean value) {
            return put(key, JsonValue.of(value));
        }

        /**
         * Puts an array of strings.
         *
         * @param key the name
         * @param values the strings
         * @return this builder
         */
        public ObjBuilder putStrings(String key, List<String> values) {
            List<JsonValue> elements = new ArrayList<>(values.size());
            values.forEach(value -> elements.add(JsonValue.of(value)));
            return put(key, new Arr(elements));
        }

        /**
         * The object.
         *
         * @return the built object
         */
        public Obj build() {
            return new Obj(members);
        }
    }
}
