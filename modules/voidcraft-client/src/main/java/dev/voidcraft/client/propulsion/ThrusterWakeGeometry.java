package dev.voidcraft.client.propulsion;

import dev.voidcraft.client.propulsion.ThrusterPlumeGeometry.Layer;
import dev.voidcraft.client.propulsion.ThrusterPlumeGeometry.Quad;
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

    /**
     * One place across a streak, for the picture that shades it itself.
     *
     * @param at the middle, from the viewpoint
     * @param right which way across it is, unit, square to the eye
     * @param age seconds since it was left
     * @param run metres along the streak, fixed in the world
     * @param strength how much of its light it has, {@code [0, 1]}; the same on both sides of every joint
     * @param joins whether it goes on from the one before
     */
    public record Rib(Vector3d at, Vector3d right, double age, double run, double strength, boolean joins) {
    }

    /**
     * A streak as a run of ribs, the oldest first. Its light begins under the flame that leaves it and ends softly
     * wherever it stops.
     *
     * @param now the clock in ticks, with the part of the tick gone by
     */
    public static List<Rib> ribs(ThrusterTrailHistory.Trail trail, double now, Vector3dc viewpoint) {
        List<ThrusterTrailHistory.Point> points = trail.points();
        int count = points.size();
        if (count < 2) {
            return List.of();
        }
        double flame = trail.kind().flame();
        double head = points.get(count - 1).run();
        List<Rib> ribs = new ArrayList<>((count - 1) * ThrusterTrailHistory.SUBDIVISIONS_PER_SEGMENT + 1);
        double tail = points.get(0).run();
        boolean open = false;
        for (int index = 1; index < count; index++) {
            ThrusterTrailHistory.Point start = points.get(index - 1);
            ThrusterTrailHistory.Point end = points.get(index);
            Vector3d from = position(start, viewpoint);
            Vector3d to = position(end, viewpoint);
            if (!end.joinsPrevious() || end.tick() <= start.tick() || from.distance(to) < MIN_SEGMENT_METRES) {
                open = false;
                tail = end.run();
                continue;
            }
            Vector3d forward = new Vector3d(to).sub(from);
            Vector3d startTangent = tangent(points, index - 1, viewpoint, forward);
            Vector3d endTangent = tangent(points, index, viewpoint, forward);
            double first = start.intensity() * pace(points, index - 1);
            double last = end.intensity() * pace(points, index);
            for (int piece = open ? 1 : 0; piece <= ThrusterTrailHistory.SUBDIVISIONS_PER_SEGMENT; piece++) {
                double t = (double) piece / ThrusterTrailHistory.SUBDIVISIONS_PER_SEGMENT;
                Vector3d at = positionOnCurve(from, to, startTangent, endTangent, t);
                double run = start.run() + (end.run() - start.run()) * t;
                double strength = (first + (last - first) * t)
                        * smooth((head - run) / flame, 0.1, 0.8)
                        * smooth((run - tail) / flame, 0.0, 0.8)
                        * (1.0 - smooth(at.length(), 0.75 * DRAW_METRES, DRAW_METRES));
                double left = Math.max(0.0, now - (start.tick() + (end.tick() - start.tick()) * t));
                ribs.add(new Rib(at, facingRight(directionOnCurve(from, to, startTangent, endTangent, t), at, forward),
                        left / 20.0, run, strength, open || piece > 0));
            }
            open = true;
        }
        return ribs;
    }

    /** How much of a streak her speed past this point draws out: none at rest, all of it from 14 m/s. */
    private static double pace(List<ThrusterTrailHistory.Point> points, int index) {
        double metres = 0.0;
        double ticks = 0.0;
        for (int i = Math.max(1, index); i <= Math.min(points.size() - 1, index + 1); i++) {
            ThrusterTrailHistory.Point a = points.get(i - 1);
            ThrusterTrailHistory.Point b = points.get(i);
            if (b.joinsPrevious() && b.tick() > a.tick()) {
                metres += new Vector3d(b.x() - a.x(), b.y() - a.y(), b.z() - a.z()).length();
                ticks += b.tick() - a.tick();
            }
        }
        return ticks == 0.0 ? 0.0 : smooth(metres / ticks, 0.03, 0.7);
    }

    private static double smooth(double x, double from, double to) {
        double t = Math.min(1.0, Math.max(0.0, (x - from) / (to - from)));
        return t * t * (3.0 - 2.0 * t);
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
                alphaA, alphaB, alphaB, alphaA, trail.kind().palette());
    }
}
