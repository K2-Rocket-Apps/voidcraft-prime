package dev.voidcraft.client.pointdefense;

import dev.voidcraft.model.pointdefense.PointDefenseTracerStyle;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.SplittableRandom;

/**
 * One committed point-defense shot, and the short-lived tracer streaks that draw it.
 *
 * <p>Pure and engine-agnostic, like {@code WeaponTracerEffects}: it names no Minecraft, Fabric, or
 * Valkyrien Skies type, so the whole motion is unit-testable with no game running. Everything is in
 * the firing ship's model space, so a renderer welds the effect to the hull by sending two model
 * points through the ship's current render transform, exactly as a beam's are.
 *
 * <p><b>The server decided; this only draws it.</b> Whether the shot stopped the round arrives as
 * {@link #hit()} and is never re-decided here. It changes only how the streaks are aimed: a hit's
 * converge on the round and stop there, a miss's are aimed visibly off it and fly on past. Both are
 * drawn from the same committed origin and target.
 *
 * <p><b>Nothing here is random per frame.</b> Each streak's aim and start time are worked out once,
 * when the shot is accepted, from a seed that is a pure function of the shot and of the client tick it
 * arrived on. A renderer samples {@link #streaks} many times per tick and a streak must not shimmer
 * between samples. Two clients told the same thing draw the same kind of thing but not the same jitter,
 * since each seeds from its own clock. The seed only ever varies how a burst looks, and never anything
 * the simulation reads.
 *
 * <p><b>A streak travels.</b> It leaves the muzzle at {@link PointDefenseTracerStyle#SPEED_METRES_PER_TICK}
 * a tick, one after another every {@link PointDefenseTracerStyle#STAGGER_TICKS}, as a lit dash
 * {@link PointDefenseTracerStyle#STREAK_LENGTH_METRES} long: its head runs ahead and its tail follows,
 * and once the head has reached the end of its path the tail catches up and the dash is gone. That
 * motion, not a fade, is what separates it from a beam, which appears whole and dims.
 */
public final class PointDefenseBurst {

    private static final double UP_PARALLEL_LIMIT = 0.95;
    private static final double VISIBLE_EPSILON_METRES = 1.0e-6;

    private final long shipId;
    private final ModelPoint origin;
    private final ModelPoint target;
    private final boolean hit;
    private final long startTick;
    private final long lifetimeTicks;
    private final List<Plan> plans;

    private PointDefenseBurst(
            long shipId, ModelPoint origin, ModelPoint target, boolean hit, long startTick,
            long lifetimeTicks, List<Plan> plans) {
        this.shipId = shipId;
        this.origin = origin;
        this.target = target;
        this.hit = hit;
        this.startTick = startTick;
        this.lifetimeTicks = lifetimeTicks;
        this.plans = plans;
    }

