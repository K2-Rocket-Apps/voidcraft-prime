package dev.voidcraft.model.helm;

import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;
import java.util.OptionalLong;

/**
 * Where a planetary interception flies her this tick (ADR-0181): the aim point on the body's predicted track that the
 * planet runtime solved, and the cruise it may be flown at. A fixed world point, because the body comes to it; the
 * runtime re-solves it as the body moves and she flies, so the aim drifts only as the prediction is refined.
 *
 * <p>The aim is a point to <i>pass</i> by a time, not one to stop on: the capture line sweeps over her wherever she
 * is inside it, at any speed. So the solved crossing's tick travels with it, and the autopilot paces her to be there a
 * little early rather than braking to rest on it with her reverse thrusters (found live at Luna: a stop at the aim,
 * braked on the Endeavour's 0.1 m/s^2 of reverse thrust, held her to 25 m/s and the line passed her by).
 *
 * @param aim the world point to bring her position to
 * @param cruiseMetresPerSecond the fastest she is flown toward it
 * @param arriveByTick the server tick the solved crossing comes at, empty to fly to the aim and stop on it
 */
public record InterceptAim(WorldPoint aim, double cruiseMetresPerSecond, OptionalLong arriveByTick) {
    public InterceptAim {
        Objects.requireNonNull(aim, "aim");
        Objects.requireNonNull(arriveByTick, "arriveByTick");
        if (!Double.isFinite(aim.x()) || !Double.isFinite(aim.y()) || !Double.isFinite(aim.z())
                || !Double.isFinite(cruiseMetresPerSecond) || cruiseMetresPerSecond <= 0) {
            throw new IllegalArgumentException("invalid interception aim");
        }
    }

    /**
     * An aim with no time to it, flown to and stopped on.
     *
     * @param aim the world point
     * @param cruiseMetresPerSecond the fastest she is flown toward it
     */
    public InterceptAim(WorldPoint aim, double cruiseMetresPerSecond) {
        this(aim, cruiseMetresPerSecond, OptionalLong.empty());
    }
}
