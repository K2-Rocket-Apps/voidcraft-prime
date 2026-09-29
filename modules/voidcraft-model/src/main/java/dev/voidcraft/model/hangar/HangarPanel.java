package dev.voidcraft.model.hangar;

import java.util.List;
import java.util.Objects;

/**
 * What a hangar console shows the player who used it (ADR-0076), composed by the server when the
 * console is opened. A client gets nothing it could act on: a button is only an index into
 * {@link #actions()}, and every action is re-checked against authoritative state when pressed.
 *
 * @param bay the bay's name, at most {@value #MAX_LINE_LENGTH} characters
 * @param kind what the bay holds
 * @param state where the bay is
 * @param actions the actions its console offers, in button order
 * @param lines status lines, at most {@value #MAX_LINES}, each cut to {@value #MAX_LINE_LENGTH}
 *     characters
 */
public record HangarPanel(String bay, HangarCraftKind kind, HangarBayState state, List<HangarAction> actions,
        List<String> lines) {

    /** The most status lines a panel carries. */
    public static final int MAX_LINES = 6;

    /** The longest line, and the longest bay name, a panel carries; a longer one is cut. */
    public static final int MAX_LINE_LENGTH = 64;

    public HangarPanel {
        Objects.requireNonNull(bay, "bay");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(state, "state");
        actions = List.copyOf(actions);
        if (bay.isBlank() || bay.length() > MAX_LINE_LENGTH) {
            throw new IllegalArgumentException("a bay name is 1.." + MAX_LINE_LENGTH + " characters: '" + bay + "'");
        }
        if (lines.size() > MAX_LINES) {
            throw new IllegalArgumentException("a panel carries at most " + MAX_LINES + " lines, got " + lines.size());
        }
        lines = lines.stream().map(HangarPanel::cut).toList();
        if (!kind.actions().containsAll(actions)) {
            throw new IllegalArgumentException(kind + " bays do not offer " + actions);
        }
    }

    /**
     * A line cut to {@value #MAX_LINE_LENGTH} characters.
     *
     * @param line the line
     * @return the line, or its first {@value #MAX_LINE_LENGTH} characters
     */
    public static String cut(String line) {
        Objects.requireNonNull(line, "line");
        return line.length() <= MAX_LINE_LENGTH ? line : line.substring(0, MAX_LINE_LENGTH);
    }
}
