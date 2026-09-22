package dev.voidcraft.client.lock;

import dev.voidcraft.client.lock.LockIndicatorPresentation.Readout;
import java.util.List;
import java.util.Objects;

/**
 * How many lock rows a bounded panel shows, and how many it has to say it left out.
 *
 * <p>The corner HUD draws down an unbounded screen edge and needs none of this. A console panel is
 * a fixed rectangle, and a seat may hold up to {@code LockProjection.MAXIMUM_PER_OBSERVER} locks
 * whose rows are not all the same height — a lock with a reason and an interference marker is two
 * lines taller than a clean one. Deciding what fits is therefore a real decision, and it lives
 * here, beside the row heights it is made from, rather than inside a screen nothing can test.
 *
 * <p><b>Rows keep their published order and are never half-drawn.</b> Filling is greedy from the
 * top and stops at the first row that would not fit whole, so a panel never shows a later lock in
 * place of an earlier one, and never clips one against its own border. Whatever is left over is
 * reported as a count rather than dropped in silence: a Tactical operator who cannot see a lock
 * must at least know it is there.
 */
public final class LockPanel {

    /** Height of the line that reports the rows a panel could not fit. */
    public static final int OVERFLOW_HEIGHT = 10;

    /** The panel's section heading, above the rows. */
    public static final String HEADING_KEY = "voidcraft.lock.panel.heading";

    /** The line a panel shows when this seat holds no locks at all. */
    public static final String EMPTY_KEY = "voidcraft.lock.panel.none";

    /** The line reporting the rows that did not fit; takes {@link Plan#hidden()}. */
    public static final String OVERFLOW_KEY = "voidcraft.lock.panel.more";

    private LockPanel() {
    }

    /**
     * What a panel of a given height can show.
     *
     * @param shown how many rows to draw, from the top of the published list
     * @param hidden how many rows did not fit; the overflow line reports this count
     * @param usedHeight the height the drawn rows and the overflow line take together, never more
     *     than the height the plan was made for
     */
    public record Plan(int shown, int hidden, int usedHeight) {

        /** @throws IllegalArgumentException if any count is negative */
        public Plan {
            if (shown < 0 || hidden < 0 || usedHeight < 0) {
                throw new IllegalArgumentException(
                        "negative plan: shown=" + shown + " hidden=" + hidden + " usedHeight=" + usedHeight);
            }
        }

        /**
         * Whether the panel has to report locks it could not fit.
         *
         * @return true when at least one row was left out
         */
        public boolean overflowed() {
            return hidden > 0;
        }

        /**
         * Whether there was nothing to show in the first place.
         *
         * @return true only when the seat holds no locks at all
         */
        public boolean noLocks() {
            return shown == 0 && hidden == 0;
        }
    }

    /**
     * Plans a panel.
     *
     * <p>When everything fits, it all draws. When it does not, one line is reserved for the
     * overflow count before the rows are fitted, because the count itself needs room: a panel that
     * filled itself to the border and then drew "3 more" over its own edge would be reporting the
     * truth illegibly. A panel too short for even that line shows nothing and reports every row as
     * hidden, so the caller can decide what to do with a space it cannot use.
     *
     * @param readouts the published locks, in the order the server sent them
     * @param availableHeight the height the panel has for them, in scaled GUI pixels
     * @return the plan
     * @throws NullPointerException if {@code readouts} or any element is null
     */
    public static Plan plan(List<Readout> readouts, int availableHeight) {
        Objects.requireNonNull(readouts, "readouts");
        int total = readouts.size();
        if (total == 0) {
            return new Plan(0, 0, 0);
        }
        int fullHeight = 0;
        for (Readout readout : readouts) {
            fullHeight += LockIndicatorLayout.rowHeight(Objects.requireNonNull(readout, "readout"));
        }
        if (fullHeight <= availableHeight) {
            return new Plan(total, 0, fullHeight);
        }
        int budget = availableHeight - OVERFLOW_HEIGHT;
        if (budget < 0) {
            return new Plan(0, total, 0);
        }
        int used = 0;
        int shown = 0;
        for (Readout readout : readouts) {
            int height = LockIndicatorLayout.rowHeight(readout);
            if (used + height > budget) {
                break;
            }
            used += height;
            shown++;
        }
        return new Plan(shown, total - shown, used + OVERFLOW_HEIGHT);
    }
}