    /**
     * Builds the burst for one committed shot.
     *
     * @param shipId the renderer's identity for the firing ship
     * @param origin the mount's ship-local firing point
     * @param target where the engaged round was, in the same ship-local space
     * @param hit whether the shot stopped the round
     * @param startTick the client tick the shot was accepted
     * @return the burst, or empty when the shot cannot be drawn: closer than {@link
     *     PointDefenseTracerStyle#MIN_SHOT_RANGE_METRES}, which has no direction, or farther than
     *     {@link PointDefenseTracerStyle#MAX_SHOT_RANGE_METRES}, which no mount can fire
     */
    public static Optional<PointDefenseBurst> launch(
            long shipId, ModelPoint origin, ModelPoint target, boolean hit, long startTick) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(target, "target");
        ModelVector toTarget = target.minus(origin);
        double distance = toTarget.length();
        if (!Double.isFinite(distance)
                || distance < PointDefenseTracerStyle.MIN_SHOT_RANGE_METRES
                || distance > PointDefenseTracerStyle.MAX_SHOT_RANGE_METRES) {
            return Optional.empty();
        }
        ModelVector direction = toTarget.scaled(1.0 / distance);
        ModelVector sideways = perpendicularTo(direction);
        ModelVector upwards = direction.cross(sideways);
        SplittableRandom random = new SplittableRandom(seedOf(shipId, origin, startTick));
        List<Plan> plans = new ArrayList<>(PointDefenseTracerStyle.TRACERS_PER_BURST);
        double latestEndTicks = 0.0;
        for (int index = 0; index < PointDefenseTracerStyle.TRACERS_PER_BURST; index++) {
            double angle = random.nextDouble() * 2.0 * Math.PI;
            double radius = hit
                    ? random.nextDouble() * PointDefenseTracerStyle.HIT_SPREAD_METRES
                    : PointDefenseTracerStyle.MISS_SPREAD_METRES * (0.5 + 0.5 * random.nextDouble());
            ModelVector aim = toTarget
                    .plus(sideways.scaled(Math.cos(angle) * radius))
                    .plus(upwards.scaled(Math.sin(angle) * radius));
            double aimLength = aim.length();
            double pathLength = hit ? aimLength : aimLength * PointDefenseTracerStyle.MISS_OVERSHOOT;
            double delayTicks = index * PointDefenseTracerStyle.STAGGER_TICKS;
            plans.add(new Plan(aim.scaled(1.0 / aimLength), pathLength, delayTicks));
            latestEndTicks = Math.max(latestEndTicks, delayTicks
                    + (pathLength + PointDefenseTracerStyle.STREAK_LENGTH_METRES)
                            / PointDefenseTracerStyle.SPEED_METRES_PER_TICK);
        }
        // The burst is pruned the tick after its last streak's tail has landed, worked out from the
        // burst's own geometry rather than assumed, so a streak is never still in the air when the
        // store drops it and a far shot is not held live for longer than it draws anything.
        long lifetime = (long) Math.ceil(latestEndTicks) + 1L;
        return Optional.of(new PointDefenseBurst(
                shipId, origin, target, hit, startTick, lifetime, List.copyOf(plans)));
    }

    /** The renderer's identity for the firing ship. */
    public long shipId() {
        return shipId;
    }

    /** The mount's ship-local firing point. */
    public ModelPoint origin() {
        return origin;
    }

    /** Where the engaged round was, in the firing ship's local space. */
    public ModelPoint target() {
        return target;
    }

    /** Whether the server committed this shot as stopping the round. */
    public boolean hit() {
        return hit;
    }

    /** The client tick the shot was accepted. */
    public long startTick() {
        return startTick;
    }

    /** How many client ticks this burst stays in the store. */
    public long lifetimeTicks() {
        return lifetimeTicks;
    }

    /** Whether this burst has nothing left to draw at the given tick. */
    boolean expired(long nowTick) {
        return nowTick - startTick >= lifetimeTicks;
    }

    /**
     * Every streak currently in the air.
     *
     * @param nowTick the current client tick
     * @param partialTick the fraction of the current tick already elapsed, {@code [0, 1]}
     * @return the visible streaks, first-fired first; empty before the first has left the muzzle and
     *     again once the last has landed
     */
    public List<Streak> streaks(long nowTick, double partialTick) {
        double elapsedTicks = (nowTick - startTick) + partialTick;
        List<Streak> visible = new ArrayList<>(plans.size());
        for (Plan plan : plans) {
            double travelled = PointDefenseTracerStyle.SPEED_METRES_PER_TICK * (elapsedTicks - plan.delayTicks());
            double headDistance = clamp(travelled, 0.0, plan.pathLength());
            double tailDistance = clamp(
                    travelled - PointDefenseTracerStyle.STREAK_LENGTH_METRES, 0.0, plan.pathLength());
            if (headDistance - tailDistance <= VISIBLE_EPSILON_METRES) {
                continue;
            }
            visible.add(new Streak(
                    origin.plus(plan.direction().scaled(headDistance)),
                    origin.plus(plan.direction().scaled(tailDistance))));
        }
        return List.copyOf(visible);
    }

    /**
     * How much of the muzzle flash's short life is left.
     *
     * @param nowTick the current client tick
     * @param partialTick the fraction of the current tick already elapsed, {@code [0, 1]}
     * @return {@code 1.0} at the shot, {@code 0.0} once the flash has gone
     */
    public double muzzleFlashRemaining(long nowTick, double partialTick) {
        double elapsedTicks = (nowTick - startTick) + partialTick;
        return clamp(
                1.0 - elapsedTicks / PointDefenseTracerStyle.MUZZLE_FLASH_LIFETIME_TICKS, 0.0, 1.0);
    }

    /**
     * One lit dash in flight, in the firing ship's model space.
     *
     * @param head the leading end
     * @param tail the trailing end
     */
    public record Streak(ModelPoint head, ModelPoint tail) {

        public Streak {
            Objects.requireNonNull(head, "head");
            Objects.requireNonNull(tail, "tail");
        }
    }

    /** What is fixed about one streak the moment the shot is accepted. */
    private record Plan(ModelVector direction, double pathLength, double delayTicks) {
    }

    /**
     * A unit vector perpendicular to {@code direction}, chosen so it is never degenerate: built
     * against model-up, or against model-east when the shot is close to vertical.
     */
    private static ModelVector perpendicularTo(ModelVector direction) {
        ModelVector axis = Math.abs(direction.y()) < UP_PARALLEL_LIMIT
                ? new ModelVector(0.0, 1.0, 0.0) : new ModelVector(1.0, 0.0, 0.0);
        ModelVector perpendicular = direction.cross(axis);
        return perpendicular.scaled(1.0 / perpendicular.length());
    }

    private static long seedOf(long shipId, ModelPoint origin, long startTick) {
        long seed = 0x9E3779B97F4A7C15L;
        seed = 31L * seed + shipId;
        seed = 31L * seed + startTick;
        seed = 31L * seed + Double.doubleToLongBits(origin.x());
        seed = 31L * seed + Double.doubleToLongBits(origin.y());
        seed = 31L * seed + Double.doubleToLongBits(origin.z());
        return seed;
    }

    private static double clamp(double value, double low, double high) {
        return Math.max(low, Math.min(high, value));
    }
}
