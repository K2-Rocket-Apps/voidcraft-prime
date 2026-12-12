package dev.voidcraft.domain.collision;

import dev.voidcraft.domain.collision.CollisionMaterialPort.Sample;
import dev.voidcraft.domain.collision.ContactCrushView.Revision;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Set;

/**
 * Issue #677 (D1): the bounded local support of one contact cell, as a multiplier on the pressure it must reach to
 * yield. A cell is read with at most {@link #DEPTH} cells behind it along the patch's inward normal and its four
 * neighbours in the contact plane, so the read is {@link #MAX_READS} cells whatever the hull's size.
 *
 * <ul>
 *   <li>each occupied cell directly behind (up to {@link #DEPTH}) adds {@link #BACKING}: a 3-deep belt's outer cell
 *       needs twice the pressure of a lone panel;</li>
 *   <li>a structural rib or bulkhead behind or beside it adds {@link #RIB} once;</li>
 *   <li>a cell with nothing behind it and at most one neighbour in the plane is an exposed strut and yields at
 *       {@link #EXPOSED} of its own pressure.</li>
 * </ul>
 *
 * <p>Support changes only whether a cell yields under a given pressure; it never adds or removes work, so the
 * episode ledger reconciles exactly as before. An unread neighbour counts as absent, which is the weaker answer.
 */
@CalledOn(ThreadRole.GAME)
public final class LocalSupport implements ContactCrushPlanner.Backing {
    public static final int DEPTH = 3;
    public static final double BACKING = 0.5;
    public static final double RIB = 1.0;
    public static final double EXPOSED = 0.5;
    public static final double MAXIMUM = 4.0;
    public static final int MAX_READS = DEPTH + 4;
    /** The structural block types of the material family (`structural_rib` and the bulkhead plate on its row). */
    public static final Set<BlockTypeId> STRUCTURAL = Set.of(new BlockTypeId("voidcraft", "structural_rib"),
            new BlockTypeId("voidcraft", "bulkhead_plating"));

    private final Set<BlockTypeId> structural;

    public LocalSupport() {
        this(STRUCTURAL);
    }

    public LocalSupport(Set<BlockTypeId> structural) {
        this.structural = Set.copyOf(Objects.requireNonNull(structural, "structural"));
    }

    @Override
    public double yieldMultiplier(ContactCrushView view, ContactPatch patch, Revision revision, BlockCell cell,
            TickStamp tick) {
        ModelVector inward = patch.inwardNormal();
        int axis = dominant(inward);
        int sign = component(inward, axis) >= 0 ? 1 : -1;
        int backing = 0;
        boolean rib = false;
        for (int d = 1; d <= DEPTH; d++) {
            Sample sample = read(view, patch, revision, step(cell, axis, sign * d), tick);
            if (sample == null) {
                break;
            }
            backing++;
            rib |= structural.contains(sample.type());
        }
        int lateral = 0;
        for (int[] offset : LATERAL) {
            Sample sample = read(view, patch, revision, lateral(cell, axis, offset[0], offset[1]), tick);
            if (sample != null) {
                lateral++;
                rib |= structural.contains(sample.type());
            }
        }
        if (backing == 0 && lateral <= 1 && !rib) {
            return EXPOSED;
        }
        return Math.min(MAXIMUM, 1 + BACKING * backing + (rib ? RIB : 0));
    }

    private static final int[][] LATERAL = {{-1, 0}, {1, 0}, {0, -1}, {0, 1}};

    private static Sample read(ContactCrushView view, ContactPatch patch, Revision revision, BlockCell cell,
            TickStamp tick) {
        var result = view.sample(patch.target(), revision, cell, tick);
        if (!result.isAvailable()) {
            return null;
        }
        var data = result.orElseThrow();
        return data.surface().occupied() && data.material().contact() ? data.material() : null;
    }

    private static int dominant(ModelVector v) {
        double x = Math.abs(v.x());
        double y = Math.abs(v.y());
        double z = Math.abs(v.z());
        return x >= y && x >= z ? 0 : y >= z ? 1 : 2;
    }

    private static double component(ModelVector v, int axis) {
        return axis == 0 ? v.x() : axis == 1 ? v.y() : v.z();
    }

    private static BlockCell step(BlockCell cell, int axis, int distance) {
        return switch (axis) {
            case 0 -> cell.offset(distance, 0, 0);
            case 1 -> cell.offset(0, distance, 0);
            default -> cell.offset(0, 0, distance);
        };
    }

    private static BlockCell lateral(BlockCell cell, int axis, int a, int b) {
        return switch (axis) {
            case 0 -> cell.offset(0, a, b);
            case 1 -> cell.offset(a, 0, b);
            default -> cell.offset(a, b, 0);
        };
    }
}
