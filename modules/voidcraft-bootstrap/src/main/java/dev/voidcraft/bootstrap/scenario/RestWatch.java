package dev.voidcraft.bootstrap.scenario;

import java.util.function.LongSupplier;

/**
 * Whether a ship has come to rest after it was let go: it has been seen to move, and then has been slow enough,
 * and turning slowly enough, for long enough in a row.
 *
 * <p>A ship let go of on its drydock bounces, rises a metre or three and settles, so a position read the instant she
 * is released is wrong by the bounce. The sandbox waits for this before it tells the player where her bridge, her
 * consoles and her airlocks are.
 *
 * <p><b>She has to have started.</b> A released body is not necessarily a moving one. On a dedicated server the
 * Tempest's first motion came anywhere from two to about sixty seconds after the release (Issue #337: the
 * server was behind, or the engine had not yet taken the change), and a body that has not started reads zero
 * speed and zero spin exactly as a settled one does. Counting that as rest named places eleven metres and
 * twenty-four metres away from where she finally stood. So rest is only counted once she has been seen to move
 * (a speed or spin at or over the limits, or her anchor displaced by the minimum distance from where she was
 * first read), and a ship the engine cannot be asked about is never at rest.
 *
 * <p><b>Ticks are not time.</b> When the server thread stalls (a dedicated server logged "running 24809 ms or 496
 * ticks behind" in the middle of a release), it runs the missed ticks back to back while the physics thread has
 * stepped once or not at all, so dozens of ticks in a row read the same snapshot, which for a body rocking on its
 * pylons can be the instant at the top of a swing, when its speed is nearly zero. Counting those ticks said she was
 * at rest while she was swinging a metre a second. So the quiet has to last a stretch of the wall clock as well as
 * a count of ticks, and a burst of replayed ticks cannot supply it.
 */
final class RestWatch {

    /** One tick's reading of a ship: how fast it moves and turns, and where its frame anchor is. */
    record Reading(double speed, double spin, double x, double y, double z) {
    }

    private final double speedLimit;
    private final double spinLimit;
    private final int ticksRequired;
    private final double movedMetres;
    private final long quietNanos;
    private final LongSupplier nanos;
    private Reading origin;
    private boolean moved;
    private int still;
    private long quietSince;

    /**
     * @param speedLimit the fastest linear speed, in metres per second, that still counts as at rest
     * @param spinLimit the fastest angular speed, in radians per second, that still counts as at rest
     * @param ticksRequired how many consecutive observations at or under both limits make a rest
     * @param movedMetres how far her anchor must have moved from where she was first read for her to count as
     *        having started
     * @param quietNanos how long, on the clock below, the quiet must last as well as the ticks
     * @param nanos the clock: {@code System::nanoTime} in a server, a settable one in a test
     */
    RestWatch(double speedLimit, double spinLimit, int ticksRequired, double movedMetres, long quietNanos,
            LongSupplier nanos) {
        if (speedLimit <= 0.0 || spinLimit <= 0.0 || ticksRequired < 1 || movedMetres <= 0.0 || quietNanos < 0) {
            throw new IllegalArgumentException("limits, ticks, the start distance and the quiet time are positive");
        }
        this.quietNanos = quietNanos;
        this.nanos = java.util.Objects.requireNonNull(nanos, "nanos");
        this.speedLimit = speedLimit;
        this.spinLimit = spinLimit;
        this.ticksRequired = ticksRequired;
        this.movedMetres = movedMetres;
    }

    /**
     * One tick's reading.
     *
     * @param reading what the ship does now; null when the engine cannot be asked about it
     * @return true once she has started moving and has since been under both limits for the required number of
     *         observations in a row
     */
    boolean observe(Reading reading) {
        if (reading == null) {
            still = 0;
            return false;
        }
        if (origin == null) {
            origin = reading;
        }
        if (!moved) {
            double dx = reading.x() - origin.x();
            double dy = reading.y() - origin.y();
            double dz = reading.z() - origin.z();
            moved = reading.speed() >= speedLimit || reading.spin() >= spinLimit
                    || Math.sqrt(dx * dx + dy * dy + dz * dz) >= movedMetres;
        }
        if (moved && reading.speed() < speedLimit && reading.spin() < spinLimit) {
            if (still == 0) {
                quietSince = nanos.getAsLong();
            }
            still++;
        } else {
            still = 0;
        }
        return still >= ticksRequired && nanos.getAsLong() - quietSince >= quietNanos;
    }

    /** @return whether she has been seen to move since the first reading */
    boolean hasStarted() {
        return moved;
    }
}
