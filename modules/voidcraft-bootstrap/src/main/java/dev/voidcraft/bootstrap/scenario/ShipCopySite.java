package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.bootstrap.devcommand.DevCommandException;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;

/**
 * Where a copy is looked for: beside the ship being copied, at a distance that clears her whole world box.
 *
 * <p>The arena survey measures from a point and tries the four directions at several distances ({@link ArenaSurveyor}).
 * A spawn measures from the player, which is why a player standing on the USS Cosco's bridge needs a ring 320 blocks
 * out. A copy measures from the ship it copies instead, and sizes its nearest ring from her actual world box: her
 * model-space extent carried through her current frame, so a hull turned on her side or her nose is boxed as she lies.
 * The survey still judges every candidate itself, refusing any that has a ship, an entity or unrealized space content
 * in it, so a ring that was too tight finds the original and moves outward to the next.
 *
 * <p>The copy is built unturned, as every spawn is: her blocks are exactly the source's, in the source's own ship-local
 * axes, but her world heading is a fresh ship's, not the source's.
 */
final class ShipCopySite {

    /** Blocks kept clear between the source's world box and the nearest edge of the copy's arena. */
    static final int CLEARANCE = 16;
    /** How much farther out each following ring lies, as a spawn's rings do (24, 96, 320). */
    private static final int[] FURTHER = {0, 72, 296};

    private final DimensionKey dimension;
    private final WorldPoint origin;
    private final int[] rings;

    private ShipCopySite(DimensionKey dimension, WorldPoint origin, int[] rings) {
        this.dimension = dimension;
        this.origin = origin;
        this.rings = rings;
    }

    /** @return the dimension the source is in, which the copy is built in */
    DimensionKey dimension() {
        return dimension;
    }

    /** @return the point to measure from: the middle of the source's world box, level with its lowest corner */
    WorldPoint origin() {
        return origin;
    }

    /** @return blocks between {@link #origin()} and each ring's nearest arena edge, nearest first */
    int[] rings() {
        return rings.clone();
    }

    /**
     * Measures the source.
     *
     * @param systems the production systems
     * @param original the ship to copy
     * @return where to look
     * @throws DevCommandException when the ship is not active, her frame or her blocks cannot be read now
     */
    static ShipCopySite of(ScenarioSystems systems, ShipKey original) {
        Objects.requireNonNull(systems, "systems");
        Objects.requireNonNull(original, "original");
        ShipResult<ShipHandle> handle = systems.directory().resolve(original);
        if (!handle.isAvailable()) {
            throw new DevCommandException("ship#" + original.value() + " is not usable: "
                    + handle.fault().orElseThrow().code());
        }
        ShipResult<ShipFrame> frame = systems.state().frameOf(handle.orElseThrow());
        if (!frame.isAvailable()) {
            throw new DevCommandException("ship#" + original.value() + " has no readable frame: "
                    + frame.fault().orElseThrow().code());
        }
        ShipResult<BlockRegion> extent = systems.blocks().extentOf(handle.orElseThrow());
        if (!extent.isAvailable()) {
            throw new DevCommandException("ship#" + original.value() + "'s blocks cannot be read now ("
                    + extent.fault().orElseThrow().code() + "); stand near her so her chunks load, and try again");
        }
        BlockRegion blocks = extent.orElseThrow();
        double minX = Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxZ = Double.NEGATIVE_INFINITY;
        for (int cx = 0; cx < 2; cx++) {
            for (int cy = 0; cy < 2; cy++) {
                for (int cz = 0; cz < 2; cz++) {
                    // A cell [x, x + 1): its far corner is one past the cell.
                    WorldPoint corner = frame.orElseThrow().toWorld(new ModelPoint(
                            cx == 0 ? blocks.min().x() : blocks.max().x() + 1.0,
                            cy == 0 ? blocks.min().y() : blocks.max().y() + 1.0,
                            cz == 0 ? blocks.min().z() : blocks.max().z() + 1.0));
                    minX = Math.min(minX, corner.x());
                    minY = Math.min(minY, corner.y());
                    minZ = Math.min(minZ, corner.z());
                    maxX = Math.max(maxX, corner.x());
                    maxZ = Math.max(maxZ, corner.z());
                }
            }
        }
        double reach = Math.max(maxX - minX, maxZ - minZ) / 2.0;
        int nearest = Math.max(ArenaSurveyor.GAP, (int) Math.ceil(reach) + CLEARANCE);
        int[] rings = new int[FURTHER.length];
        for (int i = 0; i < rings.length; i++) {
            rings[i] = nearest + FURTHER[i];
        }
        return new ShipCopySite(frame.orElseThrow().dimension(),
                new WorldPoint((minX + maxX) / 2.0, Math.floor(minY), (minZ + maxZ) / 2.0), rings);
    }
}
