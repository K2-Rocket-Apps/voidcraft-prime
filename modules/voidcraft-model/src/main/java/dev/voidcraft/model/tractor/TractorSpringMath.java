package dev.voidcraft.model.tractor;

import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;

/**
 * The tractor beam's spring–damper, as pure arithmetic over two rigid bodies (ADR-0072 D2).
 *
 * <p><b>The spring.</b> {@code E} is the emitter's cell centre in the source's model space, {@code A}
 * the latched cell's centre in the target's, {@code u₀} the beam's direction in the source's model
 * space captured at latch, and {@code ℓ} the commanded length. The rest point is
 * {@code P* = E + ℓ·u₀}, carried rigidly with the source, so a hold keeps the target where it was
 * relative to the source and damps its spin relative to the source's. In world axes:
 *
 * <pre>
 *   e     = A_w − P*_w
 *   v_rel = (v_T + ω_T × (A_w − c_T)) − (v_S + ω_S × (P*_w − c_S))
 *   F_w   = −(k·e + c·v_rel),  k = μω²,  c = 2ζμω
 * </pre>
 *
 * <p><b>μ is the generalised effective mass at the two attachment points</b>, not the hull masses:
 * {@code μ = 1/(w_S + w_T)} with {@code w = 1/m + (r×n)·I⁻¹(r×n)}, taken at the least favourable of
 * the three world axes. A point off the centre of mass is lighter than the hull it belongs to — a push
 * there turns the hull as well as moving it — and a gain computed from the hull masses would be
 * over-stiff exactly there. With μ, the relative motion of the two points along any axis is a
 * critically damped oscillator at no more than ω.
 *
 * <p><b>Both ships.</b> The target receives {@code F_w} at {@code A}, the source {@code −F_w} at
 * {@code E}, each through {@link Wrench#fromForceAt} on its own model axes about its own centre of
 * mass; an off-centre attachment therefore produces torque without a separate term. Linear momentum is
 * conserved exactly. Angular momentum is not, and on purpose: {@code (A − E) × F} is the couple of a
 * rigid lever, which is what a hold is. The relative spin is damped by an equal and opposite torque
 * pair {@code τ_T = −c_rot·(ω_T − ω_S)}, {@code τ_S = −τ_T}, with {@code c_rot} the angular damping
 * rate times the effective inertia about the relative spin axis.
 *
 * <p><b>The load integral</b> (ADR-0072 D13). Along the beam's own axis {@code u_w} — {@code u₀} in
 * world axes — the spring is a proportional hold, and a steady load it holds against (a grounded
 * hull's static friction, a thrusting target) leaves it a steady error of load / k. A grounded hull
 * whose friction exceeds what the spring asks at the reel's whole travel is therefore never moved,
 * however strong the emitter. {@link #solve(Body, Body, Link, double, double, TractorBehaviour)}
 * carries a load integral {@code z} (metre-seconds) of that axial error from tick to tick, as a winch
 * takes up a load on its line:
 *
 * <pre>
 *   a      = e · u_w                       the axial error, metres
 *   z      = 0            if |a| > d and a·z < 0    it never pushes a target past its rest point
 *   z     += a·Δt         while |a| > d             Δt is one Voidcraft tick
 *   z     ·= exp(−λ·Δt)   while |a| ≤ d             it lets go once the target is in place
 *   |μκz| ≤ the force cap                           anti-windup
 *   F_w    = clamp(−(k·e + c·v_rel) − μκz·u_w)      within the same cap as the bare spring
 * </pre>
 *
 * <p>Outside the deadband the whole error is taken up, not its excess over the deadband: a grounded
 * target creeping in on a load that only matches its friction would otherwise stop just short of the
 * deadband with the beam holding its full friction for ever, never letting go, and heating.
 *
 * <p>Across the beam the hold is the spring alone, as before: a held target still sags under gravity
 * (ADR-0072 D2 has no gravity feed-forward), unless the beam itself points up. Strain is unchanged: it is
 * still the spring's own ask past the cap ({@link Result#overload}), so a runner tears a beam off exactly
 * as before; a load heavier than the cap is carried at the cap, and the heat of carrying it is what
 * ends it ({@code EMITTER_OVERHEATED}).
 *
 * <p><b>Clamps.</b> {@code |F|} is limited by the caller's force cap (strength, served power, health,
 * range and latch ramp — {@link #forceCap}) and by {@code a_max · min(m_S, m_T)}; the torque pair by
 * the cap times {@link TractorBehaviour#torqueArmMetres()}. Nothing here returns a non-finite number
 * silently: {@link Result#finite()} is false for any, and the system breaks the link as
 * {@code NUMERIC_FAULT} rather than publishing it.
 */
