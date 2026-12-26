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
 * <p>Its outline (ADR-0095 Amendment 1) is the target's silhouette as the seat has been shown it (ADR-0134),
 * about the same box: what a circle round a big hull is drawn round, since her box is mostly empty space.
 *
 * @param position the believed world position
 * @param velocity the believed world velocity, m/s
 * @param hull the target's hull box at the believed position, empty when nothing measures it
 * @param outline the target's shell as the seat was shown it, about {@code hull}; empty when it was not shown one
 */
public record NavFix(WorldPoint position, WorldVector velocity, Optional<HullBox> hull,
        Optional<HullOutline> outline) {

    public NavFix {
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(velocity, "velocity");
        Objects.requireNonNull(hull, "hull");
        Objects.requireNonNull(outline, "outline");
        if (outline.isPresent() && hull.isEmpty()) {
            throw new IllegalArgumentException("an outline is about a hull box, and there is none");
        }
    }

    /**
     * A fix with a hull and no outline, as every fix was before ADR-0095 Amendment 1.
     *
     * @param position the believed world position
     * @param velocity the believed world velocity, m/s
     * @param hull the target's hull box at the believed position, empty when nothing measures it
     */
    public NavFix(WorldPoint position, WorldVector velocity, Optional<HullBox> hull) {
        this(position, velocity, hull, Optional.empty());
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
