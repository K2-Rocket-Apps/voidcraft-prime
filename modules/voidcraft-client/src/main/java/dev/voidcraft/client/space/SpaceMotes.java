package dev.voidcraft.client.space;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntBinaryOperator;

/**
 * Faint dust that hangs still in space, so motion can be seen (ADR-0126 D7).
 *
 * <p>The stars and planets are effectively at infinity: a ship crossing a kilometre at speed shows
 * nothing moving against them. A sparse field of motes fixed in the world gives parallax, and drawn
 * as short streaks along the camera's own motion, it shows speed and turning the way a pilot expects.
 *
 * <p><b>No state.</b> Space is divided into cubic cells; each cell's motes come from a hash of its
 * coordinates, so the field is the same wherever the camera goes and comes back, and nothing is kept
 * between frames. Only the cells near the camera are visited, so the work is fixed: at most
 * {@link #MAX_MOTES} motes.
 *
 * <p><b>Cosmetic.</b> Motes are not content, collide with nothing, and are never sent. A mote within
 * {@link #NEAR_FADE_METRES} of the camera fades out and the renderer depth-tests the rest.
 *
 * <p><b>Not snow.</b> Dust hanging in a room, or thick in front of a camera that is standing still, reads as snow. So
 * no mote is drawn {@linkplain Indoors indoors}, and at rest they show at {@link #AT_REST} of the strength they have
 * at {@link #FULL_SPEED} and above, which is when there is motion to show.
 */
public final class SpaceMotes {

    /** A cell's edge, in metres. */
    public static final double CELL = 14.0;

    /** How many cells out from the camera's cell are visited, on each axis. */
    public static final int REACH = 2;

    /** Motes in each cell. */
    public static final int PER_CELL = 2;

    /** The most motes a frame draws. */
    public static final int MAX_MOTES = (2 * REACH + 1) * (2 * REACH + 1) * (2 * REACH + 1) * PER_CELL;

    /** Inside this, a mote fades to nothing. */
    public static final double NEAR_FADE_METRES = 6.0;

    /** Beyond this, a mote fades to nothing; the cells reach a little past it. */
    public static final double FAR_FADE_METRES = CELL * REACH;

    /** How long a streak is, as the distance travelled in this many seconds. */
    public static final double EXPOSURE_SECONDS = 0.07;

    /** The longest streak, in metres. */
    public static final double MAX_STREAK = 6.0;

    /** How strongly a mote shows to a camera at rest, against one in flight. */
    public static final double AT_REST = 0.3;

    /** The camera speed, in metres a second, from which motes show in full. */
    public static final double FULL_SPEED = 20.0;

    /** How many steps a streak is checked for a roof in: at most 2 m each. */
    private static final int ROOF_STEPS = (int) (MAX_STREAK / 2.0);

    /**
     * One mote to draw, camera-relative.
     *
     * @param x the mote's offset from the camera, east
     * @param y up
     * @param z south
     * @param sx the streak's extent along the camera's motion, east (zero when motion is reduced)
     * @param sy up
     * @param sz south
     * @param alpha how visible it is, 0 to 1
     */
    public record Mote(float x, float y, float z, float sx, float sy, float sz, float alpha) {
    }

    /** Somewhere dust cannot be: a ship's hull, or under a roof. */
    @FunctionalInterface
    public interface Indoors {
        /** @return whether any part of the line between two world points is indoors */
        boolean covers(double ax, double ay, double az, double bx, double by, double bz);
    }

    private SpaceMotes() {
    }

    /**
     * @param roofAt the height of the top of the highest block of a world column, by its x and z
     * @return everywhere under a block of the world itself: a station's rooms, a derelict's, a base's
     */
    public static Indoors underRoofs(IntBinaryOperator roofAt) {
        return (ax, ay, az, bx, by, bz) -> {
            for (int step = 0; step <= ROOF_STEPS; step++) {
                double t = step / (double) ROOF_STEPS;
                if (roofAt.applyAsInt((int) Math.floor(ax + (bx - ax) * t), (int) Math.floor(az + (bz - az) * t))
                        > ay + (by - ay) * t) {
                    return true;
                }
            }
            return false;
        };
    }

