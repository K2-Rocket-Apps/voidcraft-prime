package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;

/**
 * Where the ships of {@code scenario warp <n>} stand (the owner, 2026-12-28: "how many ships, up to 7, to go to warp
 * together"): an arrowhead opening forward, the player's own ship at its back point, so that from her bridge every
 * other ship is ahead, to the left or to the right. The i-th other ship (1 to 6) is in rank {@code (i + 1) / 2}, on the
 * left when i is odd and the right when it is even, {@link #SIDEWAYS} metres a rank out, {@link #AHEAD} metres a rank
 * forward, and {@link #RISE} metres up in an odd rank and down in an even one.
 *
 * <p>"Forward" and "left" are the lane's: each ship turns in place onto her lane before she goes, so the places are
 * laid out from the heading she will take, and every two of them are farther apart than both ships' turning circles.
 * The numbers are here alone, to be tuned.
 *
 * <p>Pure.
 */
final class WarpFormation {

    /** The most ships that go together, the player's own included. */
    static final int MAX_SHIPS = 7;
    /** Metres out to the side a rank. */
    static final double SIDEWAYS = 90;
    /** Metres forward a rank. */
    static final double AHEAD = 60;
    /** Metres up in an odd rank, down in an even one. */
    static final double RISE = 12;
    /**
     * How far her turning point may be from the middle of her footprint, metres: she turns about her centre of mass,
     * which is not where her plan's middle is.
     */
    static final double PIVOT_SLACK = 10;
    /** Room round each ship the watcher's eye keeps in the picture, metres from her bridge. */
    static final double SEEN_RADIUS = 45;
    /** Half the watcher's view, degrees: the whole formation is held in a 70 degree view. */
    static final double HALF_VIEW_DEGREES = 35;
    /** How far above the lane the watcher looks down on the formation, degrees. */
    static final double LOOK_DOWN_DEGREES = 20;

    /**
     * A place in the lane's frame, metres from the player's own ship.
     *
     * @param left to the left of her lane (negative is right)
     * @param up above her
     * @param ahead along her lane
     */
    record Place(double left, double up, double ahead) {
    }

    private WarpFormation() {
    }

    /**
     * @param index 0 for the player's own ship, then 1 to 6
     * @return her place in the lane's frame
     */
    static Place place(int index) {
        if (index < 0 || index >= MAX_SHIPS) {
            throw new IllegalArgumentException("a formation holds ships 0 to " + (MAX_SHIPS - 1) + ", not " + index);
        }
        if (index == 0) {
            return new Place(0, 0, 0);
        }
        int rank = (index + 1) / 2;
        double side = index % 2 == 1 ? 1 : -1;
        return new Place(side * SIDEWAYS * rank, rank % 2 == 1 ? RISE : -RISE, AHEAD * rank);
    }

    /**
     * Her place in the world, as an offset from the player's own ship.
     *
     * @param index which ship
     * @param laneX the lane's heading, x
     * @param laneZ the lane's heading, z
     * @return the offset, metres (x east, y up, z south)
     */
    static double[] offset(int index, double laneX, double laneZ) {
        double length = Math.hypot(laneX, laneZ);
        double dx = length > 1e-9 ? laneX / length : 0;
        double dz = length > 1e-9 ? laneZ / length : 1;
        Place place = place(index);
        // Facing (dx, dz), her left is up x forward: (dz, 0, -dx). Facing south, that is east.
        return new double[] {dz * place.left() + dx * place.ahead(), place.up(),
            -dx * place.left() + dz * place.ahead()};
    }

    /**
     * {@link #offset} in whole blocks, for where she is built.
     *
     * @param index which ship
     * @param laneX the lane's heading, x
     * @param laneZ the lane's heading, z
     * @return the offset in blocks
     */
    static BlockCell cell(int index, double laneX, double laneZ) {
        double[] at = offset(index, laneX, laneZ);
        return new BlockCell((int) Math.round(at[0]), (int) Math.round(at[1]), (int) Math.round(at[2]));
    }

