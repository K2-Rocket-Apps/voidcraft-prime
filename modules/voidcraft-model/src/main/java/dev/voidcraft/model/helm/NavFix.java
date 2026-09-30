package dev.voidcraft.model.helm;

import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;
import java.util.Optional;

/**
 * Where a navigation target is believed to be and how it is believed to be moving.
 *
 * <p>A belief, not a reading: it is the Helm seat's own contact estimate, snapped to the
 * uncertainty its sensors earned (ADR-0031), never the target's transform. An autopilot that
 * steered on the transform would fly to a point the seat was never told, and its closing distance
 * would be a range oracle.
 *
 * <p>Its hull (ADR-0095) is the box the target is fitted in, carried to the believed position: the
 * shape and attitude a seat that can navigate by a ship sees of her, so a standoff is flown from her
 * skin rather than from a point deep inside a capital hull. Its position error is the estimate's own.
 *
 * @param position the believed world position
 * @param velocity the believed world velocity, m/s
 * @param hull the target's hull box at the believed position, empty when nothing measures it
 */
public record NavFix(WorldPoint position, WorldVector velocity, Optional<HullBox> hull) {

    public NavFix {
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(velocity, "velocity");
        Objects.requireNonNull(hull, "hull");
    }

    /**
     * A fix with no hull: a point target, as every fix was before ADR-0095.
     *
     * @param position the believed world position
     * @param velocity the believed world velocity, m/s
     */
    public NavFix(WorldPoint position, WorldVector velocity) {
        this(position, velocity, Optional.empty());
    }
}
