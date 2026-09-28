package dev.voidcraft.model.transit;

import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;

/**
 * One pad a turbolift can take a rider to (Issue #281, ADR-0075).
 *
 * <p>A stop is named by its pad's component key, which is what a rider's choice is checked against;
 * the cell, deck and label are for showing it. None of it is ever read back from a client: the
 * server keeps the list it offered and a click only picks an index into it.
 *
 * @param padKey the pad's component key
 * @param cell the pad's ship-local cell
 * @param deck the deck number, 1 at the top of the ship
 * @param label what the car's panel calls it, at most {@value #MAX_LABEL_LENGTH} characters
 */
public record TurboliftStop(long padKey, BlockCell cell, int deck, String label) {

    /** The most stops one car lists: a panel's button ids are signed bytes, and 64 fit on two pages. */
    public static final int MAX_STOPS_PER_CAR = 64;

    /** The longest label a stop carries; a longer name is cut, never refused. */
    public static final int MAX_LABEL_LENGTH = 40;

    public TurboliftStop {
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(label, "label");
        if (padKey <= 0L) {
            throw new IllegalArgumentException("a pad key is positive, got " + padKey);
        }
        if (deck < 1) {
            throw new IllegalArgumentException("decks count from 1, got " + deck);
        }
        if (label.isBlank() || label.length() > MAX_LABEL_LENGTH) {
            throw new IllegalArgumentException("a stop label is 1.." + MAX_LABEL_LENGTH + " characters: '"
                    + label + "'");
        }
    }
}
