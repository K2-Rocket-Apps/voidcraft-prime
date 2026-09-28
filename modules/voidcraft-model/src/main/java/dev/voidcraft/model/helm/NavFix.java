package dev.voidcraft.model.helm;

import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;

/**
 * Where a navigation target is believed to be and how it is believed to be moving.
 *
 * <p>A belief, not a reading: it is the Helm seat's own contact estimate, snapped to the
 * uncertainty its sensors earned (ADR-0031), never the target's transform. An autopilot that
 * steered on the transform would fly to a point the seat was never told, and its closing distance
 * would be a range oracle.
 *
 * @param position the believed world position
 * @param velocity the believed world velocity, m/s
 */
public record NavFix(WorldPoint position, WorldVector velocity) {

    public NavFix {
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(velocity, "velocity");
    }
}