public final class TractorSpringMath {

    private static final WorldVector[] WORLD_AXES = {
        new WorldVector(1, 0, 0), new WorldVector(0, 1, 0), new WorldVector(0, 0, 1)
    };

    private TractorSpringMath() {
    }

    /**
     * One rigid body, as the spring sees it: where it is, how heavy, how it spins, and how it moves.
     *
     * @param frame its placement
     * @param mass its mass and model-space centre of mass
     * @param inertia its tensor on model axes about the centre of mass
     * @param linear the centre of mass's world velocity, m/s
     * @param angular its world angular velocity, rad/s
     */
    public record Body(
            ShipFrame frame, MassProperties mass, InertiaTensor inertia, WorldVector linear, WorldVector angular) {

        public Body {
            Objects.requireNonNull(frame, "frame");
            Objects.requireNonNull(mass, "mass");
            Objects.requireNonNull(inertia, "inertia");
            Objects.requireNonNull(linear, "linear");
            Objects.requireNonNull(angular, "angular");
        }

        /**
         * A body from one ship's pinned physics view.
         *
         * @param kinematics the view
         * @return the body
         */
        public static Body of(ShipKinematics kinematics) {
            Objects.requireNonNull(kinematics, "kinematics");
            return new Body(kinematics.frame(), kinematics.mass(), kinematics.momentOfInertia(),
                    kinematics.linearVelocityMetresPerSecond(), kinematics.angularVelocityRadiansPerSecond());
        }

        /** @return the centre of mass in world space */
        public WorldPoint centreOfMass() {
            return frame.toWorld(mass.centreOfMassInModel());
        }

        /**
         * The world velocity of a point carried by this body.
         *
         * @param point a world point
         * @return {@code v + ω × (p − c)}
         */
        public WorldVector velocityAt(WorldPoint point) {
            return linear.plus(angular.cross(point.minus(centreOfMass())));
        }
    }

    /**
     * What a latched link holds: where it is fixed on each ship, and where the source wants it.
     *
     * @param emitter {@code E}, the emitter cell centre in the source's model space
     * @param holdDirection {@code u₀}, the beam direction captured at latch, source model axes, unit
     * @param holdLength {@code ℓ}, the commanded length in metres
     * @param attachment {@code A}, the latched cell centre in the target's model space
     */
    public record Link(ModelPoint emitter, ModelVector holdDirection, double holdLength, ModelPoint attachment) {

        public Link {
            Objects.requireNonNull(emitter, "emitter");
            Objects.requireNonNull(holdDirection, "holdDirection");
            Objects.requireNonNull(attachment, "attachment");
            if (!Double.isFinite(holdLength) || holdLength < 0.0) {
                throw new IllegalArgumentException("hold length must be finite and non-negative, got " + holdLength);
            }
            double length = holdDirection.length();
            if (!(Math.abs(length - 1.0) < 1e-6)) {
                throw new IllegalArgumentException("hold direction must be a unit vector, got length " + length);
            }
        }

        /** @return {@code P*} in the source's model space */
        public ModelPoint restPoint() {
            return emitter.plus(holdDirection.scaled(holdLength));
        }
    }

