package dev.voidcraft.client.farhull;

import dev.voidcraft.model.farhull.FarHullEntry;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;

/**
 * One far hull's motion on the client: the last update the server sent, carried forward by its velocities for at most
 * {@link #MAX_EXTRAPOLATION_SECONDS}, and a short blend that takes out the error when the next update arrives so the
 * hull never visibly jumps, except across an update the server marked {@link FarHullEntry#DISCONTINUOUS} (a warp, a
 * jump, a teleport), which is taken as it is.
 *
 * <p>Times are the client's own seconds (any monotonic clock); the server's tick is not used, so a lagging server is a
 * hull that stops being carried forward after two seconds rather than one that runs away.
 */
public final class FarHullMotion {
    /** How far past the last update a hull is carried forward. */
    public static final double MAX_EXTRAPOLATION_SECONDS = 2.0;
    /** How long the error at an update is taken out over. */
    public static final double BLEND_SECONDS = 0.3;
    /** How long without an update before the hull is not drawn (the server sends one at least every two seconds). */
    public static final double STALE_SECONDS = 6.0;

    private FarHullEntry.Update base;
    private double receivedAt;
    private WorldVector positionError = WorldVector.ZERO;
    private Rotation blendFrom;
    private double blendStart;

    /**
     * @param update the server's update
     * @param now the client's seconds
     */
    public void accept(FarHullEntry.Update update, double now) {
        Objects.requireNonNull(update, "update");
        if (base == null || (update.flags() & FarHullEntry.DISCONTINUOUS) != 0) {
            positionError = WorldVector.ZERO;
            blendFrom = null;
        } else {
            FarHullPose shown = at(now);
            FarHullPose target = carried(update, 0);
            positionError = shown.worldAnchor().minus(target.worldAnchor());
            blendFrom = shown.rotation();
            blendStart = now;
            // A correction larger than the hull's own size is not smoothed: it would be seen sliding.
            if (positionError.length() > Math.max(50, 2 * update.radius())) {
                positionError = WorldVector.ZERO;
                blendFrom = null;
            }
        }
        base = update;
        receivedAt = now;
    }

    /** @return whether an update has arrived */
    public boolean known() {
        return base != null;
    }

    /** @return the last update, or null */
    public FarHullEntry.Update last() {
        return base;
    }

    /** @return whether the last update is recent enough to draw */
    public boolean fresh(double now) {
        return base != null && now - receivedAt <= STALE_SECONDS;
    }

    /** @return the client's seconds when the last update arrived, NaN before any */
    public double receivedAt() {
        return base == null ? Double.NaN : receivedAt;
    }

    /** @return seconds since the last update */
    public double age(double now) {
        return base == null ? Double.POSITIVE_INFINITY : now - receivedAt;
    }

    /**
     * @param now the client's seconds
     * @return where she is drawn now
     * @throws IllegalStateException before any update
     */
    public FarHullPose at(double now) {
        if (base == null) {
            throw new IllegalStateException("no update yet");
        }
        FarHullPose target = carried(base, Math.max(0, Math.min(MAX_EXTRAPOLATION_SECONDS, now - receivedAt)));
        if (blendFrom == null) {
            return target;
        }
        double t = (now - blendStart) / BLEND_SECONDS;
        if (t >= 1) {
            blendFrom = null;
            positionError = WorldVector.ZERO;
            return target;
        }
        double s = t <= 0 ? 0 : t * t * (3 - 2 * t);
        WorldPoint at = target.worldAnchor().plus(positionError.scaled(1 - s));
        return new FarHullPose(at, target.modelAnchor(), slerp(blendFrom, target.rotation(), s));
    }

    private static FarHullPose carried(FarHullEntry.Update update, double seconds) {
        WorldPoint at = update.worldAnchor().plus(update.velocity().scaled(seconds));
        return new FarHullPose(at, update.modelAnchor(), turned(update.rotation(), update.angularVelocity(), seconds));
    }

    /** @return the rotation after turning at a constant world-axis rate: {@code turn * from} */
    static Rotation turned(Rotation from, WorldVector omega, double seconds) {
        double rate = omega.length();
        if (rate * seconds < 1e-9) {
            return from;
        }
        Rotation turn = Rotation.ofAxisAngle(omega.x(), omega.y(), omega.z(), rate * seconds);
        double x = turn.w() * from.x() + turn.x() * from.w() + turn.y() * from.z() - turn.z() * from.y();
        double y = turn.w() * from.y() - turn.x() * from.z() + turn.y() * from.w() + turn.z() * from.x();
        double z = turn.w() * from.z() + turn.x() * from.y() - turn.y() * from.x() + turn.z() * from.w();
        double w = turn.w() * from.w() - turn.x() * from.x() - turn.y() * from.y() - turn.z() * from.z();
        return Rotation.normalized(x, y, z, w);
    }

    /** @return the shorter-arc interpolation from {@code a} to {@code b} */
    static Rotation slerp(Rotation a, Rotation b, double t) {
        double bx = b.x();
        double by = b.y();
        double bz = b.z();
        double bw = b.w();
        double dot = a.x() * bx + a.y() * by + a.z() * bz + a.w() * bw;
        if (dot < 0) {
            dot = -dot;
            bx = -bx;
            by = -by;
            bz = -bz;
            bw = -bw;
        }
        double wa;
        double wb;
        if (dot > 0.9995) {
            wa = 1 - t;
            wb = t;
        } else {
            double theta = Math.acos(Math.min(1, dot));
            double sin = Math.sin(theta);
            wa = Math.sin((1 - t) * theta) / sin;
            wb = Math.sin(t * theta) / sin;
        }
        return Rotation.normalized(wa * a.x() + wb * bx, wa * a.y() + wb * by, wa * a.z() + wb * bz,
                wa * a.w() + wb * bw);
    }
}
