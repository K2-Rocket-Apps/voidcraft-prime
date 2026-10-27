package dev.voidcraft.adapter.vs.client.propulsion;

import dev.voidcraft.adapter.vs.client.propulsion.ThrusterPlumeGeometry.Layer;
import dev.voidcraft.adapter.vs.client.propulsion.ThrusterPlumeGeometry.Quad;
import dev.voidcraft.model.propulsion.ActuatorClass;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** Pure geometry for deposited world-space exhaust. No current ship pose enters this path. */
public final class ThrusterWakeGeometry {

    private static final double DRAW_METRES = 192.0;
    private static final double MIN_SEGMENT_METRES = 1.0e-5;
    private static final double SPEED_FOR_FULL_WAKE_METRES_PER_TICK = 1.25;
    private static final Vector3dc WORLD_UP = new Vector3d(0.0, 1.0, 0.0);
    private static final Vector3dc WORLD_EAST = new Vector3d(1.0, 0.0, 0.0);

    private ThrusterWakeGeometry() {
    }

    /**
     * Builds at most two curved pieces and two layers per deposited segment. Input points stay
     * in world space until the camera is subtracted in double precision; they are never moved by
     * a later hull transform. Gaps, old points and out-of-range pieces emit no geometry.
     */
    public static List<Quad> build(
            ThrusterTrailHistory.Trail trail, long tick, Vector3dc viewpoint) {
        Objects.requireNonNull(trail, "trail");
        Objects.requireNonNull(viewpoint, "viewpoint");
        List<ThrusterTrailHistory.Point> points = trail.points();
        if (points.size() < 2) {
            return List.of();
        }
        List<Quad> quads = new ArrayList<>(Math.min(ThrusterTrailHistory.MAX_TRAIL_QUADS,
                (points.size() - 1) * ThrusterTrailHistory.SUBDIVISIONS_PER_SEGMENT
                        * ThrusterTrailHistory.LAYERS_PER_SEGMENT));
        for (int index = 1; index < points.size(); index++) {
            ThrusterTrailHistory.Point start = points.get(index - 1);
            ThrusterTrailHistory.Point end = points.get(index);
            if (!end.joinsPrevious() || end.tick() <= start.tick()
                    || tick < end.tick()
                    || tick - start.tick() >= ThrusterTrailHistory.MAX_AGE_TICKS) {
                continue;
            }
            Vector3d from = position(start, viewpoint);
            Vector3d to = position(end, viewpoint);
            double distance = from.distance(to);
            if (distance < MIN_SEGMENT_METRES) {
                continue;
            }
            double speed = distance / (end.tick() - start.tick());
            double motion = Math.min(1.0, speed / SPEED_FOR_FULL_WAKE_METRES_PER_TICK);
            double magnitude = Math.min(start.intensity(), end.intensity());
            if (motion <= 0.0 || magnitude <= 0.0) {
                continue;
            }
            Vector3d forward = new Vector3d(to).sub(from);
            Vector3d startTangent = tangent(points, index - 1, viewpoint, forward);
            Vector3d endTangent = tangent(points, index, viewpoint, forward);
            for (int piece = 0; piece < ThrusterTrailHistory.SUBDIVISIONS_PER_SEGMENT; piece++) {
                double t0 = (double) piece / ThrusterTrailHistory.SUBDIVISIONS_PER_SEGMENT;
                double t1 = (double) (piece + 1) / ThrusterTrailHistory.SUBDIVISIONS_PER_SEGMENT;
                Vector3d a = positionOnCurve(from, to, startTangent, endTangent, t0);
                Vector3d b = positionOnCurve(from, to, startTangent, endTangent, t1);
                if (a.length() >= DRAW_METRES || b.length() >= DRAW_METRES) {
                    continue;
                }
                Vector3d rightA = facingRight(
                        directionOnCurve(from, to, startTangent, endTangent, t0), a, forward);
                Vector3d rightB = facingRight(
                        directionOnCurve(from, to, startTangent, endTangent, t1), b, forward);
                double alphaA = alpha(start, end, tick, t0) * magnitude * motion;
                double alphaB = alpha(start, end, tick, t1) * magnitude * motion;
                double hazeWidth = trail.actuatorClass() == ActuatorClass.MAIN_ENGINE ? 0.32 : 0.13;
                double coreWidth = trail.actuatorClass() == ActuatorClass.MAIN_ENGINE
                        ? 0.075 : 0.035;
                quads.add(ribbon(Layer.TRAIL_GLOW, trail, a, b, rightA, rightB,
                        hazeWidth, alphaA * 0.22, alphaB * 0.22));
                quads.add(ribbon(Layer.TRAIL_CORE, trail, a, b, rightA, rightB,
                        coreWidth, alphaA * 0.85, alphaB * 0.85));
            }
        }
        return List.copyOf(quads);
    }

