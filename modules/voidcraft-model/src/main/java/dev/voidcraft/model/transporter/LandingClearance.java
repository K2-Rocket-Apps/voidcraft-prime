package dev.voidcraft.model.transporter;

import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;

/**
 * Whether a player may stand on a cell (plan sections 7.3 and 7.4): a full solid top under the feet, and the feet
 * cell and the one above it passable for a 0.6 × 1.8 player box, with nothing harmful in either.
 *
 * <p>The cells are read through a {@link CellProbe} the caller fills from a bounded sample, so this class does no
 * world access and is the same rule for marker generation and the P7 recheck.
 */
public final class LandingClearance {

    private LandingClearance() {
    }

    /** What a cell is, for standing. */
    public enum CellKind {
        /** Nothing in the way: air, or a fitting gas passes and a body can stand in (a torch, a lantern). */
        PASSABLE,
        /** A full, solid block whose top a player can stand on. */
        FULL_SOLID,
        /** Solid but not a full top (a slab, a console, a pipe): blocks a body, is not a floor. */
        PARTIAL_SOLID,
        /** Never land in or on: lava, fire, a portal, an unloaded cell. */
        HAZARD
    }

    /** Reads cells. */
    @FunctionalInterface
    public interface CellProbe {

        /**
         * @param cell a cell in the probed space
         * @return what it is
         */
        CellKind kind(BlockCell cell);
    }

    /** The verdict for one feet cell. */
    public enum Verdict {
        /** A player may stand here. */
        CLEAR,
        /** No full solid block under the feet. */
        NO_FLOOR,
        /** The feet cell or the head cell is blocked. */
        OBSTRUCTED,
        /** A hazard is in or under the space. */
        HAZARD
    }

    /**
     * @param probe the cells
     * @param feet the cell the feet stand in
     * @return the verdict
     */
    public static Verdict check(CellProbe probe, BlockCell feet) {
        Objects.requireNonNull(probe, "probe");
        Objects.requireNonNull(feet, "feet");
        CellKind below = probe.kind(new BlockCell(feet.x(), feet.y() - 1, feet.z()));
        CellKind body = probe.kind(feet);
        CellKind head = probe.kind(new BlockCell(feet.x(), feet.y() + 1, feet.z()));
        if (below == CellKind.HAZARD || body == CellKind.HAZARD || head == CellKind.HAZARD) {
            return Verdict.HAZARD;
        }
        if (body != CellKind.PASSABLE || head != CellKind.PASSABLE) {
            return Verdict.OBSTRUCTED;
        }
        return below == CellKind.FULL_SOLID ? Verdict.CLEAR : Verdict.NO_FLOOR;
    }
}
