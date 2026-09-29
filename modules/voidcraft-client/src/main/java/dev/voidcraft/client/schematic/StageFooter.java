package dev.voidcraft.client.schematic;

import dev.voidcraft.client.schematic.SystemsDisplayLayout.Rect;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Where the few words along the bottom of the Master Systems Display's hologram go: the hull's status
 * note ("Scanning hull…", "Hull drawn at 2-block detail"), the deck the cutaway shows, and the controls
 * hint.
 *
 * <p>The note and the hint used to be drawn on the same line, the hint right-aligned over whatever the
 * note left, and on a narrow stage the two were printed on top of each other (the owner's screenshot of
 * the Cosco). Here every line is a row of its own or shares a row only when both fit side by side with a
 * gap between: the note sits on the bottom row, the deck above it, and the hint goes beside the note if it
 * fits, on a row of its own above them if the stage has room, and is left out otherwise. The footer never
 * takes more than half the stage, and what it takes ({@link #top}) is kept clear of the pinned alerts'
 * labels and the hologram's own tags.
 *
 * @param lines the lines placed, each inside the stage and none overlapping another
 * @param top the highest pixel row the footer uses; the stage's bottom when it places nothing
 */
public record StageFooter(List<Line> lines, int top) {

    /** A row's height: a line of text and its descent. */
    public static final int ROW = 10;

    /** The gap kept between the stage's side and a line. */
    public static final int PAD = 4;

    /** The least gap between two lines sharing a row. */
    public static final int GAP = 8;

    /** Which text a line holds. */
    public enum Slot {
        /** The hull's status note. */
        NOTE,
        /** The deck the cutaway shows. */
        DECK,
        /** The controls hint. */
        HINT
    }

    /**
     * One placed line.
     *
     * @param slot which text it is
     * @param x its left edge
     * @param y its top edge
     * @param width the width it may take: the caller cuts its text to this
     */
    public record Line(Slot slot, int x, int y, int width) {

        /** @return its right edge, exclusive */
        public int right() {
            return x + width;
        }

        /** @return its bottom edge, exclusive */
        public int bottom() {
            return y + ROW;
        }

        /**
         * @param other another line
         * @return whether the two share a pixel
         */
        public boolean overlaps(Line other) {
            return x < other.right() && other.x < right() && y < other.bottom() && other.y < bottom();
        }
    }

    public StageFooter {
        lines = List.copyOf(lines);
    }

    /**
     * Places the footer.
     *
     * @param stage the hologram's stage
     * @param noteWidth the status note's width in pixels, 0 when there is none
     * @param deckWidth the cutaway's deck line's width, 0 when there is none
     * @param hintWidth the hint's width, 0 when it is not to be shown
     * @return where each line goes
     */
    public static StageFooter place(Rect stage, int noteWidth, int deckWidth, int hintWidth) {
        Objects.requireNonNull(stage, "stage");
        int room = stage.width() - 2 * PAD;
        int rows = Math.max(0, stage.height() / 2 / ROW);
        List<Line> lines = new ArrayList<>();
        if (room <= 0 || rows == 0) {
            return new StageFooter(lines, stage.bottom());
        }
        int left = stage.x() + PAD;
        int row = 0;
        int bottomRowWidth = -1;
        for (Slot slot : new Slot[] {Slot.NOTE, Slot.DECK}) {
            int width = slot == Slot.NOTE ? noteWidth : deckWidth;
            if (width <= 0 || row >= rows) {
                continue;
            }
            int placed = Math.min(width, room);
            lines.add(new Line(slot, left, rowTop(stage, row), placed));
            if (row == 0) {
                bottomRowWidth = placed;
            }
            row++;
        }
        if (hintWidth > 0 && hintWidth <= room) {
            int x = stage.right() - PAD - hintWidth;
            if (bottomRowWidth < 0 || bottomRowWidth + GAP + hintWidth <= room) {
                lines.add(new Line(Slot.HINT, x, rowTop(stage, 0), hintWidth));
            } else if (row < rows) {
                lines.add(new Line(Slot.HINT, x, rowTop(stage, row), hintWidth));
            }
        }
        int top = stage.bottom();
        for (Line line : lines) {
            top = Math.min(top, line.y());
        }
        return new StageFooter(lines, top);
    }

    private static int rowTop(Rect stage, int row) {
        return stage.bottom() - ROW * (row + 1);
    }

    /**
     * @param slot a text
     * @return where it was placed, if it was
     */
    public java.util.Optional<Line> line(Slot slot) {
        for (Line line : lines) {
            if (line.slot() == slot) {
                return java.util.Optional.of(line);
            }
        }
        return java.util.Optional.empty();
    }
}
