package dev.voidcraft.client.lumen.ui;

import dev.voidcraft.client.lumen.ChatLog;
import dev.voidcraft.model.json.JsonParser;
import dev.voidcraft.model.json.JsonValue;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Lumen's chat log as a conversation a player reads (Issue #526): what was said is the conversation, and everything the
 * computer did along the way folds into one line each that opens to its detail.
 *
 * <ul>
 *   <li>The player's words and Lumen's answers are shown whole.</li>
 *   <li>A tool call and the ship's answer to it become one <em>activity</em> line, "autopilot order · follow, 80",
 *       with the ship's word for the outcome beside it ("Done", "Refused") and, when the ship refused, its reason
 *       under it. The arguments and the whole answer are its detail.</li>
 *   <li>A notice or an error is its first line, cut at a sentence when it is long; the rest is its detail. Nothing
 *       long, raw or multi-line is shown until the player opens it.</li>
 * </ul>
 *
 * <p>What the player asked for directly stays open: a tool they typed at the typed console, and the notice that
 * answers what they typed (its {@code help}). What the computer did on its own starts folded.
 *
 * <p>Pure: built from the log's entries, so the same log always reads the same.
 */
public final class ChatItems {

    /** The longest headline a notice or an error shows folded. */
    public static final int MAX_HEADLINE_CHARS = 140;

    /** The most argument values an activity line names. */
    public static final int MAX_VALUES = 3;

    /** The longest argument value an activity line names. */
    public static final int MAX_VALUE_CHARS = 24;

    /** The longest value a detail line shows, as {@code ResultText} cuts the ship's own. */
    public static final int MAX_DETAIL_CHARS = 160;

    private static final JsonParser.Limits ARGUMENTS = JsonParser.Limits.DOCUMENT;

    /** What an item is. */
    public enum Kind {
        /** The player's words. */
        YOU,
        /** Lumen's answer. */
        LUMEN,
        /** A tool call and the ship's answer. */
        ACTIVITY,
        /** Something the game says. */
        NOTICE,
        /** Something went wrong. */
        ERROR,
        /** A shipwide announcement. */
        ANNOUNCEMENT,
        /** An alert Lumen raised. */
        ALERT
    }

    /** How an activity ended. */
    public enum Outcome {
        /** Not an activity. */
        NONE,
        /** The ship has not answered yet. */
        PENDING,
        /** The ship did it, or answered the reading. */
        DONE,
        /** The ship refused it, or could not do it. */
        REFUSED,
        /** The request never reached the ship. */
        FAILED
    }

    /**
     * One item.
     *
     * @param kind what it is
     * @param headline the line shown while it is folded
     * @param note a second line shown folded: why the ship refused; empty for none
     * @param outcome how an activity ended
     * @param outcomeWord the ship's word for it, such as "Done"; empty while pending and for everything else
     * @param detail what opening it adds
     * @param serial the serial of the entry that began it, which keys whether the player opened it
     * @param open whether it starts open
     */
    public record Item(Kind kind, String headline, String note, Outcome outcome, String outcomeWord,
            List<String> detail, long serial, boolean open) {

        public Item {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(headline, "headline");
            Objects.requireNonNull(note, "note");
            Objects.requireNonNull(outcome, "outcome");
            Objects.requireNonNull(outcomeWord, "outcomeWord");
            detail = List.copyOf(detail);
        }

        /** @return whether it has detail to open */
        public boolean expandable() {
            return !detail.isEmpty();
        }
    }

    private ChatItems() {
    }

    /**
     * @param entries the log's entries, oldest first
     * @return the items, oldest first
     */
    public static List<Item> of(List<ChatLog.Entry> entries) {
        List<Draft> drafts = new ArrayList<>();
        ChatLog.Entry previous = null;
        for (ChatLog.Entry entry : entries) {
            switch (entry.kind()) {
                case YOU -> drafts.add(new Draft(Kind.YOU, entry.text(), entry.serial()));
                case LUMEN -> drafts.add(new Draft(Kind.LUMEN, entry.text(), entry.serial()));
                case ANNOUNCEMENT -> drafts.add(new Draft(Kind.ANNOUNCEMENT, entry.text(), entry.serial()));
                case ALERT -> drafts.add(new Draft(Kind.ALERT, entry.text(), entry.serial()));
                case TOOL -> drafts.add(tool(entry, previous));
                case RESULT -> result(entry, drafts);
                case ERROR -> error(entry, drafts);
                case NOTICE -> drafts.add(folded(Kind.NOTICE, entry,
                        previous != null && previous.kind() == ChatLog.Kind.YOU));
                default -> { }
            }
            previous = entry;
        }
        List<Item> items = new ArrayList<>();
        drafts.forEach(draft -> items.add(draft.item()));
        return List.copyOf(items);
    }

