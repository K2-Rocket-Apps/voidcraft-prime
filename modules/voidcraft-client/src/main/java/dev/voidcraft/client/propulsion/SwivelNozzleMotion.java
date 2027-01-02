package dev.voidcraft.client.propulsion;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Where every swivel engine's nozzle points as it is drawn (ADR-0197). The server says a few times a second which way
 * each engine blows. This turns the nozzle there smoothly, opens its petals with the thrust, heats its throat and lets
 * it cool, and brings a nozzle with nothing to do back to rest. It only ever follows what the server said.
 *
 * <p>Pure and single-threaded: the render thread owns one, and gives it the time. Directions are on ship axes.
 */
public final class SwivelNozzleMotion {

    /** Seconds after its last word an engine counts as cut. */
    static final double CUT_SECONDS = 0.45;
    /** Seconds a nozzle waits where it is before it goes back to rest. The server's nozzle waits as long. */
    static final double REST_SECONDS = 1.5;
    /** Seconds after which an engine nobody has asked about is forgotten. */
    static final double FORGET_SECONDS = 30.0;

    private static final double FOLLOW_SECONDS = 0.11;
    private static final double FASTEST = Math.toRadians(260.0);
    private static final double REST_RATE = Math.toRadians(55.0);
    private static final double YOKE_RATE = Math.toRadians(420.0);
    private static final double PETAL_SECONDS = 0.18;
    private static final double WARM_SECONDS = 0.8;
    private static final double COOL_SECONDS = 2.6;
    /** Below this tilt the yoke has no side to turn to, and stays. */
    private static final double YOKE_TILT = Math.toRadians(4.0);

    /**
     * One nozzle now.
     *
     * @param exhaust which way it blows, unit
     * @param yoke the trunnion it tilts on, unit, square to the mount
     * @param open how far its petals are open, {@code [0, 1]}
     * @param heat how hot its throat is, {@code [0, 1]}
     * @param degreesPerSecond how fast it is turning
     */
    public record Pose(Vector3dc exhaust, Vector3dc yoke, double open, double heat, double degreesPerSecond) {
    }

    private static final class Nozzle {
        private final Vector3d mount;
        private final Vector3d exhaust;
        private final Vector3d yoke;
        private final Vector3d wanted;
        private double thrust;
        private double open;
        private double heat;
        private double rate;
        private double told = Double.NEGATIVE_INFINITY;
        private double at;
        private double asked;

        private Nozzle(Vector3dc mount, double now) {
            this.mount = new Vector3d(mount).normalize();
            exhaust = rest(this.mount);
            wanted = new Vector3d(exhaust);
            yoke = anySquare(this.mount);
            Vector3d across = new Vector3d(this.mount).cross(exhaust);
            if (across.lengthSquared() > 1.0e-6) {
                yoke.set(across.normalize());
            }
            at = now;
            asked = now;
        }
    }

    private final Map<Long, Nozzle> nozzles = new HashMap<>();

    /** Where a nozzle with this mount rests: blowing straight aft where it can, else straight out. */
    static Vector3d rest(Vector3dc mount) {
        return mount.z() <= 1.0e-6 ? new Vector3d(0.0, 0.0, -1.0) : new Vector3d(mount);
    }

    /**
     * Takes in what the server says of one engine.
     *
     * @param cell its block
     * @param mount which way the block faces, unit
     * @param exhaust which way it blows, unit
     * @param thrust how hard, {@code [0, 1]}
     * @param now seconds
     */
    public void aim(long cell, Vector3dc mount, Vector3dc exhaust, double thrust, double now) {
        Nozzle nozzle = at(cell, mount, now);
        nozzle.wanted.set(exhaust).normalize();
        nozzle.thrust = Math.max(0.0, Math.min(1.0, thrust));
        nozzle.told = now;
    }

    /**
     * One nozzle now.
     *
     * @param cell its block
     * @param mount which way the block faces, unit
     * @param now seconds
     */
    public Pose pose(long cell, Vector3dc mount, double now) {
        Nozzle nozzle = at(cell, mount, now);
        nozzle.asked = now;
        return new Pose(new Vector3d(nozzle.exhaust), new Vector3d(nozzle.yoke), nozzle.open, nozzle.heat,
                Math.toDegrees(nozzle.rate));
    }

