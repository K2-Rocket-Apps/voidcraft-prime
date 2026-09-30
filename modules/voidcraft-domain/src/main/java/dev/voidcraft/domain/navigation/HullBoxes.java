package dev.voidcraft.domain.navigation;

import dev.voidcraft.domain.sensor.ShieldSnapshotSource;
import dev.voidcraft.model.helm.HullBox;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ShipFrame;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * Where a ship's hull is, as the box it is fitted in (ADR-0095).
 *
 * <p>Voidcraft has no per-ship hull extent of its own; the shield field box is the modelled volume Issue
 * #20 already fits to a hull, and {@code HullExtentSource} measures a contact's size from it for the same
 * reason. A ship with no shield bank has no box, and a standoff from it is measured from its believed
 * position, as every standoff was before this port.
 */
@FunctionalInterface
public interface HullBoxes {

    /** Nothing is measured: every standoff from a point. */
    HullBoxes NONE = ship -> Optional.empty();

    /**
     * One ship's hull box where it is now.
     *
     * @param ship the ship
     * @return its box in the world, empty when nothing measures it
     */
    Optional<HullBox> hullOf(ShipKey ship);

    /**
     * The production binding: the shield field box, placed by the ship's frame.
     *
     * @param shields read-only shield banks
     * @param frames each active ship's frame this tick
     * @return the source
     */
    static HullBoxes ofShields(ShieldSnapshotSource shields, Function<ShipKey, Optional<ShipFrame>> frames) {
        Objects.requireNonNull(shields, "shields");
        Objects.requireNonNull(frames, "frames");
        return ship -> shields.snapshotOf(ship).flatMap(snapshot -> frames.apply(ship).map(frame -> HullBox.of(
                frame, snapshot.geometry().origin(), snapshot.geometry().halfExtents())));
    }
}