    /**
     * @param items the conversation's items
     * @return whether the ship has yet to answer a tool call among the last few, so the computer is executing
     */
    public static boolean executing(List<Item> items) {
        for (int index = items.size() - 1; index >= Math.max(0, items.size() - 8); index--) {
            if (items.get(index).outcome() == Outcome.PENDING) {
                return true;
            }
        }
        return false;
    }

    private static Draft tool(ChatLog.Entry entry, ChatLog.Entry previous) {
        String text = entry.text();
        int space = text.indexOf(' ');
        String tool = space < 0 ? text : text.substring(0, space);
        String arguments = space < 0 ? "" : text.substring(space + 1).strip();
        Draft draft = new Draft(Kind.ACTIVITY, summary(tool, arguments), entry.serial());
        draft.tool = tool;
        draft.outcome = Outcome.PENDING;
        draft.detail.addAll(argumentLines(arguments));
        draft.open = typed(previous, tool);
        return draft;
    }

    private static void result(ChatLog.Entry entry, List<Draft> drafts) {
        String text = entry.text();
        int colon = text.indexOf(": ");
        String tool = colon < 0 ? text : text.substring(0, colon);
        String word = colon < 0 ? "" : text.substring(colon + 2).strip();
        Draft draft = pending(drafts, tool);
        if (draft == null) {
            draft = new Draft(Kind.ACTIVITY, words(tool), entry.serial());
            draft.tool = tool;
            drafts.add(draft);
        }
        draft.outcome = word.equals("OK") || word.equals("Done") ? Outcome.DONE : Outcome.REFUSED;
        draft.outcomeWord = word;
        List<String> answer = entry.detail();
        if (draft.outcome == Outcome.REFUSED && !answer.isEmpty() && !answer.get(0).startsWith(" ")) {
            draft.note = cut(answer.get(0), MAX_HEADLINE_CHARS);
        }
        if (!draft.detail.isEmpty() || !answer.isEmpty()) {
            draft.detail.add("answer: " + word);
        }
        draft.detail.addAll(answer);
    }

    private static void error(ChatLog.Entry entry, List<Draft> drafts) {
        String text = entry.text();
        int colon = text.indexOf(": ");
        if (colon > 0) {
            Draft draft = pending(drafts, text.substring(0, colon));
            if (draft != null) {
                draft.outcome = Outcome.FAILED;
                draft.outcomeWord = "Failed";
                draft.note = cut(text.substring(colon + 2), MAX_HEADLINE_CHARS);
                draft.detail.add("answer: " + text.substring(colon + 2));
                draft.detail.addAll(entry.detail());
                return;
            }
        }
        drafts.add(folded(Kind.ERROR, entry, false));
    }

    private static Draft folded(Kind kind, ChatLog.Entry entry, boolean open) {
        String text = entry.text().strip();
        String headline = headline(text);
        Draft draft = new Draft(kind, headline, entry.serial());
        if (!headline.equals(text)) {
            draft.detail.addAll(List.of(text.split("\\R")));
        }
        draft.detail.addAll(entry.detail());
        draft.open = open;
        return draft;
    }

    private static Draft pending(List<Draft> drafts, String tool) {
        for (int index = drafts.size() - 1; index >= 0; index--) {
            Draft draft = drafts.get(index);
            if (draft.outcome == Outcome.PENDING && draft.tool.equals(tool)) {
                return draft;
            }
        }
        return null;
    }

    /** Whether a tool call is the one the player typed at the typed console: its name begins with their first word. */
    private static boolean typed(ChatLog.Entry previous, String tool) {
        if (previous == null || previous.kind() != ChatLog.Kind.YOU) {
            return false;
        }
        String said = previous.text().strip();
        if (said.startsWith("/")) {
            said = said.substring(1);
        }
        int end = 0;
        while (end < said.length() && !Character.isWhitespace(said.charAt(end)) && said.charAt(end) != '{') {
            end++;
        }
        String first = said.substring(0, end).toLowerCase(Locale.ROOT);
        return !first.isEmpty() && tool.toLowerCase(Locale.ROOT).startsWith(first);
    }

