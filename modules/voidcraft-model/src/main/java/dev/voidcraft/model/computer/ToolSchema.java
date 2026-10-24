package dev.voidcraft.model.computer;

import dev.voidcraft.model.json.JsonValue;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Builds a tool's argument schema and checks arguments against it (ADR-0136 D5).
 *
 * <p>One small subset of JSON Schema, the subset every provider in ADR-0136 D10 accepts as a function's parameters:
 * an object of named properties, each a string (optionally one of an enumeration, with a maximum length), an integer
 * or a number (each optionally bounded), or a boolean; a list of required properties; and no other properties. The
 * same schema the client sends a model is the one the server enforces, so a model cannot be told one thing and held
 * to another, and a call the model invents outside it is refused with the field named.
 */
public final class ToolSchema {

    private final Map<String, JsonValue.Obj> properties = new LinkedHashMap<>();
    private final Set<String> required = new LinkedHashSet<>();

    private ToolSchema() {
    }

    /**
     * A schema with no properties yet.
     *
     * @return a fresh builder
     */
    public static ToolSchema object() {
        return new ToolSchema();
    }

    /**
     * A schema that takes no arguments.
     *
     * @return the empty object schema
     */
    public static JsonValue.Obj none() {
        return object().build();
    }

    /**
     * A free-text property.
     *
     * @param name the property
     * @param description what it is
     * @param maxLength its longest value
     * @param mandatory whether it must be given
     * @return this builder
     */
    public ToolSchema string(String name, String description, int maxLength, boolean mandatory) {
        if (maxLength <= 0) {
            throw new IllegalArgumentException("maxLength must be positive");
        }
        return add(name, JsonValue.object().put("type", "string").put("description", description)
                .put("maxLength", maxLength).build(), mandatory);
    }

    /**
     * A property that must be one of a fixed set of words.
     *
     * @param name the property
     * @param description what it is
     * @param values the permitted words
     * @param mandatory whether it must be given
     * @return this builder
     */
    public ToolSchema choice(String name, String description, List<String> values, boolean mandatory) {
        if (values.isEmpty()) {
            throw new IllegalArgumentException("a choice needs at least one value");
        }
        return add(name, JsonValue.object().put("type", "string").put("description", description)
                .putStrings("enum", values).build(), mandatory);
    }

    /**
     * A whole-number property.
     *
     * @param name the property
     * @param description what it is
     * @param minimum its least value
     * @param maximum its greatest value
     * @param mandatory whether it must be given
     * @return this builder
     */
    public ToolSchema integer(String name, String description, long minimum, long maximum, boolean mandatory) {
        if (minimum > maximum) {
            throw new IllegalArgumentException("minimum must not exceed maximum");
        }
        return add(name, JsonValue.object().put("type", "integer").put("description", description)
                .put("minimum", minimum).put("maximum", maximum).build(), mandatory);
    }

    /**
     * A real-number property.
     *
     * @param name the property
     * @param description what it is
     * @param minimum its least value
     * @param maximum its greatest value
     * @param mandatory whether it must be given
     * @return this builder
     */
    public ToolSchema number(String name, String description, double minimum, double maximum, boolean mandatory) {
        if (!(minimum <= maximum) || !Double.isFinite(minimum) || !Double.isFinite(maximum)) {
            throw new IllegalArgumentException("number bounds must be finite and ordered");
        }
        return add(name, JsonValue.object().put("type", "number").put("description", description)
                .put("minimum", minimum).put("maximum", maximum).build(), mandatory);
    }

    /**
     * A true-or-false property.
     *
     * @param name the property
     * @param description what it is
     * @param mandatory whether it must be given
     * @return this builder
     */
    public ToolSchema bool(String name, String description, boolean mandatory) {
        return add(name, JsonValue.object().put("type", "boolean").put("description", description).build(),
                mandatory);
    }

    /**
     * The schema.
     *
     * @return the object schema
     */
    public JsonValue.Obj build() {
        JsonValue.ObjBuilder props = JsonValue.object();
        properties.forEach(props::put);
        return JsonValue.object()
                .put("type", "object")
                .put("properties", props.build())
                .putStrings("required", List.copyOf(required))
                .put("additionalProperties", false)
                .build();
    }

