package dev.voidcraft.model.viewscreen;

import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockFacingAxes;
import dev.voidcraft.model.space.ModelVector;
import java.util.Objects;
import java.util.Optional;

/**
 * Which way from the ship a hull camera looks: one of the six faces of the hull (ADR-0078 D1).
 *
 * <p>Named in the ship's own frame, because that is how a crew asks for a view: "show me aft", never
 * "show me north". The axes are the ship-local model axes ADR-0062 fixes — {@code +Z} the bow,
 * {@code +X} port, {@code +Y} up — so a camera's sector is a fact about how its block was placed on the
 * hull, derived on the server from the component's authored forward axis, and it does not change as
 * the ship turns.
 *
 * <p>The declaration order is a wire and persistence contract: the ordinal is what the viewer's status
 * words and a viewscreen's saved selection carry ({@code ViewerSectorTest} pins it).
 */
public enum ViewerSector {

    /** Toward the bow, ship {@code +Z}. */
    FWD(0, 0, 1),

    /** Toward the stern, ship {@code -Z}. */
    AFT(0, 0, -1),

    /** To port, ship {@code +X}: on your left facing the bow. */
    PORT(1, 0, 0),

    /** To starboard, ship {@code -X}. */
    STBD(-1, 0, 0),

    /** Up, ship {@code +Y}. */
    UP(0, 1, 0),

    /** Down, ship {@code -Y}. */
    DOWN(0, -1, 0);

    private final int stepX;
    private final int stepY;
    private final int stepZ;

    ViewerSector(int stepX, int stepY, int stepZ) {
        this.stepX = stepX;
        this.stepY = stepY;
        this.stepZ = stepZ;
    }

    /**
     * The sector's outward axis in ship-local model space.
     *
     * @return a unit vector along one model axis
     */
    public ModelVector axis() {
        return new ModelVector(stepX, stepY, stepZ);
    }

    /**
     * Which way is up in a picture taken looking into this sector, in ship-local model space.
     *
     * <p>The four side sectors keep the ship's own up. Looking straight up or down there is no up, so
     * the picture is turned the way a pilot's head turns: tilted back to look up, the stern is at the
     * top of the view; tilted down, the bow is. Either way starboard stays on the right, as it is in the
     * forward view, so a contact that moves right in one picture moves right in the other.
     *
     * @return a unit vector perpendicular to {@link #axis()}
     */
    public ModelVector imageUp() {
        return switch (this) {
            case UP -> new ModelVector(0, 0, -1);
            case DOWN -> new ModelVector(0, 0, 1);
            default -> new ModelVector(0, 1, 0);
        };
    }

    /**
     * The block facing that points into this sector, the facing a hull camera is placed with to look
     * this way.
     *
     * @return the facing
     */
    public BlockFacing facing() {
        return BlockFacingAxes.facingOf(axis());
    }

    /**
     * The sector a ship-local optical axis points into: the model axis its largest component lies
     * along. A camera placed on a block face points exactly along one axis; a tilted axis goes to the
     * face it is nearest, and an exact diagonal is settled bow and stern first, then the beams, then up
     * and down, so every non-zero axis has one answer.
     *
     * @param axis a ship-local direction
     * @return the sector, empty for the zero vector or a non-finite one
     */
    public static Optional<ViewerSector> of(ModelVector axis) {
        Objects.requireNonNull(axis, "axis");
        double x = axis.x();
        double y = axis.y();
        double z = axis.z();
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            return Optional.empty();
        }
        double ax = Math.abs(x);
        double ay = Math.abs(y);
        double az = Math.abs(z);
        if (ax == 0.0 && ay == 0.0 && az == 0.0) {
            return Optional.empty();
        }
        if (az >= ax && az >= ay) {
            return Optional.of(z > 0.0 ? FWD : AFT);
        }
        if (ax >= ay) {
            return Optional.of(x > 0.0 ? PORT : STBD);
        }
        return Optional.of(y > 0.0 ? UP : DOWN);
    }

    /**
     * The sector a block placed with one facing looks into.
     *
     * @param facing the block's facing
     * @return the sector
     */
    public static ViewerSector of(BlockFacing facing) {
        Objects.requireNonNull(facing, "facing");
        return of(BlockFacingAxes.shipLocalAxis(facing)).orElseThrow();
    }
}