    /**
     * How far from where she turns any of her blocks can be, horizontally: the radius of the circle she sweeps
     * turning in place.
     *
     * @param footprint the blocks she covers, relative to anything
     * @return metres
     */
    static double turnRadius(BlockRegion footprint) {
        double halfX = (footprint.max().x() - footprint.min().x() + 1) / 2.0;
        double halfZ = (footprint.max().z() - footprint.min().z() + 1) / 2.0;
        return Math.hypot(halfX, halfZ) + PIVOT_SLACK;
    }

    /**
     * Where the watcher stands to have every ship in the picture: on her lane behind the formation when it leaves
     * ({@code leaving}) or ahead of it when it comes, looking at its middle from {@link #LOOK_DOWN_DEGREES} above,
     * as near as holds every ship and {@link #SEEN_RADIUS} round it within {@link #HALF_VIEW_DEGREES} of the middle of
     * the view.
     *
     * @param ships each ship's bridge
     * @param laneX the lane's heading, x
     * @param laneZ the lane's heading, z
     * @param leaving whether they are leaving (else arriving)
     * @return the eye, then the point it looks at
     */
    static List<WorldPoint> eye(List<WorldPoint> ships, double laneX, double laneZ, boolean leaving) {
        if (ships.isEmpty()) {
            throw new IllegalArgumentException("no ships to watch");
        }
        double minX = Double.MAX_VALUE;
        double minY = Double.MAX_VALUE;
        double minZ = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE;
        double maxY = -Double.MAX_VALUE;
        double maxZ = -Double.MAX_VALUE;
        for (WorldPoint ship : ships) {
            minX = Math.min(minX, ship.x());
            minY = Math.min(minY, ship.y());
            minZ = Math.min(minZ, ship.z());
            maxX = Math.max(maxX, ship.x());
            maxY = Math.max(maxY, ship.y());
            maxZ = Math.max(maxZ, ship.z());
        }
        WorldPoint middle = new WorldPoint((minX + maxX) / 2, (minY + maxY) / 2, (minZ + maxZ) / 2);
        double length = Math.hypot(laneX, laneZ);
        double dx = length > 1e-9 ? laneX / length : 0;
        double dz = length > 1e-9 ? laneZ / length : 1;
        double way = leaving ? 1 : -1;
        double down = Math.toRadians(LOOK_DOWN_DEGREES);
        // The way the eye looks: along the lane (or back down it), and down.
        double[] look = {way * dx * Math.cos(down), -Math.sin(down), way * dz * Math.cos(down)};
        for (double back = 20; ; back += 5) {
            WorldPoint eye = new WorldPoint(middle.x() - look[0] * back, middle.y() - look[1] * back,
                    middle.z() - look[2] * back);
            if (holds(eye, look, ships) || back > 20_000) {
                List<WorldPoint> both = new ArrayList<>();
                both.add(eye);
                both.add(middle);
                return List.copyOf(both);
            }
        }
    }

    /**
     * @param eye where the watcher stands
     * @param look the way they look, a unit vector
     * @param ships each ship's bridge
     * @return whether every ship and the room round it is within the view
     */
    static boolean holds(WorldPoint eye, double[] look, List<WorldPoint> ships) {
        for (WorldPoint ship : ships) {
            double[] to = {ship.x() - eye.x(), ship.y() - eye.y(), ship.z() - eye.z()};
            double distance = Math.sqrt(to[0] * to[0] + to[1] * to[1] + to[2] * to[2]);
            if (distance <= SEEN_RADIUS) {
                return false;
            }
            double cos = (to[0] * look[0] + to[1] * look[1] + to[2] * look[2]) / distance;
            double off = Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, cos))));
            if (off + Math.toDegrees(Math.asin(SEEN_RADIUS / distance)) > HALF_VIEW_DEGREES) {
                return false;
            }
        }
        return true;
    }
}
