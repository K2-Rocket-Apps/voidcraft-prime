package dev.voidcraft.model.shield;

import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;

/**
 * One face of the debug visualisation: derived from geometry and the current frame, never stored
 * as authoritative region assignment.
 *
 * @param region the face
 * @param modelCentre the face centre in model space
 * @param worldCentre the same point in world space
 * @param worldOutward the outward axis on world axes
 */
public record ShieldDebugFace(
        ShieldRegion region,
        ModelPoint modelCentre,
        WorldPoint worldCentre,
        WorldVector worldOutward) {

    public ShieldDebugFace {
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(modelCentre, "modelCentre");
        Objects.requireNonNull(worldCentre, "worldCentre");
        Objects.requireNonNull(worldOutward, "worldOutward");
    }

    /**
     * The outward axis in model space, equal to {@link ShieldRegion#outwardAxis()}.
     *
     * @return the model-space outward vector
     */
    public ModelVector modelOutward() {
        return region.outwardAxis();
    }
}