    /**
     * @param motes the field, camera-relative
     * @param cameraX the camera's world position it is relative to
     * @param cameraY the camera's world position
     * @param cameraZ the camera's world position
     * @param indoors where dust cannot be
     * @return the motes whose whole streak is outdoors
     */
    public static List<Mote> outdoors(List<Mote> motes, double cameraX, double cameraY, double cameraZ,
            Indoors indoors) {
        return motes.stream().filter(mote -> {
            double x = cameraX + mote.x();
            double y = cameraY + mote.y();
            double z = cameraZ + mote.z();
            return !indoors.covers(x, y, z, x - mote.sx(), y - mote.sy(), z - mote.sz());
        }).toList();
    }

    /**
     * @param cameraX the camera's world position
     * @param cameraY the camera's world position
     * @param cameraZ the camera's world position
     * @param velocityX the camera's velocity in metres a second
     * @param velocityY the camera's velocity
     * @param velocityZ the camera's velocity
     * @param motionReduced whether to draw dots rather than streaks
     * @return the motes, camera-relative
     */
    public static List<Mote> around(double cameraX, double cameraY, double cameraZ, double velocityX,
            double velocityY, double velocityZ, boolean motionReduced) {
        List<Mote> motes = new ArrayList<>(MAX_MOTES);
        long baseX = (long) Math.floor(cameraX / CELL);
        long baseY = (long) Math.floor(cameraY / CELL);
        long baseZ = (long) Math.floor(cameraZ / CELL);
        double speed = Math.sqrt(velocityX * velocityX + velocityY * velocityY + velocityZ * velocityZ);
        double shown = AT_REST + (1.0 - AT_REST) * smooth(0.0, FULL_SPEED, speed);
        double sx = 0.0;
        double sy = 0.0;
        double sz = 0.0;
        if (!motionReduced) {
            sx = velocityX * EXPOSURE_SECONDS;
            sy = velocityY * EXPOSURE_SECONDS;
            sz = velocityZ * EXPOSURE_SECONDS;
            double length = Math.sqrt(sx * sx + sy * sy + sz * sz);
            if (length > MAX_STREAK) {
                double scale = MAX_STREAK / length;
                sx *= scale;
                sy *= scale;
                sz *= scale;
            }
        }
        for (long cx = baseX - REACH; cx <= baseX + REACH; cx++) {
            for (long cy = baseY - REACH; cy <= baseY + REACH; cy++) {
                for (long cz = baseZ - REACH; cz <= baseZ + REACH; cz++) {
                    long cell = cx * 0x9E3779B97F4A7C15L ^ cy * 0xC2B2AE3D27D4EB4FL ^ cz * 0x165667B19E3779F9L;
                    for (int i = 0; i < PER_CELL; i++) {
                        long h = dev.voidcraft.model.content.ContentRandom.mix(cell + i * 0x2545F4914F6CDD1DL);
                        double mx = (cx + unit(h, 1)) * CELL - cameraX;
                        double my = (cy + unit(h, 2)) * CELL - cameraY;
                        double mz = (cz + unit(h, 3)) * CELL - cameraZ;
                        double distance = Math.sqrt(mx * mx + my * my + mz * mz);
                        double near = smooth(NEAR_FADE_METRES, NEAR_FADE_METRES * 2.0, distance);
                        double far = 1.0 - smooth(FAR_FADE_METRES * 0.6, FAR_FADE_METRES, distance);
                        double alpha = near * far * (0.35 + 0.65 * unit(h, 4));
                        if (alpha <= 0.01) {
                            continue;
                        }
                        motes.add(new Mote((float) mx, (float) my, (float) mz, (float) sx, (float) sy, (float) sz,
                                (float) (alpha * shown)));
                    }
                }
            }
        }
        return motes;
    }

    private static double unit(long hash, int stream) {
        return dev.voidcraft.model.content.ContentRandom.unit(
                dev.voidcraft.model.content.ContentRandom.mix(hash + stream));
    }

    private static double smooth(double edge0, double edge1, double x) {
        double t = Math.max(0.0, Math.min(1.0, (x - edge0) / (edge1 - edge0)));
        return t * t * (3.0 - 2.0 * t);
    }
}