    /** Every nozzle that is turning, and how fast, degrees a second. */
    public void forEachTurning(BiConsumer<Long, Double> each) {
        nozzles.forEach((cell, nozzle) -> {
            if (nozzle.rate > Math.toRadians(1.0)) {
                each.accept(cell, Math.toDegrees(nozzle.rate));
            }
        });
    }

    /** Drops what has not been drawn or heard of for a while. */
    public void forget(double now) {
        nozzles.values().removeIf(nozzle -> now - Math.max(nozzle.asked, nozzle.told) > FORGET_SECONDS
                || now < nozzle.at - 1.0);
    }

    /** Drops everything. */
    public void clear() {
        nozzles.clear();
    }

    private Nozzle at(long cell, Vector3dc mount, double now) {
        Objects.requireNonNull(mount, "mount");
        Nozzle nozzle = nozzles.get(cell);
        if (nozzle == null || nozzle.mount.distanceSquared(mount) > 1.0e-6 || now < nozzle.at - 1.0) {
            nozzle = new Nozzle(mount, now);
            nozzles.put(cell, nozzle);
        }
        advance(nozzle, now);
        return nozzle;
    }

    private static void advance(Nozzle nozzle, double now) {
        double step = Math.min(0.25, now - nozzle.at);
        if (step <= 0.0) {
            return;
        }
        nozzle.at = now;
        double quiet = now - nozzle.told;
        double thrust = quiet > CUT_SECONDS ? 0.0 : nozzle.thrust;
        boolean resting = quiet > REST_SECONDS;
        Vector3d to = resting ? rest(nozzle.mount) : nozzle.wanted;
        double apart = nozzle.exhaust.angle(to);
        double turn = Math.min(apart * (1.0 - Math.exp(-step / FOLLOW_SECONDS)),
                (resting ? REST_RATE : FASTEST) * step);
        rotateToward(nozzle.exhaust, to, turn, nozzle.yoke);
        nozzle.rate += (turn / step - nozzle.rate) * (1.0 - Math.exp(-step / 0.08));
        turnYoke(nozzle, step);
        nozzle.open += (thrust - nozzle.open) * (1.0 - Math.exp(-step / PETAL_SECONDS));
        nozzle.heat += (thrust - nozzle.heat)
                * (1.0 - Math.exp(-step / (thrust > nozzle.heat ? WARM_SECONDS : COOL_SECONDS)));
    }

    /** Turns the yoke so that the nozzle tilts across it, the shorter way round: it looks the same back to front. */
    private static void turnYoke(Nozzle nozzle, double step) {
        Vector3d across = new Vector3d(nozzle.mount).cross(nozzle.exhaust);
        double sine = across.length();
        if (sine < Math.sin(YOKE_TILT)) {
            return;
        }
        across.div(sine);
        if (across.dot(nozzle.yoke) < 0.0) {
            across.negate();
        }
        // Near the middle a small change of aim is a big turn of the yoke, so it follows more gently there.
        double most = YOKE_RATE * step * Math.min(1.0, sine / Math.sin(Math.toRadians(25.0)));
        double apart = nozzle.yoke.angle(across);
        rotateToward(nozzle.yoke, across, Math.min(apart * (1.0 - Math.exp(-step / FOLLOW_SECONDS)), most),
                nozzle.mount);
    }

    private static void rotateToward(Vector3d from, Vector3dc to, double by, Vector3dc whenOpposite) {
        if (by <= 0.0) {
            return;
        }
        Vector3d axis = new Vector3d(from).cross(to);
        if (axis.lengthSquared() < 1.0e-12) {
            if (from.dot(to) > 0.0) {
                from.set(to).normalize();
                return;
            }
            axis.set(whenOpposite).cross(from);
            if (axis.lengthSquared() < 1.0e-9) {
                axis = anySquare(from);
            }
        }
        axis.normalize();
        from.rotateAxis(by, axis.x, axis.y, axis.z).normalize();
    }

    private static Vector3d anySquare(Vector3dc to) {
        Vector3d up = Math.abs(to.y()) > 0.9 ? new Vector3d(1.0, 0.0, 0.0) : new Vector3d(0.0, 1.0, 0.0);
        return up.cross(to).normalize();
    }
}
