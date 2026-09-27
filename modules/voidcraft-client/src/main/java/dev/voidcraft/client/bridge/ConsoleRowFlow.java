package dev.voidcraft.client.bridge;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.IntFunction;

/**
 * Lays a list of entries — each one or more lines of text — into a fixed number of rows of a fixed
 * width, so a console section never runs past its panel's edge or into the section below it.
 *
 * <p>An entry is shown whole or not at all — a contact's headline is never drawn without its facts
 * line under it — unless the first entry alone is taller than the section. Every line wider than
 * the section is cut and ends in an ellipsis. When entries are left over, the section's last row
 * says how many ("+2 more"), and the entries before it leave that row free.
 *
 * <p>Pure text arithmetic behind a {@link Measure}, so "nothing is wider than the panel" is a unit
 * test rather than a screenshot.
 */
public final class ConsoleRowFlow {

    /** What ends a line that was cut to fit. */
    public static final String ELLIPSIS = "…";

    private ConsoleRowFlow() {
    }

    /** How wide text is, and how to cut it to a width: the client font, in production. */
    public interface Measure {

        /**
         * @param text some text
         * @return its drawn width in pixels
         */
        int width(String text);

        /**
         * @param text some text
         * @param width the widest the result may be
         * @return the longest prefix of {@code text} no wider than {@code width}
         */
        String cut(String text, int width);
    }

    /**
     * Lays entries into rows.
     *
     * @param entries the entries in order, each one or more lines
     * @param maxRows the rows the section has; at least 1
     * @param width the widest a row may be, pixels
     * @param measure the font
     * @param more the row that says how many entries were left out, given that count
     * @return the rows to draw, top to bottom, never more than {@code maxRows}, none wider than
     *     {@code width}
     */
    public static List<String> flow(
            List<List<String>> entries, int maxRows, int width, Measure measure, IntFunction<String> more) {
        Objects.requireNonNull(entries, "entries");
        Objects.requireNonNull(measure, "measure");
        Objects.requireNonNull(more, "more");
        if (maxRows < 1) {
            throw new IllegalArgumentException("a section needs at least one row, got " + maxRows);
        }
        List<String> rows = new ArrayList<>();
        int shown = 0;
        for (List<String> entry : entries) {
            boolean last = shown == entries.size() - 1;
            // An entry that is not the last must leave a row free for the count of those after it.
            if (entry.size() + (last ? 0 : 1) > maxRows - rows.size()) {
                break;
            }
            for (String line : entry) {
                rows.add(fit(line, width, measure));
            }
            shown++;
        }
        if (shown == 0 && !entries.isEmpty()) {
            // Not even the first entry fits whole: as much of it as there is room for.
            int room = entries.size() > 1 ? maxRows - 1 : maxRows;
            List<String> first = entries.get(0);
            for (int i = 0; i < Math.min(first.size(), room); i++) {
                rows.add(fit(first.get(i), width, measure));
            }
            shown = room > 0 ? 1 : 0;
        }
        int left = entries.size() - shown;
        if (left > 0) {
            rows.add(fit(more.apply(left), width, measure));
        }
        return List.copyOf(rows);
    }

    /**
     * One line cut to a width, ending in {@link #ELLIPSIS} when anything was cut.
     *
     * @param line the line
     * @param width the widest it may be
     * @param measure the font
     * @return the line, or its longest prefix that fits with an ellipsis after it
     */
    public static String fit(String line, int width, Measure measure) {
        Objects.requireNonNull(line, "line");
        if (measure.width(line) <= width) {
            return line;
        }
        int room = width - measure.width(ELLIPSIS);
        if (room <= 0) {
            return "";
        }
        return measure.cut(line, room).stripTrailing() + ELLIPSIS;
    }
}
