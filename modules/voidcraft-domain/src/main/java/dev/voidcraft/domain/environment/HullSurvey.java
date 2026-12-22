package dev.voidcraft.domain.environment;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.MaterialProfile;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Function;

/**
 * What a ship's outer hull stops of the radiation, from the materials of the first block met by a
 * few rays from each side of her box. Armour above an ordinary block's adds five permille per point
 * of armour class, up to 900. The walk reads at most {@link #MAX_READS} cells whatever her size.
 */
public final class HullSurvey {

    private static final int GRID = 3;
    private static final int DEPTH = 32;
    private static final int PER_ARMOUR = 5;
    private static final int MOST = 900;

    /** Answered for a cell that could not be read: its ray is dropped. */
    public static final BlockTypeId UNREAD = new BlockTypeId("voidcraft", "unread");

    /** The most cells one survey reads. */
    public static final int MAX_READS = 6 * GRID * GRID * DEPTH;

    private HullSurvey() {
    }

    /**
     * Surveys a hull.
     *
     * @param box her block extent
     * @param solidAt the block in a cell, empty for air or unreadable
     * @param catalog material profiles
     * @param basePermille what an ordinary hull stops
     * @return the mean over the rays that met hull, empty when none did
     */
    public static OptionalInt attenuation(
            BlockRegion box, Function<BlockCell, Optional<BlockTypeId>> solidAt, MaterialCatalog catalog,
            int basePermille) {
        Objects.requireNonNull(box, "box");
        Objects.requireNonNull(solidAt, "solidAt");
        Objects.requireNonNull(catalog, "catalog");
        int[] min = {box.min().x(), box.min().y(), box.min().z()};
        int[] max = {box.max().x(), box.max().y(), box.max().z()};
        long total = 0;
        int rays = 0;
        for (int axis = 0; axis < 3; axis++) {
            int u = (axis + 1) % 3;
            int v = (axis + 2) % 3;
            for (int side = 0; side < 2; side++) {
                for (int i = 0; i < GRID * GRID; i++) {
                    int[] cell = new int[3];
                    cell[u] = across(min[u], max[u], i % GRID);
                    cell[v] = across(min[v], max[v], i / GRID);
                    int depth = Math.min(DEPTH, max[axis] - min[axis] + 1);
                    for (int step = 0; step < depth; step++) {
                        cell[axis] = side == 0 ? min[axis] + step : max[axis] - step;
                        Optional<BlockTypeId> block = solidAt.apply(new BlockCell(cell[0], cell[1], cell[2]));
                        if (block.isPresent()) {
                            if (!UNREAD.equals(block.get())) {
                                total += stops(catalog, block.get(), basePermille);
                                rays++;
                            }
                            break;
                        }
                    }
                }
            }
        }
        return rays == 0 ? OptionalInt.empty() : OptionalInt.of((int) Math.round((double) total / rays));
    }

    private static int across(int min, int max, int index) {
        return min + (int) ((long) (max - min) * (2 * index + 1) / (2 * GRID));
    }

    private static int stops(MaterialCatalog catalog, BlockTypeId type, int basePermille) {
        MaterialProfile profile = catalog.profileOf(type);
        int extra = Math.max(0, profile.armorClass() - catalog.unknown().armorClass()) * PER_ARMOUR;
        // Armour never stops less than the configured hull, even when that is above the armour ceiling.
        return Math.max(basePermille, Math.min(MOST, basePermille + extra));
    }
}