    /**
     * One solve: every intermediate a diagnostic or a test might need, and the two wrenches.
     *
     * @param emitterWorld {@code E} in world space
     * @param restWorld {@code P*} in world space
     * @param attachmentWorld {@code A} in world space
     * @param beamLength {@code |A_w − E_w|}, metres
     * @param error {@code e}
     * @param relativeVelocity {@code v_rel}
     * @param effectiveMass {@code μ}, kg
     * @param unclampedForce {@code −(k·e + c·v_rel)} before any cap, on the target, world axes
     * @param force the capped force on the target, world axes
     * @param torque the capped damping torque on the target, world axes
     * @param onSource the source's wrench, its own model axes about its own centre of mass
     * @param onTarget the target's wrench, its own model axes about its own centre of mass
     * @param loadIntegral {@code z} after this tick, metre-seconds: the state the caller carries to the
     *     next solve; zero when no load integral was asked for
     * @param loadForce the load integral's force on the target, world axes, added to the spring's
     *     {@code unclampedForce} before the cap: {@code force = clamp(unclampedForce + loadForce)}
     * @param finite false when any input or output was not a finite number
     */
    public record Result(
            WorldPoint emitterWorld,
            WorldPoint restWorld,
            WorldPoint attachmentWorld,
            double beamLength,
            WorldVector error,
            WorldVector relativeVelocity,
            double effectiveMass,
            WorldVector unclampedForce,
            WorldVector force,
            WorldVector torque,
            Wrench onSource,
            Wrench onTarget,
            double loadIntegral,
            WorldVector loadForce,
            boolean finite) {

        /**
         * How far past the cap the spring asked to go: {@code |F_unclamped| / cap − 1}, or zero when
         * within it. This is the strain rate {@link #strainStep} accumulates.
         *
         * @param cap the cap the force was clamped to
         * @return the overload, non-negative
         */
        public double overload(double cap) {
            double asked = unclampedForce.length();
            if (!(cap > 0.0)) {
                return asked > 0.0 ? Double.POSITIVE_INFINITY : 0.0;
            }
            return Math.max(0.0, asked / cap - 1.0);
        }
    }

    /**
     * The mobility of one point of a body along a world direction: how much it accelerates per newton.
     *
     * @param body the body
     * @param point the point, in the body's model space
     * @param direction the world direction, any length
     * @return {@code 1/m + (r×n)·I⁻¹(r×n)}, per kilogram
     */
    public static double pointMobility(Body body, ModelPoint point, WorldVector direction) {
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(point, "point");
        Objects.requireNonNull(direction, "direction");
        ModelVector n = body.frame().toModel(direction);
        double length = n.length();
        if (!(length > 0.0)) {
            throw new IllegalArgumentException("direction must be non-zero");
        }
        n = n.scaled(1.0 / length);
        ModelVector arm = point.minus(body.mass().centreOfMassInModel());
        ModelVector lever = arm.cross(n);
        double rotational = lever.dot(body.inertia().inverseTimes(lever));
        return 1.0 / body.mass().massKg() + rotational;
    }

    /**
     * The generalised effective mass of the pair at the two attachment points: the least
     * favourable of the three world axes.
     *
     * @param source the source body
     * @param emitter {@code E} in the source's model space
     * @param target the target body
     * @param attachment {@code A} in the target's model space
     * @return {@code μ = 1 / max_n (w_S(n) + w_T(n))}, kg
     */
    public static double effectiveMass(Body source, ModelPoint emitter, Body target, ModelPoint attachment) {
        double worst = 0.0;
        for (WorldVector axis : WORLD_AXES) {
            worst = Math.max(worst,
                    pointMobility(source, emitter, axis) + pointMobility(target, attachment, axis));
        }
        return 1.0 / worst;
    }

    /**
     * The force cap before the acceleration limit: every multiplicative derating the plan names.
     *
     * @param tuning the emitter's class
     * @param strengthPermille the crew's strength setting, 0..1000
     * @param servedFraction the share of its demanded watts the emitter was served, 0..1
     * @param healthFraction the emitter's health, 0..1
     * @param beamLength the current beam length, metres
     * @param ticksSinceLatch ticks the link has been solved, counting this one (1 on the first)
     * @return newtons
     */
    public static double forceCap(
            TractorTuning tuning, int strengthPermille, double servedFraction, double healthFraction,
            double beamLength, long ticksSinceLatch) {
        Objects.requireNonNull(tuning, "tuning");
        double strength = Math.max(0, Math.min(1000, strengthPermille)) / 1000.0;
        return tuning.maxForceNewtons()
                * strength
                * clamp01(servedFraction)
                * clamp01(healthFraction)
                * rangeFalloff(beamLength, tuning)
                * latchRamp(ticksSinceLatch, tuning.behaviour());
    }

