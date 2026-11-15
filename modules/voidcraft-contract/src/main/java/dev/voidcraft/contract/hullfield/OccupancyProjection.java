package dev.voidcraft.contract.hullfield;

import java.util.List;
import java.util.Objects;
import java.util.OptionalLong;

/**
 * One player's own occupancy, as the server decides it (ADR-0148 D9, {@code voidcraft:ship_occupancy}): the ship
 * they are aboard and the ships whose field outline they may see. Sent only to the player it is about, whenever it
 * changes.
 *
 * @param aboard the engine id of the ship they are aboard, if any
 * @param outline the engine ids of the ships whose outline they may see from outside
 */
public record OccupancyProjection(OptionalLong aboard, List<Long> outline) {

    /** The most outline ships one answer carries. */
    public static final int MAX_OUTLINE = 8;

    public OccupancyProjection {
        Objects.requireNonNull(aboard, "aboard");
        outline = List.copyOf(Objects.requireNonNull(outline, "outline"));
        if (outline.size() > MAX_OUTLINE) {
            throw new IllegalArgumentException("too many outline ships");
        }
    }
}
