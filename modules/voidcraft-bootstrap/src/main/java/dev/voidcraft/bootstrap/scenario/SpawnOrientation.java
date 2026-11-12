package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.model.helm.FlightController;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;

/**
 * The named conversion from a spawned hull's own frame to the world (Issue #315, AGENTS.md: "never mix world, ship,
 * block ... coordinates without named conversion boundaries"). A hull is built bow along ship-local {@code +Z}
 * (ADR-0062), and the Helm flies along that axis ({@link FlightController#FORWARD}), so a hull is never turned by
 * rotating her blocks: her whole frame is turned about world {@code +Y} as she is spawned, and this class is the one
 * place that says by how much.
 *
 * <p>Turning a hull's blocks instead ({@link Blueprint#turned}) would leave her bow ship-local {@code -Z} after a half
 * turn, and the Helm would then fly her backwards.
 */
public final class SpawnOrientation {

    /** How far a spawned hull's forward may stray from where she was told to face, in degrees (Issue #315). */
    public static final double TOLERANCE_DEGREES = 5.0;

    private SpawnOrientation() {
    }

    /**
     * The right-handed rotation about world {@code +Y} that points ship-local {@code +Z} along a horizontal facing.
     *
     * @param bow where her bow should point
     * @return degrees: 0 south ({@code +Z}), 90 east ({@code +X}), 180 north, -90 west
     */
    public static double yawDegrees(BlockFacing bow) {
        Objects.requireNonNull(bow, "bow");
        return switch (bow) {
            case SOUTH -> 0.0;
            case EAST -> 90.0;
            case NORTH -> 180.0;
            case WEST -> -90.0;
            default -> throw new IllegalArgumentException("a hull turns about the vertical only, not to face " + bow);
        };
    }

    /**
     * The ship-local to world rotation of a hull spawned facing {@code bow}.
     *
     * @param bow where her bow points
     * @return the rotation
     */
    public static Rotation shipLocalToWorld(BlockFacing bow) {
        double yaw = yawDegrees(bow);
        return yaw == 0.0 ? Rotation.IDENTITY : Rotation.ofAxisAngle(0, 1, 0, Math.toRadians(yaw));
    }

    /**
     * @param bow where her bow points
     * @return her forward ({@link FlightController#FORWARD}) on world axes
     */
    public static WorldVector forwardInWorld(BlockFacing bow) {
        return shipLocalToWorld(bow).rotate(FlightController.FORWARD);
    }

    /**
     * A ship-local cell, relative to her plate's centre, where it lands in the world relative to the same centre once
     * she is turned to face {@code bow}: the half turn about the plate's centre block maps offset {@code c} to
     * {@code -c}, a quarter turn east maps {@code (x, z)} to {@code (z, -x)}.
     *
     * @param local the ship-local offset
     * @param bow where her bow points
     * @return the world offset
     */
    public static BlockCell toWorldOffset(BlockCell local, BlockFacing bow) {
        return switch (bow) {
            case SOUTH -> local;
            case NORTH -> new BlockCell(-local.x(), local.y(), -local.z());
            case EAST -> new BlockCell(local.z(), local.y(), -local.x());
            case WEST -> new BlockCell(-local.z(), local.y(), local.x());
            default -> throw new IllegalArgumentException("a hull turns about the vertical only, not to face " + bow);
        };
    }

    /**
     * A ship-local region, relative to her plate's centre, as the world region it covers relative to that centre.
     *
     * @param local the ship-local region
     * @param bow where her bow points
     * @return the world offsets it covers
     */
    public static BlockRegion toWorldOffsets(BlockRegion local, BlockFacing bow) {
        return BlockRegion.between(toWorldOffset(local.min(), bow), toWorldOffset(local.max(), bow));
    }

    /**
     * The angle between a hull's measured forward and where she should face.
     *
     * @param measured her forward on world axes, as her frame reports it
     * @param bow where she should face
     * @return degrees, 0 to 180
     */
    public static double errorDegrees(WorldVector measured, BlockFacing bow) {
        WorldVector want = forwardInWorld(bow);
        double length = Math.sqrt(measured.x() * measured.x() + measured.y() * measured.y()
                + measured.z() * measured.z());
        if (length == 0.0) {
            return 180.0;
        }
        double cos = (measured.x() * want.x() + measured.y() * want.y() + measured.z() * want.z()) / length;
        return Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, cos))));
    }
}
