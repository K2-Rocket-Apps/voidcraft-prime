package dev.voidcraft.application.gravity;

import dev.voidcraft.domain.gravity.ArtificialGravity;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;

/**
 * Whether one crew member stands in their ship's artificial gravity (ADR-0079).
 *
 * <p>Two things must both hold, because a field's reach is not the same as being aboard:
 * <ol>
 *   <li>their feet, carried into the ship's own frame, are inside a live generator's field; and</li>
 *   <li>a solid block of that ship is under those feet, within {@value #DECK_SEARCH_CELLS} cells
 *       along the ship's own down.</li>
 * </ol>
 * The second is ADR-0006's claim-is-not-occupancy rule applied to gravity. A player hovering
 * beside a hull, within a generator's radius but over nothing, stays under the world's gravity.
 *
 * <p>The feet are found from the eye, not from the entity's position. A player the field holds
 * stands along the ship's up, so their eye is {@code eyeHeight} above their feet in ship space,
 * whatever the ship's attitude. The entity position the platform reports is the world point below
 * that eye along the world's up, which is only the same point while the ship is level.
 *
 * <p>A read. It moves nobody, and one question costs at most {@value #DECK_SEARCH_CELLS} + 1 block
 * samples and one pass over that ship's generators.
 */
public final class CrewGravityService {

    /** How far below the feet, along the ship's down, a deck is looked for. */
    public static final int DECK_SEARCH_CELLS = 3;

    private final ShipStatePort state;
    private final ShipBlockPort blocks;
    private final ArtificialGravity gravity;

    /**
     * @param state the ship's live frame
     * @param blocks the ship's blocks, for the deck under the feet
     * @param gravity where each ship's field reaches
     */
    public CrewGravityService(ShipStatePort state, ShipBlockPort blocks, ArtificialGravity gravity) {
        this.state = Objects.requireNonNull(state, "state");
        this.blocks = Objects.requireNonNull(blocks, "blocks");
        this.gravity = Objects.requireNonNull(gravity, "gravity");
    }

    /**
     * Whether a crew member aboard a ship is held by its gravity.
     *
     * @param ship the ship the platform says is carrying them
     * @param eye their eye, in world space
     * @param eyeHeight how far their eye is above their feet
     * @return true when their feet are in a live field and over that ship's deck
     */
    public boolean held(ShipHandle ship, WorldPoint eye, double eyeHeight) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(eye, "eye");
        ShipResult<ShipFrame> frame = state.frameOf(ship);
        if (!frame.isAvailable()) {
            return false;
        }
        ModelPoint localEye = frame.orElseThrow().toModel(eye);
        ModelPoint feet = new ModelPoint(localEye.x(), localEye.y() - eyeHeight / frame.orElseThrow().scale(),
                localEye.z());
        return heldAt(ship, feet);
    }

    /**
     * Whether a crew member whose feet the server has just put at a point of the ship's own frame
     * (a turbolift arrival) stands in its gravity there.
     *
     * @param ship the ship
     * @param feet their feet, in the ship's own frame
     * @return true when those feet are in a live field and over that ship's deck
     */
    public boolean heldAt(ShipHandle ship, ModelPoint feet) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(feet, "feet");
        if (gravity.sourceAt(ship.ship(), feet).isEmpty()) {
            return false;
        }
        return overDeck(ship, feet);
    }

    private boolean overDeck(ShipHandle ship, ModelPoint feet) {
        int x = (int) Math.floor(feet.x());
        int y = (int) Math.floor(feet.y());
        int z = (int) Math.floor(feet.z());
        for (int below = 0; below <= DECK_SEARCH_CELLS; below++) {
            ShipResult<BlockSample> sample = blocks.sample(ship, new BlockCell(x, y - below, z));
            if (sample.isAvailable() && sample.orElseThrow().solid()) {
                return true;
            }
        }
        return false;
    }
}