    private static Vector3d position(ThrusterTrailHistory.Point point, Vector3dc viewpoint) {
        return new Vector3d(point.x() - viewpoint.x(), point.y() - viewpoint.y(),
                point.z() - viewpoint.z());
    }

    private static Vector3d tangent(List<ThrusterTrailHistory.Point> points, int index,
            Vector3dc viewpoint, Vector3dc fallback) {
        ThrusterTrailHistory.Point current = points.get(index);
        boolean hasPrevious = index > 0 && current.joinsPrevious()
                && current.tick() > points.get(index - 1).tick();
        boolean hasNext = index + 1 < points.size() && points.get(index + 1).joinsPrevious()
                && points.get(index + 1).tick() > current.tick();
        if (hasPrevious && hasNext) {
            Vector3d centered = position(points.get(index + 1), viewpoint)
                    .sub(position(points.get(index - 1), viewpoint)).mul(0.5);
            if (usableDirection(centered)) {
                return centered;
            }
        }
        return new Vector3d(fallback);
    }

    private static Vector3d positionOnCurve(Vector3dc a, Vector3dc b,
            Vector3dc m0, Vector3dc m1, double t) {
        double t2 = t * t;
        double t3 = t2 * t;
        return new Vector3d(a).mul(2 * t3 - 3 * t2 + 1)
                .add(new Vector3d(m0).mul(t3 - 2 * t2 + t))
                .add(new Vector3d(b).mul(-2 * t3 + 3 * t2))
                .add(new Vector3d(m1).mul(t3 - t2));
    }

    private static Vector3d directionOnCurve(Vector3dc a, Vector3dc b,
            Vector3dc m0, Vector3dc m1, double t) {
        double t2 = t * t;
        return new Vector3d(a).mul(6 * t2 - 6 * t)
                .add(new Vector3d(m0).mul(3 * t2 - 4 * t + 1))
                .add(new Vector3d(b).mul(-6 * t2 + 6 * t))
                .add(new Vector3d(m1).mul(3 * t2 - 2 * t));
    }

    private static boolean usableDirection(Vector3dc direction) {
        return direction.isFinite()
                && direction.lengthSquared() >= MIN_SEGMENT_METRES * MIN_SEGMENT_METRES;
    }

    private static Vector3d facingRight(Vector3dc direction, Vector3dc at, Vector3dc fallback) {
        Vector3dc axis = usableDirection(direction) ? direction : fallback;
        if (!usableDirection(axis)) {
            axis = WORLD_UP;
        }
        Vector3d right = new Vector3d(axis).cross(new Vector3d(at).negate());
        if (!usableDirection(right)) {
            right = new Vector3d(axis).cross(WORLD_UP);
        }
        if (!usableDirection(right)) {
            right = new Vector3d(axis).cross(WORLD_EAST);
        }
        return right.normalize();
    }

    private static double alpha(ThrusterTrailHistory.Point start,
            ThrusterTrailHistory.Point end, long tick, double t) {
        double depositedTick = start.tick() + (end.tick() - start.tick()) * t;
        double ageTicks = Math.max(0.0, tick - depositedTick);
        double age = ageTicks / ThrusterTrailHistory.MAX_AGE_TICKS;
        double lifetime = Math.max(0.0, 1.0 - age);
        // Let the attached flame own the fresh nozzle area instead of drawing a laser through it.
        double fadeIn = Math.min(1.0, Math.max(0.0, (ageTicks - 4.0) / 8.0));
        return lifetime * lifetime * fadeIn;
    }

    private static Quad ribbon(Layer layer, ThrusterTrailHistory.Trail trail,
            Vector3dc a, Vector3dc b, Vector3dc rightA, Vector3dc rightB,
            double halfWidth, double alphaA, double alphaB) {
        Vector3d edgeA = new Vector3d(rightA).mul(halfWidth);
        Vector3d edgeB = new Vector3d(rightB).mul(halfWidth);
        return new Quad(layer, trail.actuatorClass(), trail.impaired(), 1.0,
                new Vector3d(a).add(edgeA), new Vector3d(b).add(edgeB),
                new Vector3d(b).sub(edgeB), new Vector3d(a).sub(edgeA),
                alphaA, alphaB, alphaB, alphaA);
    }
}
