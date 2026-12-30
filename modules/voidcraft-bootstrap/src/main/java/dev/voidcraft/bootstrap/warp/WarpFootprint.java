package dev.voidcraft.bootstrap.warp;

import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import net.minecraft.world.level.ChunkPos;

/**
 * The world chunks a hull can stand in at a place, whichever way she is turned there: every chunk within her reach of
 * the point her frame is anchored at, along the track she coasts down, padded as her physics residency pads hers.
 *
 * <p>The Cosco hang (2026-12-29): a warp prepared at most 256 chunks round a place, eight chunks out, and the
 * Cosco is 20 chunks across her half-diagonal. The engine's residency then asked for the other 1,600 in the tick she
 * arrived, and the chunk system scheduled every one of them in that tick: 65 to 70% of a 4.4 s corridor jump and a
 * 2.6 s arrival. Prepared whole, and asked for a few a tick from long before (her corridor's from ARM, her arrival's
 * from DEPART), the residency's own tickets meet chunks already held at their level and change nothing.
 */
final class WarpFootprint {

    /** The margin her physics residency pads her world bound with ({@code ShipPhysicsResidency}'s). */
    static final int MARGIN_CHUNKS = 1;
    /** The most chunks one place is prepared over: her physics residency's own cap. */
    static final int MAX_CHUNKS = 4_096;

    private WarpFootprint() {
    }

    /**
     * @param extent her blocks, in her model frame
     * @param anchor the model point her frame puts at its world anchor
     * @return the farthest any of her blocks is from the anchor, in metres, plus the bubble's margin: no turn about
     *     the anchor takes a block farther
     */
    static double reach(BlockRegion extent, ModelPoint anchor) {
        double far = 0;
        for (int corner = 0; corner < 8; corner++) {
            double x = (corner & 1) == 0 ? extent.min().x() : extent.max().x() + 1;
            double y = (corner & 2) == 0 ? extent.min().y() : extent.max().y() + 1;
            double z = (corner & 4) == 0 ? extent.min().z() : extent.max().z() + 1;
            double dx = x - anchor.x();
            double dy = y - anchor.y();
            double dz = z - anchor.z();
            far = Math.max(far, Math.sqrt(dx * dx + dy * dy + dz * dz));
        }
        return far + WarpRuntime.BUBBLE_MARGIN;
    }

    /**
     * @param x the anchor's world x where she will be
     * @param z the anchor's world z
     * @param reach her reach, in metres ({@link #reach})
     * @param track the chunks her anchor passes over after she arrives, the first being the one she arrives in
     * @return every chunk she can stand in on that track, nearest her arrival first, at most {@link #MAX_CHUNKS}
     */
    static List<ChunkPos> chunks(double x, double z, double reach, List<ChunkPos> track) {
        LinkedHashSet<ChunkPos> wanted = new LinkedHashSet<>();
        add(wanted, x - reach, z - reach, x + reach, z + reach);
        for (ChunkPos step : track) {
            add(wanted, step.getMinBlockX() - reach, step.getMinBlockZ() - reach, step.getMaxBlockX() + 1 + reach,
                    step.getMaxBlockZ() + 1 + reach);
        }
        return new ArrayList<>(wanted);
    }

    private static void add(LinkedHashSet<ChunkPos> wanted, double lowX, double lowZ, double highX, double highZ) {
        int minX = (int) Math.floor(lowX / 16.0) - MARGIN_CHUNKS;
        int minZ = (int) Math.floor(lowZ / 16.0) - MARGIN_CHUNKS;
        int maxX = (int) Math.floor(highX / 16.0) + MARGIN_CHUNKS;
        int maxZ = (int) Math.floor(highZ / 16.0) + MARGIN_CHUNKS;
        int midX = Math.floorDiv(minX + maxX, 2);
        int midZ = Math.floorDiv(minZ + maxZ, 2);
        int rings = Math.max(maxX - minX, maxZ - minZ);
        // Ring by ring from her middle out, so that a cap cuts the far corners and never the hull itself.
        for (int ring = 0; ring <= rings && wanted.size() < MAX_CHUNKS; ring++) {
            for (int cx = midX - ring; cx <= midX + ring; cx++) {
                for (int cz = midZ - ring; cz <= midZ + ring; cz++) {
                    boolean edge = Math.abs(cx - midX) == ring || Math.abs(cz - midZ) == ring;
                    if (edge && cx >= minX && cx <= maxX && cz >= minZ && cz <= maxZ && wanted.size() < MAX_CHUNKS) {
                        wanted.add(new ChunkPos(cx, cz));
                    }
                }
            }
        }
    }
}
