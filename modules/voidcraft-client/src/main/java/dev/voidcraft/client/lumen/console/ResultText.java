package dev.voidcraft.client.lumen.console;

import dev.voidcraft.model.computer.LumenToolStatus;
import dev.voidcraft.model.json.JsonParser;
import dev.voidcraft.model.json.JsonValue;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A tool's answer as lines a player reads (ADR-0136 D13): the status in words, the server's explanation when it gave
 * one, then the body as indented {@code key: value} lines, bounded so one readout cannot flood the screen.
 */
public final class ResultText {

    /** The most lines one answer renders. */
    public static final int MAX_LINES = 40;

    /** The longest single value rendered. */
    public static final int MAX_VALUE_CHARS = 160;

    private ResultText() {
    }

    /**
     * @param status how the server answered
     * @param body its answer, one JSON object as text
     * @return the lines
     */
    public static List<String> lines(LumenToolStatus status, String body) {
        List<String> lines = new ArrayList<>();
        lines.add(word(status));
        JsonValue parsed;
        try {
            parsed = JsonParser.parse(body, JsonParser.Limits.DOCUMENT);
        } catch (JsonParser.JsonFormatException unreadable) {
            lines.add(cut(body));
            return lines;
        }
        if (parsed instanceof JsonValue.Obj obj) {
            obj.string("explanation").ifPresent(explanation -> lines.add(cut(explanation)));
            for (Map.Entry<String, JsonValue> member : obj.members().entrySet()) {
                if (member.getKey().equals("explanation")) {
                    continue;
                }
                render(member.getKey(), member.getValue(), 1, lines);
                if (lines.size() >= MAX_LINES) {
                    lines.add("  ...");
                    break;
                }
            }
        } else {
            render("value", parsed, 1, lines);
        }
        return lines.size() > MAX_LINES + 1 ? lines.subList(0, MAX_LINES + 1) : lines;
    }

    /**
     * @param status a status
     * @return it in words
     */
    public static String word(LumenToolStatus status) {
        return switch (status) {
            case OK -> "OK";
            case APPLIED -> "Done";
            case REFUSED -> "Refused";
            case INVALID_ARGUMENTS -> "Not understood";
            case UNAVAILABLE -> "Unavailable";
            case COMPUTER_OFFLINE -> "Computer offline";
            case NOT_ABOARD -> "Not aboard a ship";
            case RATE_LIMITED -> "Too many requests";
            case TIMED_OUT -> "No answer in time";
            case UNKNOWN_TOOL -> "Unknown tool";
            case DISABLED -> "Ship computer switched off on this server";
            case WRONG_COMPUTER -> "Meant for the ship you left; not done";
        };
    }

    private static void render(String key, JsonValue value, int depth, List<String> lines) {
        if (lines.size() >= MAX_LINES) {
            return;
        }
        String indent = "  ".repeat(depth);
        String label = key.replaceAll("([a-z])([A-Z])", "$1 $2").toLowerCase(Locale.ROOT);
        if (value instanceof JsonValue.Obj obj) {
            lines.add(indent + label + ":");
            for (Map.Entry<String, JsonValue> member : obj.members().entrySet()) {
                render(member.getKey(), member.getValue(), depth + 1, lines);
            }
        } else if (value instanceof JsonValue.Arr array) {
            if (array.values().stream().allMatch(item -> !(item instanceof JsonValue.Obj)
                    && !(item instanceof JsonValue.Arr))) {
                List<String> items = new ArrayList<>();
                array.values().forEach(item -> items.add(scalar(item)));
                lines.add(indent + label + ": " + cut(String.join(", ", items)));
            } else {
                lines.add(indent + label + ": " + array.values().size());
                int index = 1;
                for (JsonValue item : array.values()) {
                    render("#" + index++, item, depth + 1, lines);
                }
            }
        } else {
            lines.add(indent + label + ": " + cut(scalar(value)));
        }
    }

    private static String scalar(JsonValue value) {
        if (value instanceof JsonValue.Str str) {
            return str.value();
        }
        if (value instanceof JsonValue.Num num) {
            // Plain digits only for a sensible scale: a number from a server nobody vouches for may be 1e999.
            BigDecimal number = num.value().stripTrailingZeros();
            return Math.abs(number.scale()) <= 64 ? number.toPlainString() : number.toString();
        }
        if (value instanceof JsonValue.Bool bool) {
            return bool.value() ? "yes" : "no";
        }
        if (value instanceof JsonValue.Null) {
            return "none";
        }
        return value.toJson();
    }

    private static String cut(String text) {
        String flat = text.replaceAll("\\s+", " ").strip();
        return flat.length() > MAX_VALUE_CHARS ? flat.substring(0, MAX_VALUE_CHARS) + "..." : flat;
    }
}
