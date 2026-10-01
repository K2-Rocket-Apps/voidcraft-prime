package dev.voidcraft.client.viewscreen;

import java.util.List;
import java.util.Objects;
import java.util.function.ToIntFunction;

/**
 * The main viewscreen's two-line header, laid out (ADR-0078 D7): what the picture is on the first line
 * and the target read-out on the second, both on the left, and the Tactical badge at the right of the
 * first. Neither line ever reaches the badge's column: each is given the room left of it, less a gap,
 * and takes the fullest of its forms that fits there — a line drops its least important trailing fields
 * rather than run on — and is cut short with an ellipsis only when even its sparsest form does not fit.
 *
 * <p>The first live capture of a tracked, locked target showed why: the read-out ran the full width of
 * the picture, and on a panel seen at an angle its end lay across the badge. Widths come from the caller,
 * because only the renderer's font can measure translated text; the arithmetic here is pure.
 */
public final class ViewscreenStrip {

    /** The margin at either end of the strip. */
    public static final int MARGIN = 2;

    /** The clear gap between the end of a header line and the badge. */
    public static final int BADGE_GAP = 6;

    /** What a cut-short line ends with. */
    public static final String ELLIPSIS = "…";

    private ViewscreenStrip() {
    }

    /**
     * One header line as it will be drawn.
     *
     * @param text the text, trimmed
     * @param width its width, by the caller's measure
     * @param form which of the offered forms it is
     * @param shortened whether it had to be cut short with an ellipsis
     */
    public record Line(String text, int width, int form, boolean shortened) {

        public Line {
            Objects.requireNonNull(text, "text");
        }
    }

    /**
     * Where the badge's left edge sits.
     *
     * @param stripWidth the strip's width
     * @param badgeWidth the badge's width
     * @return its x
     */
    public static int badgeX(int stripWidth, int badgeWidth) {
        return stripWidth - MARGIN - Math.max(0, badgeWidth);
    }

    /**
     * How wide a header line may be: from the left margin to the gap before the badge.
     *
     * @param stripWidth the strip's width
     * @param badgeWidth the badge's width
     * @return the room, never negative
     */
    public static int room(int stripWidth, int badgeWidth) {
        return Math.max(0, badgeX(stripWidth, badgeWidth) - BADGE_GAP - MARGIN);
    }

    /**
     * Chooses a line: the first of its forms that fits the room, or the last cut short to fit.
     *
     * @param forms the line's forms, fullest first; at least one
     * @param room the room it has
     * @param width the font's width of a string
     * @return the line, whose width never exceeds the room
     */
    public static Line fit(List<String> forms, int room, ToIntFunction<String> width) {
        Objects.requireNonNull(forms, "forms");
        Objects.requireNonNull(width, "width");
        if (forms.isEmpty()) {
            throw new IllegalArgumentException("a line needs at least one form");
        }
        for (int index = 0; index < forms.size(); index++) {
            String text = forms.get(index).strip();
            int measured = width.applyAsInt(text);
            if (measured <= room) {
                return new Line(text, measured, index, false);
            }
        }
        int last = forms.size() - 1;
        String text = forms.get(last).strip();
        if (width.applyAsInt(ELLIPSIS) > room) {
            return new Line("", 0, last, true);
        }
        // The longest prefix that still fits with the ellipsis after it: a binary search, so a long line
        // is measured a handful of times, not once per character.
        int low = 0;
        int high = text.length();
        while (low < high) {
            int middle = (low + high + 1) >>> 1;
            if (width.applyAsInt(text.substring(0, middle).stripTrailing() + ELLIPSIS) <= room) {
                low = middle;
            } else {
                high = middle - 1;
            }
        }
        String cut = text.substring(0, low).stripTrailing() + ELLIPSIS;
        return new Line(cut, width.applyAsInt(cut), last, true);
    }
}