    /**
     * The acceleration limit: the beam never accelerates the lighter hull harder than a Helm stick.
     *
     * @param behaviour the shared behaviour
     * @param sourceMassKg the source's mass
     * @param targetMassKg the target's mass
     * @return newtons
     */
    public static double accelerationCap(TractorBehaviour behaviour, double sourceMassKg, double targetMassKg) {
        return behaviour.maxAccelerationMetresPerSecondSquared() * Math.min(sourceMassKg, targetMassKg);
    }

    /**
     * The range derating: full to {@code fullForceRangeFraction · R}, then linear to
     * {@code farForceFraction} at {@code R}, and held there out to the break range.
     *
     * @param beamLength metres
     * @param tuning the class
     * @return a factor in {@code [farForceFraction, 1]}
     */
    public static double rangeFalloff(double beamLength, TractorTuning tuning) {
        TractorBehaviour behaviour = tuning.behaviour();
        double full = tuning.rangeMetres() * behaviour.fullForceRangeFraction();
        if (!(beamLength > full)) {
            return 1.0;
        }
        if (beamLength >= tuning.rangeMetres()) {
            return behaviour.farForceFraction();
        }
        double across = (beamLength - full) / (tuning.rangeMetres() - full);
        return 1.0 - (1.0 - behaviour.farForceFraction()) * across;
    }

    /**
     * The latch ramp: the force comes in linearly over {@code latchRampTicks}, so a latch is a pull
     * that builds rather than a jolt.
     *
     * @param ticksSinceLatch 1 on the first solved tick
     * @param behaviour the shared behaviour
     * @return a factor in {@code (0, 1]}, or 0 before the first tick
     */
    public static double latchRamp(long ticksSinceLatch, TractorBehaviour behaviour) {
        if (ticksSinceLatch <= 0L) {
            return 0.0;
        }
        return Math.min(1.0, (double) ticksSinceLatch / behaviour.latchRampTicks());
    }

    /**
     * One tick of strain: grows by the overload while the spring asks for more than the cap, and
     * bleeds off otherwise.
     *
     * @param strain the accumulated strain
     * @param overload {@link Result#overload}, non-negative
     * @param behaviour the shared behaviour
     * @return the next strain, non-negative
     */
    public static double strainStep(double strain, double overload, TractorBehaviour behaviour) {
        if (overload > 0.0) {
            return strain + overload;
        }
        return Math.max(0.0, strain - behaviour.strainDecayPerTick());
    }

    /**
     * Solves one link for one tick with the bare spring of ADR-0072 D2: no load integral.
     *
     * @param source the source ship's pinned body
     * @param target the target ship's pinned body
     * @param link what the link holds
     * @param forceCap the derated cap from {@link #forceCap}, newtons
     * @param behaviour the shared behaviour
     * @return the result; {@link Result#finite()} is false if anything was not a number
     */
    public static Result solve(Body source, Body target, Link link, double forceCap, TractorBehaviour behaviour) {
        return solve(source, target, link, false, 0.0, forceCap, behaviour);
    }

    /**
     * Solves one link for one tick with its load integral (ADR-0072 D13): the spring, plus the load it
     * has taken up along the beam, carried from the last tick in {@code loadIntegral} and advanced by
     * this tick's axial error. The caller keeps {@link Result#loadIntegral()} for the next tick.
     *
     * @param source the source ship's pinned body
     * @param target the target ship's pinned body
     * @param link what the link holds
     * @param loadIntegral {@code z} carried from the last tick, metre-seconds; zero at a latch
     * @param forceCap the derated cap from {@link #forceCap}, newtons
     * @param behaviour the shared behaviour
     * @return the result; {@link Result#finite()} is false if anything was not a number
     */
    public static Result solve(Body source, Body target, Link link, double loadIntegral, double forceCap,
            TractorBehaviour behaviour) {
        return solve(source, target, link, true, loadIntegral, forceCap, behaviour);
    }