    /**
     * @param tool a tool's name
     * @param arguments its arguments as JSON text
     * @return the tool in words, with the first few values it was given: "autopilot order · follow, 80"
     */
    public static String summary(String tool, String arguments) {
        List<String> values = new ArrayList<>();
        JsonValue.Obj parsed = parse(arguments);
        if (parsed != null) {
            for (Map.Entry<String, JsonValue> member : parsed.members().entrySet()) {
                if (values.size() >= MAX_VALUES) {
                    break;
                }
                JsonValue value = member.getValue();
                if (value instanceof JsonValue.Bool bool) {
                    if (bool.value()) {
                        values.add(member.getKey().replace('_', ' '));
                    }
                } else if (!(value instanceof JsonValue.Obj) && !(value instanceof JsonValue.Arr)
                        && !(value instanceof JsonValue.Null)) {
                    values.add(cut(scalar(value), MAX_VALUE_CHARS));
                }
            }
        }
        return words(tool) + (values.isEmpty() ? "" : " · " + String.join(", ", values));
    }

    private static List<String> argumentLines(String arguments) {
        List<String> lines = new ArrayList<>();
        JsonValue.Obj parsed = parse(arguments);
        if (parsed == null) {
            if (!arguments.isBlank() && !arguments.equals("{}")) {
                lines.add("asked: " + cut(arguments, MAX_DETAIL_CHARS));
            }
            return lines;
        }
        for (Map.Entry<String, JsonValue> member : parsed.members().entrySet()) {
            JsonValue value = member.getValue();
            String shown = value instanceof JsonValue.Obj || value instanceof JsonValue.Arr ? value.toJson()
                    : scalar(value);
            lines.add(member.getKey().replace('_', ' ') + ": " + cut(shown, MAX_DETAIL_CHARS));
        }
        return lines;
    }

    private static JsonValue.Obj parse(String arguments) {
        if (arguments.isBlank()) {
            return null;
        }
        try {
            return JsonParser.parseObject(arguments, ARGUMENTS);
        } catch (JsonParser.JsonFormatException | RuntimeException unreadable) {
            return null;
        }
    }

    private static String scalar(JsonValue value) {
        if (value instanceof JsonValue.Str str) {
            return str.value();
        }
        if (value instanceof JsonValue.Num num) {
            BigDecimal number = num.value().stripTrailingZeros();
            return Math.abs(number.scale()) <= 64 ? number.toPlainString() : number.toString();
        }
        if (value instanceof JsonValue.Bool bool) {
            return bool.value() ? "yes" : "no";
        }
        return value.toJson();
    }

    /**
     * @param tool a tool's name
     * @return it in words: {@code helm_set_throttle} is "helm set throttle"
     */
    public static String words(String tool) {
        return tool.replace('_', ' ').strip();
    }

    /**
     * @param text a notice or an error
     * @return its first line, cut at a sentence or a word when it is longer than {@link #MAX_HEADLINE_CHARS}
     */
    public static String headline(String text) {
        String first = text.strip().split("\\R", 2)[0].strip();
        if (first.length() <= MAX_HEADLINE_CHARS) {
            return first;
        }
        int sentence = first.lastIndexOf(". ", MAX_HEADLINE_CHARS - 1);
        if (sentence >= 40) {
            return first.substring(0, sentence + 1);
        }
        return cut(first, MAX_HEADLINE_CHARS);
    }

    private static String cut(String text, int max) {
        String flat = text.replaceAll("\\s+", " ").strip();
        if (flat.length() <= max) {
            return flat;
        }
        int space = flat.lastIndexOf(' ', max - 1);
        return (space >= max / 2 ? flat.substring(0, space) : flat.substring(0, max - 1)) + "…";
    }

    /** An item being built: an activity is opened by its call and finished by the ship's answer. */
    private static final class Draft {
        final Kind kind;
        final String headline;
        final long serial;
        final List<String> detail = new ArrayList<>();
        String tool = "";
        String note = "";
        Outcome outcome = Outcome.NONE;
        String outcomeWord = "";
        boolean open;

        Draft(Kind kind, String headline, long serial) {
            this.kind = kind;
            this.headline = headline;
            this.serial = serial;
        }

        Item item() {
            return new Item(kind, headline, note, outcome, outcomeWord, detail, serial, open);
        }
    }
}
