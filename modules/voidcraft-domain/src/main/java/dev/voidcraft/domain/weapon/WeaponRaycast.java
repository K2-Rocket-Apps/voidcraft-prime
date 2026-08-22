package dev.voidcraft.domain.weapon;

import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;
import java.util.Optional;

/**
 * A bounded ship-local ray march: walks whole-cell steps from an origin along a direction until it
 * finds a solid cell or exhausts its travel budget. No block is ever sampled beyond the caller's
 * {@code maxTravelCells}, matching every other bounded read in this codebase.
 */
public final class WeaponRaycast {

    private WeaponRaycast() {
    }

    /**
     * @param worldImpact the impact point in world space, for the {@code DamageRequest}
     * @param localImpact the impact point in ship-local space, for diagnostics/tests
     * @param cell the solid cell that was hit
     * @param travelledCells how many whole-cell steps the ray took before hitting
     */
    public record Hit(WorldPoint worldImpact, ModelPoint localImpact, BlockCell cell, int travelledCells) {
        public Hit {
            Objects.requireNonNull(worldImpact, "worldImpact");
            Objects.requireNonNull(localImpact, "localImpact");
            Objects.requireNonNull(cell, "cell");
        }
    }

    /**
     * Marches from {@code originModel} along {@code directionModel} in whole-cell steps.
     *
     * @param blocks the ship's block reads
     * @param ship the incarnation to sample against
     * @param frame this tick's ship-local-to-world transform, for the returned world point only
     * @param originModel the ray's ship-local starting point
     * @param directionModel the ray's ship-local direction; need not be unit length
     * @param maxTravelCells the longest the ray may travel, positive
     * @return the nearest solid hit, or empty when the ray exhausts its travel budget or a sample fails
     */
    public static Optional<Hit> cast(
            ShipBlockPort blocks,
            ShipHandle ship,
            ShipFrame frame,
            ModelPoint originModel,
            ModelVector directionModel,
            int maxTravelCells) {
        Objects.requireNonNull(blocks, "blocks");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(frame, "frame");
        Objects.requireNonNull(originModel, "originModel");
        Objects.requireNonNull(directionModel, "directionModel");
        if (maxTravelCells <= 0) {
            throw new IllegalArgumentException("maxTravelCells must be positive, got " + maxTravelCells);
        }
        double length = directionModel.length();
        if (length == 0.0) {
            throw new IllegalArgumentException("directionModel must not be the zero vector");
        }
        ModelVector step = directionModel.scaled(1.0 / length);
        for (int travelled = 1; travelled <= maxTravelCells; travelled++) {
            ModelPoint probe = originModel.plus(step.scaled(travelled));
            BlockCell cell = probe.containingCell();
            ShipResult<BlockSample> sample = blocks.sample(ship, cell);
            if (!sample.isAvailable()) {
                return Optional.empty();
            }
            if (sample.orElseThrow().solid()) {
                return Optional.of(new Hit(frame.toWorld(probe), probe, cell, travelled));
            }
        }
        return Optional.empty();
    }
}