    /**
     * One tick of the load integral before its anti-windup clamp: outside the deadband the axial error
     * accumulates — from zero, if what was taken up would push the target the wrong way — and within the
     * deadband what was taken up leaks away.
     *
     * @param loadIntegral {@code z}, metre-seconds
     * @param axialError {@code e · u_w}, metres; positive when the target stands beyond its rest point
     * @param behaviour the shared behaviour
     * @return the next {@code z}
     */
    public static double loadIntegralStep(double loadIntegral, double axialError, TractorBehaviour behaviour) {
        Objects.requireNonNull(behaviour, "behaviour");
        if (Math.abs(axialError) <= behaviour.loadDeadbandMetres()) {
            return loadIntegral * Math.exp(-behaviour.loadLeakPerSecond() * TractorBehaviour.TICK_SECONDS);
        }
        double carried = axialError * loadIntegral < 0.0 ? 0.0 : loadIntegral;
        return carried + axialError * TractorBehaviour.TICK_SECONDS;
    }

    private static Result solve(Body source, Body target, Link link, boolean integrate, double loadIntegral,
            double forceCap, TractorBehaviour behaviour) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(link, "link");
        Objects.requireNonNull(behaviour, "behaviour");
        WorldPoint emitterWorld = source.frame().toWorld(link.emitter());
        WorldPoint restWorld = source.frame().toWorld(link.restPoint());
        WorldPoint attachmentWorld = target.frame().toWorld(link.attachment());
        double beamLength = attachmentWorld.distanceTo(emitterWorld);
        WorldVector error = attachmentWorld.minus(restWorld);
        WorldVector relative;
        try {
            relative = target.velocityAt(attachmentWorld).minus(source.velocityAt(restWorld));
        } catch (IllegalArgumentException overflowed) {
            // The coordinate types refuse a non-finite component: a velocity so large its sum overflowed.
            // Reported as a non-finite result, which the caller drops as NUMERIC_FAULT — never an
            // exception out of the server tick.
            return nonFinite(emitterWorld, restWorld, attachmentWorld, beamLength, error, WorldVector.ZERO);
        }

        double mu;
        try {
            mu = effectiveMass(source, link.emitter(), target, link.attachment());
        } catch (IllegalStateException singular) {
            return nonFinite(emitterWorld, restWorld, attachmentWorld, beamLength, error, relative);
        }
        double omega = behaviour.omega();
        double stiffness = mu * omega * omega;
        double damping = 2.0 * behaviour.dampingRatio() * mu * omega;
        double cap = Math.min(Math.max(0.0, forceCap),
                accelerationCap(behaviour, source.mass().massKg(), target.mass().massKg()));
        // The load integral, along the beam's own axis only (D13); zero for the bare spring.
        double nextIntegral = 0.0;
        double lx = 0.0;
        double ly = 0.0;
        double lz = 0.0;
        double gain = mu * behaviour.loadIntegralPerSecondCubed();
        boolean loaded = integrate && finite(mu) && Double.isFinite(loadIntegral) && gain > 0.0;
        if (loaded) {
            WorldVector axis = source.frame().toWorld(link.holdDirection());
            nextIntegral = loadIntegralStep(loadIntegral, error.dot(axis), behaviour);
            double limit = cap / gain;
            nextIntegral = Math.max(-limit, Math.min(limit, nextIntegral));
            lx = gain * nextIntegral * axis.x();
            ly = gain * nextIntegral * axis.y();
            lz = gain * nextIntegral * axis.z();
        }
        // In doubles first, for the same reason: an overflowed gain times error must be reported, not thrown.
        double ux = -stiffness * error.x() - damping * relative.x();
        double uy = -stiffness * error.y() - damping * relative.y();
        double uz = -stiffness * error.z() - damping * relative.z();
        if (!finite(mu) || !Double.isFinite(ux) || !Double.isFinite(uy) || !Double.isFinite(uz)
                || !Double.isFinite(Math.sqrt(ux * ux + uy * uy + uz * uz)) || !Double.isFinite(nextIntegral)) {
            return nonFinite(emitterWorld, restWorld, attachmentWorld, beamLength, error, relative);
        }
        WorldVector unclamped = new WorldVector(ux, uy, uz);
        WorldVector loadForce = loaded ? new WorldVector(-lx, -ly, -lz) : WorldVector.ZERO;

