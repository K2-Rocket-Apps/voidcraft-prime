package dev.voidcraft.model.component;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;

/**
 * A component's ship-local placement: the block cell it occupies and the forward axis it faces.
 *
 * <p>Position and orientation live in ship-local space. World-space answers are derived through
 * {@link ShipFrame} at the named conversion methods below, never stored. A transform change
 * therefore moves the component in the world without rewriting this value, which is the property
 * Issue #9's fake-ship fixture has to prove.
 *
 * <p>The forward vector is a free vector on ship axes. It must be finite and non-zero; it is not
 * silently normalised, matching {@link dev.voidcraft.model.space.Rotation}'s rule that repairing
 * a bad input hides the defect.
 *
 * @param cell the ship-local block cell the component occupies
 * @param forward the ship-local forward axis
 */
public record ComponentPlacement(BlockCell cell, ModelVector forward) {

    public ComponentPlacement {
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(forward, "forward");
        if (forward.length() == 0.0) {
            throw new IllegalArgumentException("component forward vector must be non-zero");
        }
    }

    /**
     * The model-space centre of the occupied cell.
     *
     * @return the cell centre in model space
     */
    public ModelPoint modelCentre() {
        return cell.centreInModel();
    }

    /**
     * This placement's current world-space position, via the ship's transform.
     *
     * @param frame the ship's current transform
     * @return the world point the cell centre occupies
     */
    public WorldPoint toWorld(ShipFrame frame) {
        Objects.requireNonNull(frame, "frame");
        return frame.toWorld(modelCentre());
    }

    /**
     * This placement's current world-space forward axis, via the ship's transform.
     *
     * @param frame the ship's current transform
     * @return the same direction on world axes
     */
    public WorldVector forwardInWorld(ShipFrame frame) {
        Objects.requireNonNull(frame, "frame");
        return frame.toWorld(forward);
    }
}
