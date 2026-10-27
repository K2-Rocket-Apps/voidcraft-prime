package dev.voidcraft.client.lumen.console;

import dev.voidcraft.contract.computer.LumenToolEntry;
import dev.voidcraft.model.json.JsonParser;
import dev.voidcraft.model.json.JsonValue;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The ship computer's typed console (ADR-0136 D13): every tool, by name, with no model at all. It turns one typed line
 * into one tool call, so a player who never configures AI can still read every readout and give every order Lumen
 * could, through the same server checks.
 *
 * <p>Forms: {@code help}, {@code help <tool>}, {@code <tool>}, {@code <tool> key=value key="two words"},
 * {@code <tool> {"key": value}}, and {@code <tool> value} for a tool with exactly one required argument. A unique
 * prefix of a tool's name is enough. Values are typed from the tool's own schema; the server validates them again.
 */
public final class TypedConsole {

    /** The longest line accepted. */
    public static final int MAX_LINE_CHARS = 1_000;

    /** What one line asks for. */
    public sealed interface Parsed permits Parsed.Call, Parsed.Help, Parsed.Error {

        /**
         * One tool call.
         *
         * @param tool its name
         * @param arguments its arguments, one JSON object as text
         */
        record Call(String tool, String arguments) implements Parsed {
        }

        /**
         * Help text to show, sent nowhere.
         *
         * @param text the text
         */
        record Help(String text) implements Parsed {
        }

        /**
         * A line that could not be read, and why.
         *
         * @param message the reason
         */
        record Error(String message) implements Parsed {
        }
    }

    private TypedConsole() {
    }

    /**
     * Reads one line against the tools the server offers.
     *
     * @param line what was typed
     * @param tools the server's catalog
     * @return what it asks for
     */
    public static Parsed parse(String line, List<LumenToolEntry> tools) {
        Objects.requireNonNull(line, "line");
        Objects.requireNonNull(tools, "tools");
        String text = line.strip();
        if (text.startsWith("/")) {
            text = text.substring(1).strip();
        }
        if (text.isEmpty()) {
            return new Parsed.Error("Type a tool's name, or help.");
        }
        if (text.length() > MAX_LINE_CHARS) {
            return new Parsed.Error("That line is too long.");
        }
        int space = indexOfWhitespace(text);
        String word = (space < 0 ? text : text.substring(0, space)).toLowerCase(Locale.ROOT);
        String rest = space < 0 ? "" : text.substring(space).strip();
        if (word.equals("help") || word.equals("?")) {
            return rest.isEmpty() ? new Parsed.Help(overview(tools)) : find(rest, tools)
                    .<Parsed>map(tool -> new Parsed.Help(detail(tool)))
                    .orElseGet(() -> new Parsed.Error(unknown(rest, tools)));
        }
        Optional<LumenToolEntry> tool = find(word, tools);
        if (tool.isEmpty()) {
            return new Parsed.Error(unknown(word, tools));
        }
        JsonValue.Obj schema;
        try {
            schema = JsonParser.parseObject(tool.get().parametersJson(), JsonParser.Limits.DOCUMENT);
        } catch (JsonParser.JsonFormatException malformed) {
            return new Parsed.Error("The ship sent an unreadable description of " + tool.get().name() + ".");
        }
        try {
            return new Parsed.Call(tool.get().name(), arguments(rest, schema).toJson());
        } catch (IllegalArgumentException wrong) {
            return new Parsed.Error(wrong.getMessage() + " Type: help " + tool.get().name());
        }
    }

    /** The tool a word names: exactly, or by a unique prefix. */
    static Optional<LumenToolEntry> find(String word, List<LumenToolEntry> tools) {
        String name = word.strip().toLowerCase(Locale.ROOT);
        for (LumenToolEntry tool : tools) {
            if (tool.name().equals(name)) {
                return Optional.of(tool);
            }
        }
        List<LumenToolEntry> matches = new ArrayList<>();
        for (LumenToolEntry tool : tools) {
            if (tool.name().startsWith(name)) {
                matches.add(tool);
            }
        }
        return matches.size() == 1 ? Optional.of(matches.get(0)) : Optional.empty();
    }

    static JsonValue.Obj arguments(String rest, JsonValue.Obj schema) {
        if (rest.isEmpty()) {
            return JsonValue.object().build();
        }
        if (rest.startsWith("{")) {
            try {
                return JsonParser.parseObject(rest, JsonParser.Limits.ARGUMENTS);
            } catch (JsonParser.JsonFormatException malformed) {
                throw new IllegalArgumentException("That is not a JSON object.");
            }
        }
        Map<String, JsonValue.Obj> properties = properties(schema);
        List<String> words = split(rest);
        Map<String, JsonValue> values = new LinkedHashMap<>();
        List<String> required = required(schema);
        for (String word : words) {
            int equals = word.indexOf('=');
            String key;
            String value;
            if (equals > 0) {
                key = word.substring(0, equals).strip();
                value = word.substring(equals + 1);
            } else if (required.size() == 1 && words.size() == 1) {
                key = required.get(0);
                value = word;
            } else {
                throw new IllegalArgumentException("Give each value as name=value.");
            }
            JsonValue.Obj property = properties.get(key);
            if (property == null) {
                throw new IllegalArgumentException("There is no argument named '" + key + "'.");
            }
            values.put(key, typed(key, value, property));
        }
        return new JsonValue.Obj(values);
    }

