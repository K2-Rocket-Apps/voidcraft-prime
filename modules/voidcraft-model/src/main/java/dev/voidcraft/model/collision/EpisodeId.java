package dev.voidcraft.model.collision;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import java.util.Objects;
import java.util.Optional;

/**
 * The stable, server-generated identity of one contact episode (Issue #647, A4; master plan section 5.4).
 *
 * <p>Nothing here is a Java object identity or a world position alone. The pair is ordered (A has the smaller ship
 * key; terrain is always B). {@code generation} is the collision book's boot generation, persisted and incremented on
 * every boot, and {@code ordinal} is that boot's episode counter, so two episodes never share an identity, a second
 * crash after separation is a new identity, and a physics step number that restarts at a new boot cannot collide with
 * one from an earlier boot. {@code firstCallback} is the physics callback of the first fact and {@code anchorA} the
 * ship-local cell of A that first touched, kept for the inspector and for C1's two-ship coordinator.
 *
 * @param dimension the dimension both participants were in
 * @param a the participant with the smaller ship key
 * @param b the other ship, or empty for terrain
 * @param generation the book's boot generation, one or more
 * @param ordinal the episode's number within its generation, one or more
 * @param firstCallback the physics callback of the first fact
 * @param anchorA A's ship-local cell at the first fact
 */
public record EpisodeId(DimensionKey dimension, ShipKey a, Optional<ShipKey> b, long generation, long ordinal,
        long firstCallback, BlockCell anchorA) {

    public EpisodeId {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(a, "a");
        Objects.requireNonNull(b, "b");
        Objects.requireNonNull(anchorA, "anchorA");
        if (generation <= 0 || ordinal <= 0 || firstCallback < 0) {
            throw new IllegalArgumentException("episode identity needs a positive generation and ordinal");
        }
        if (b.isPresent() && b.get().value() <= a.value()) {
            throw new IllegalArgumentException("episode participants must be ordered by ship key");
        }
    }

    /** @return the short form the inspector and causes print, {@code ce-<generation>-<ordinal>} */
    public String text() {
        return "ce-" + generation + "-" + ordinal;
    }

    /** @return whether B is terrain */
    public boolean terrain() {
        return b.isEmpty();
    }

    @Override
    public String toString() {
        return text();
    }
}