    private ToolSchema add(String name, JsonValue.Obj property, boolean mandatory) {
        Objects.requireNonNull(name, "name");
        if (!name.matches("[a-z][a-z0-9_]{0,31}") || properties.containsKey(name)) {
            throw new IllegalArgumentException("bad or duplicate property name: " + name);
        }
        properties.put(name, property);
        if (mandatory) {
            required.add(name);
        }
        return this;
    }

    /**
     * Checks arguments against a schema this class built.
     *
     * @param schema the tool's schema
     * @param arguments the arguments a caller sent
     * @return why they do not satisfy it, naming the field; empty when they do
     */
    public static Optional<String> violation(JsonValue.Obj schema, JsonValue.Obj arguments) {
        Objects.requireNonNull(schema, "schema");
        Objects.requireNonNull(arguments, "arguments");
        Map<String, JsonValue> declared = schema.get("properties")
                .filter(JsonValue.Obj.class::isInstance)
                .map(value -> ((JsonValue.Obj) value).members())
                .orElse(Map.of());
        for (String key : arguments.members().keySet()) {
            if (!declared.containsKey(key)) {
                return Optional.of("unexpected argument '" + key + "'");
            }
        }
        List<String> mandatory = new ArrayList<>();
        schema.get("required").filter(JsonValue.Arr.class::isInstance).ifPresent(list -> {
            for (JsonValue item : ((JsonValue.Arr) list).values()) {
                if (item instanceof JsonValue.Str str) {
                    mandatory.add(str.value());
                }
            }
        });
        for (String key : mandatory) {
            if (!arguments.members().containsKey(key)) {
                return Optional.of("missing argument '" + key + "'");
            }
        }
        for (Map.Entry<String, JsonValue> entry : arguments.members().entrySet()) {
            Optional<String> problem = check(entry.getKey(), (JsonValue.Obj) declared.get(entry.getKey()),
                    entry.getValue());
            if (problem.isPresent()) {
                return problem;
            }
        }
        return Optional.empty();
    }

    private static Optional<String> check(String key, JsonValue.Obj property, JsonValue value) {
        String type = property.string("type").orElse("");
        switch (type) {
            case "string" -> {
                if (!(value instanceof JsonValue.Str str)) {
                    return Optional.of("'" + key + "' must be a string");
                }
                Optional<JsonValue> choices = property.get("enum");
                if (choices.isPresent() && !((JsonValue.Arr) choices.get()).values().contains(str)) {
                    return Optional.of("'" + key + "' must be one of " + ((JsonValue.Arr) choices.get()).toJson());
                }
                Optional<BigDecimal> max = property.number("maxLength");
                if (max.isPresent() && str.value().length() > max.get().intValue()) {
                    return Optional.of("'" + key + "' is longer than " + max.get().intValue() + " characters");
                }
                return Optional.empty();
            }
            case "integer", "number" -> {
                if (!(value instanceof JsonValue.Num num)) {
                    return Optional.of("'" + key + "' must be a number");
                }
                BigDecimal n = num.value();
                if (type.equals("integer") && n.stripTrailingZeros().scale() > 0) {
                    return Optional.of("'" + key + "' must be a whole number");
                }
                Optional<BigDecimal> min = property.number("minimum");
                Optional<BigDecimal> max = property.number("maximum");
                if (min.isPresent() && n.compareTo(min.get()) < 0
                        || max.isPresent() && n.compareTo(max.get()) > 0) {
                    return Optional.of("'" + key + "' must be between " + min.map(BigDecimal::toPlainString)
                            .orElse("-inf") + " and " + max.map(BigDecimal::toPlainString).orElse("inf"));
                }
                return Optional.empty();
            }
            case "boolean" -> {
                return value instanceof JsonValue.Bool ? Optional.empty()
                        : Optional.of("'" + key + "' must be true or false");
            }
            default -> {
                return Optional.of("'" + key + "' has an unsupported schema type");
            }
        }
    }
}