    private static JsonValue typed(String key, String value, JsonValue.Obj property) {
        String type = property.string("type").orElse("string");
        switch (type) {
            case "integer":
                try {
                    return JsonValue.of(Long.parseLong(value.strip()));
                } catch (NumberFormatException notWhole) {
                    throw new IllegalArgumentException("'" + key + "' must be a whole number.");
                }
            case "number":
                try {
                    return new JsonValue.Num(new BigDecimal(value.strip()));
                } catch (NumberFormatException notNumber) {
                    throw new IllegalArgumentException("'" + key + "' must be a number.");
                }
            case "boolean":
                String word = value.strip().toLowerCase(Locale.ROOT);
                if (List.of("true", "yes", "on", "1").contains(word)) {
                    return JsonValue.TRUE;
                }
                if (List.of("false", "no", "off", "0").contains(word)) {
                    return JsonValue.FALSE;
                }
                throw new IllegalArgumentException("'" + key + "' must be true or false.");
            default:
                return JsonValue.of(value);
        }
    }

    /** Words, keeping double-quoted runs together: {@code text="all hands"} is one word. */
    static List<String> split(String text) {
        List<String> words = new ArrayList<>();
        StringBuilder word = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"') {
                quoted = !quoted;
            } else if (Character.isWhitespace(c) && !quoted) {
                if (word.length() > 0) {
                    words.add(word.toString());
                    word.setLength(0);
                }
            } else {
                word.append(c);
            }
        }
        if (quoted) {
            throw new IllegalArgumentException("A quote is not closed.");
        }
        if (word.length() > 0) {
            words.add(word.toString());
        }
        return words;
    }

    private static Map<String, JsonValue.Obj> properties(JsonValue.Obj schema) {
        Map<String, JsonValue.Obj> properties = new LinkedHashMap<>();
        if (schema.get("properties").orElse(JsonValue.NULL) instanceof JsonValue.Obj obj) {
            obj.members().forEach((name, value) -> {
                if (value instanceof JsonValue.Obj property) {
                    properties.put(name, property);
                }
            });
        }
        return properties;
    }

    private static List<String> required(JsonValue.Obj schema) {
        List<String> names = new ArrayList<>();
        if (schema.get("required").orElse(JsonValue.NULL) instanceof JsonValue.Arr array) {
            for (JsonValue value : array.values()) {
                if (value instanceof JsonValue.Str name) {
                    names.add(name.value());
                }
            }
        }
        return names;
    }

    static String overview(List<LumenToolEntry> tools) {
        StringBuilder out = new StringBuilder("Type a tool's name and its values, for example: helm_set_throttle 40."
                + " help <tool> describes one.\n");
        for (LumenToolEntry tool : tools) {
            out.append(tool.available() ? "  " : "  (") .append(tool.name()).append(tool.available() ? "" : ")")
                    .append('\n');
        }
        out.append("Tools in brackets are not available from this station now.");
        return out.toString();
    }

    static String detail(LumenToolEntry tool) {
        StringBuilder out = new StringBuilder(tool.name()).append(": ").append(tool.description());
        if (!tool.available()) {
            out.append("\nNot available now: ").append(tool.unavailableReason());
        }
        try {
            JsonValue.Obj schema = JsonParser.parseObject(tool.parametersJson(), JsonParser.Limits.DOCUMENT);
            List<String> required = required(schema);
            for (Map.Entry<String, JsonValue.Obj> property : properties(schema).entrySet()) {
                JsonValue.Obj p = property.getValue();
                out.append("\n  ").append(property.getKey()).append(" (").append(p.string("type").orElse("string"));
                if (p.get("enum").orElse(JsonValue.NULL) instanceof JsonValue.Arr choices) {
                    List<String> names = new ArrayList<>();
                    for (JsonValue choice : choices.values()) {
                        if (choice instanceof JsonValue.Str str) {
                            names.add(str.value());
                        }
                    }
                    out.append(": ").append(String.join(" | ", names));
                }
                out.append(required.contains(property.getKey()) ? ", required)" : ")");
                p.string("description").ifPresent(description -> out.append(" ").append(description));
            }
        } catch (JsonParser.JsonFormatException ignored) {
            // The description alone is still worth showing.
        }
        return out.toString();
    }

    private static String unknown(String word, List<LumenToolEntry> tools) {
        List<String> close = new ArrayList<>();
        for (LumenToolEntry tool : tools) {
            if (tool.name().contains(word.toLowerCase(Locale.ROOT))) {
                close.add(tool.name());
            }
        }
        return close.isEmpty() ? "No tool is named '" + word + "'. Type help."
                : "Which one: " + String.join(", ", close.subList(0, Math.min(6, close.size()))) + "?";
    }

    private static int indexOfWhitespace(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (Character.isWhitespace(text.charAt(i))) {
                return i;
            }
        }
        return -1;
    }
}
