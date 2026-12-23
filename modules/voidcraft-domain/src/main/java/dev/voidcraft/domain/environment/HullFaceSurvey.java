package dev.voidcraft.domain.environment;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.MaterialProfile;
import dev.voidcraft.model.environment.EnvironmentStrikes;
import dev.voidcraft.model.environment.EnvironmentTuning;
import dev.voidcraft.model.environment.HullFaces;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * One bounded survey of what a ship's six faces present to the sky (issue #1055): it replaces the old six-side mean
 * of the first block's armour class.
 *
 * <p>Each face of her block extent is crossed by a grid of rays, more for a larger face, walking inward along the
 * face's axis. A ray that meets a solid block is a patch of hull: its first solid cell is where a strike lands, and
 * every solid layer it crosses before the interior (at most {@link #MAX_LAYERS}) stops its share of the ionizing flux
 * from its material ({@link EnvironmentStrikes#layerStopPermille}). The survey is a job: {@link #advance} reads at most
 * the budget it is given and resumes where it stopped, so a capital hull is surveyed over several ticks.
 */
public final class HullFaceSurvey {

    /** Fewest rays across a face side. */
    public static final int MIN_GRID = 2;

    /** Most rays across a face side: a face is never surveyed by more than this squared. */
    public static final int MAX_GRID = 24;

    /** Deepest a ray walks, cells. */
    public static final int DEPTH = 32;

    /** Most solid layers one ray counts before it is inside. */
    public static final int MAX_LAYERS = 4;

    /** Answered for a cell that could not be read: its ray is dropped. */
    public static final BlockTypeId UNREAD = new BlockTypeId("voidcraft", "unread");

    private static final ShieldRegion[] ORDER = ShieldRegion.values();

    private final BlockRegion box;
    private final MaterialCatalog catalog;
    private final EnvironmentTuning tuning;
    private final long generation;
    private final EnumMap<ShieldRegion, HullFaces.Face> done = new EnumMap<>(ShieldRegion.class);
    private int face;
    private int ray;
    private int rays;
    private List<HullFaces.Patch> patches = new ArrayList<>();
    private long reads;

    /**
     * @param box her block extent
     * @param catalog material profiles
     * @param tuning the halving cost of a layer
     * @param generation which survey of this ship this is, from 1
     */
    public HullFaceSurvey(BlockRegion box, MaterialCatalog catalog, EnvironmentTuning tuning, long generation) {
        this.box = Objects.requireNonNull(box, "box");
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.tuning = Objects.requireNonNull(tuning, "tuning");
        if (generation < 1L) {
            throw new IllegalArgumentException("generation starts at 1");
        }
        this.generation = generation;
    }

    /**
     * Rays across one side of a face.
     *
     * @param faceCells the face's area
     * @return a third of the square root of the area, between {@link #MIN_GRID} and {@link #MAX_GRID}
     */
    public static int grid(long faceCells) {
        long side = Math.round(Math.sqrt(Math.max(0L, faceCells)) / 3.0);
        return (int) Math.max(MIN_GRID, Math.min(MAX_GRID, side));
    }

    /** @return the most cells one whole survey can read */
    public static int maxReads() {
        return ORDER.length * MAX_GRID * MAX_GRID * DEPTH;
    }

    /**
     * Surveys further.
     *
     * @param solidAt the solid block in a cell, empty for air, {@link #UNREAD} when it cannot be read
     * @param budget the most cells to read now
     * @return true when every face is done
     */
    public boolean advance(Function<BlockCell, Optional<BlockTypeId>> solidAt, int budget) {
        Objects.requireNonNull(solidAt, "solidAt");
        int left = budget;
        while (face < ORDER.length) {
            ShieldRegion region = ORDER[face];
            int axis = axisOf(region);
            int n = grid(faceCells(axis));
            int depth = Math.min(DEPTH, size(axis));
            while (ray < n * n) {
                if (left < depth && left != budget) {
                    return false;
                }
                left -= walk(region, axis, n, ray, depth, solidAt);
                ray++;
            }
            done.put(region, new HullFaces.Face(
                    (int) Math.min(Integer.MAX_VALUE, faceCells(axis)), rays, patches));
            face++;
            ray = 0;
            rays = 0;
            patches = new ArrayList<>();
            if (left <= 0) {
                return face >= ORDER.length;
            }
        }
        return true;
    }

    /** @return the faces surveyed so far */
    public HullFaces result() {
        return new HullFaces(done, generation);
    }

    /** @return whether every face is done */
    public boolean finished() {
        return face >= ORDER.length;
    }

    /** @return cells read so far */
    public long reads() {
        return reads;
    }

    private int walk(ShieldRegion region, int axis, int n, int index, int depth,
            Function<BlockCell, Optional<BlockTypeId>> solidAt) {
        int[] min = {box.min().x(), box.min().y(), box.min().z()};
        int[] max = {box.max().x(), box.max().y(), box.max().z()};
        int u = (axis + 1) % 3;
        int v = (axis + 2) % 3;
        boolean positive = isPositive(region);
        int[] cell = new int[3];
        cell[u] = across(min[u], max[u], index % n, n);
        cell[v] = across(min[v], max[v], index / n, n);
        int used = 0;
        int layers = 0;
        int passed = 1_000;
        BlockCell first = null;
        int firstArmour = 0;
        for (int step = 0; step < depth; step++) {
            cell[axis] = positive ? max[axis] - step : min[axis] + step;
            BlockCell at = new BlockCell(cell[0], cell[1], cell[2]);
            Optional<BlockTypeId> block = solidAt.apply(at);
            used++;
            reads++;
            if (block.isPresent() && UNREAD.equals(block.get())) {
                // A cell that cannot be read ends the ray: what lies behind it is never taken for the skin.
                return used;
            }
            if (block.isEmpty() || catalog.passesThrough(block.get())) {
                if (first != null) {
                    break; // through the hull: the interior starts here
                }
                continue;
            }
            MaterialProfile profile = catalog.profileOf(block.get());
            if (first == null) {
                first = at;
                firstArmour = profile.armorClass();
            }
            passed = EnvironmentStrikes.pass(passed, EnvironmentStrikes.layerStopPermille(profile, tuning));
            if (++layers >= MAX_LAYERS) {
                break;
            }
        }
        rays++;
        if (first != null) {
            patches.add(new HullFaces.Patch(first, firstArmour, 1_000 - passed));
        }
        return used;
    }

    private long faceCells(int axis) {
        int u = (axis + 1) % 3;
        int v = (axis + 2) % 3;
        return (long) size(u) * size(v);
    }

    private int size(int axis) {
        return switch (axis) {
            case 0 -> box.max().x() - box.min().x() + 1;
            case 1 -> box.max().y() - box.min().y() + 1;
            default -> box.max().z() - box.min().z() + 1;
        };
    }

    private static int axisOf(ShieldRegion region) {
        return switch (region) {
            case PORT, STARBOARD -> 0;
            case DORSAL, VENTRAL -> 1;
            case FORWARD, AFT -> 2;
        };
    }

    private static boolean isPositive(ShieldRegion region) {
        return region == ShieldRegion.PORT || region == ShieldRegion.DORSAL || region == ShieldRegion.FORWARD;
    }

    private static int across(int min, int max, int index, int n) {
        return min + (int) ((long) (max - min + 1) * (2L * index + 1) / (2L * n));
    }
}