        // The spring's ask, strained against on its own (D2), plus the load taken up (D13), within the cap.
        WorldVector force = clampMagnitude(loaded ? unclamped.plus(loadForce) : unclamped, cap);

        WorldVector torque = dampingTorque(source, target, behaviour, cap);

        ModelVector forceOnTargetModel = target.frame().toModel(force);
        ModelVector forceOnSourceModel = source.frame().toModel(force.scaled(-1.0));
        Wrench onTarget = Wrench.fromForceAt(
                forceOnTargetModel, link.attachment(), target.mass().centreOfMassInModel())
                .plus(new Wrench(ModelVector.ZERO, target.frame().toModel(torque)));
        Wrench onSource = Wrench.fromForceAt(
                forceOnSourceModel, link.emitter(), source.mass().centreOfMassInModel())
                .plus(new Wrench(ModelVector.ZERO, source.frame().toModel(torque.scaled(-1.0))));

        boolean finite = finite(beamLength) && finite(mu) && finite(error) && finite(relative)
                && finite(unclamped) && finite(force) && finite(torque)
                && finite(onTarget) && finite(onSource);
        return new Result(emitterWorld, restWorld, attachmentWorld, beamLength, error, relative, mu,
                unclamped, force, torque, onSource, onTarget, nextIntegral, loadForce, finite);
    }

    /**
     * The relative-spin damping torque on the target, world axes: {@code −c_rot·(ω_T − ω_S)}, with
     * {@code c_rot} the damping rate times the effective inertia about the relative spin axis, capped
     * at {@code cap · torqueArmMetres}.
     */
    static WorldVector dampingTorque(Body source, Body target, TractorBehaviour behaviour, double cap) {
        WorldVector relativeSpin = target.angular().minus(source.angular());
        double rate = relativeSpin.length();
        if (!(rate > 1e-12) || behaviour.angularDampingPerSecond() == 0.0) {
            return WorldVector.ZERO;
        }
        WorldVector axis = relativeSpin.scaled(1.0 / rate);
        double compliance = angularCompliance(source, axis) + angularCompliance(target, axis);
        double effectiveInertia = 1.0 / compliance;
        WorldVector torque = relativeSpin.scaled(-behaviour.angularDampingPerSecond() * effectiveInertia);
        return clampMagnitude(torque, cap * behaviour.torqueArmMetres());
    }

    private static double angularCompliance(Body body, WorldVector axis) {
        ModelVector n = body.frame().toModel(axis);
        return n.dot(body.inertia().inverseTimes(n));
    }

    /**
     * A vector shortened to a magnitude, or returned unchanged when already within it.
     *
     * @param vector the vector
     * @param cap the largest magnitude, non-negative
     * @return the clamped vector
     */
    public static WorldVector clampMagnitude(WorldVector vector, double cap) {
        double length = vector.length();
        if (!(length > cap)) {
            return vector;
        }
        if (!(cap > 0.0)) {
            return WorldVector.ZERO;
        }
        return vector.scaled(cap / length);
    }

    private static Result nonFinite(WorldPoint emitterWorld, WorldPoint restWorld, WorldPoint attachmentWorld,
            double beamLength, WorldVector error, WorldVector relative) {
        return new Result(emitterWorld, restWorld, attachmentWorld, beamLength, error, relative, Double.NaN,
                WorldVector.ZERO, WorldVector.ZERO, WorldVector.ZERO, Wrench.ZERO, Wrench.ZERO, 0.0,
                WorldVector.ZERO, false);
    }

    private static double clamp01(double value) {
        if (!(value > 0.0)) {
            return 0.0;
        }
        return Math.min(1.0, value);
    }

    private static boolean finite(double value) {
        return Double.isFinite(value);
    }

    private static boolean finite(WorldVector vector) {
        return finite(vector.x()) && finite(vector.y()) && finite(vector.z());
    }

    private static boolean finite(Wrench wrench) {
        ModelVector f = wrench.forceNewtons();
        ModelVector t = wrench.torqueNewtonMetres();
        return finite(f.x()) && finite(f.y()) && finite(f.z()) && finite(t.x()) && finite(t.y()) && finite(t.z());
    }
}
