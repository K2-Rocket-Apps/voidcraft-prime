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
 * over-stiff exactly there. Along a direction {@code n} the two points' relative motion is
 * {@code ẍ = −r(ω²x + 2ζωẋ)} with {@code r = μ·(w_S(n) + w_T(n))}: a natural frequency {@code ω√r} and a
 * damping ratio {@code ζ√r}. Along the least favourable world axis {@code r = 1} and the pair is critically
 * damped at ω; along a more mobile direction {@code r} is smaller and the motion is softer and
 * <em>under</em>damped (a boom's tip, a dense core, one hull held by the ground); and because μ is taken
 * over the world axes only, {@code r} can exceed one slightly along a diagonal. Every case is stable — a
 * damped oscillator is, at any positive {@code r} — which {@code TractorStabilityTest} sweeps.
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
 * takes up the load it is holding against along the beam's own axis, as a winch takes up a load on its
 * line. It carries one number from tick to tick, {@code w} (metre-seconds), and takes up {@code z}:
 *
 * <pre>
 *   a      = e · u_w                       the axial error, metres
 *   ȧ      = v_rel · u_w                   how fast it grows, m/s
 *   p      = ȧ / (rω²)                     the pair's momentum along the beam over k, metre-seconds
 *   z      = w + p                         the load: the spring's impulse less the momentum it bought
 *   z      = 0              if |a| > d and a·z < 0    it never pushes a target past its rest point
 *   z     += (a + τ·ȧ)·Δt   while |a| > d             the spring's ask over k; τ = c/k = 2ζ/ω; Δt a tick
 *   z     ·= exp(−λ·Δt)     while |a| ≤ d             it lets go once the target is in place
 *   |μκr·z| ≤ the force cap                           anti-windup
 *   w      = z − p                         carried to the next tick
 *   F_w    = clamp(−(k·e + c·v_rel) − μκr·z·u_w)      within the same cap as the bare spring
 * </pre>
 *
 * <p>Outside the deadband the whole error is taken up, not its excess over the deadband: a grounded
 * target creeping in on a load that only matches its friction would otherwise stop just short of the
 * deadband with the beam holding its full friction for ever, never letting go, and heating.
 *
 * <p><b>The integral's gain is scaled by {@code r} along the beam</b> (the D13 correction). With the gain
 * {@code μκ} alone the loop along the beam is {@code s³ + 2ζωr·s² + ω²r·s + κr}, stable only while
 * {@code κ < 2ζω³r}: below {@code r ≈ 0.1} at the κ it shipped with (0.2) it grows without bound — a tug
 * with a long boom, or a hull held by the ground, swings wider every cycle until the beam overstrains. With the gain
 * {@code μκr} and the bare error it would be {@code s³ + 2ζωr·s² + ω²r·s + κr²}, Routh-stable for
 * {@code κ < 2ζω³} at every {@code r}; with the observer below it is stable at any κ. {@code r} is taken
 * along the beam itself, so it is exact for the axis the integral acts on: at most one along a world axis
 * (one along the worst, which set μ), and a little more along a diagonal.
 *
 * <p><b>Only a load is taken up, not the target's own motion.</b> D13 first integrated the bare axial
 * error, which took up the reel's tracking lag and every approach's error as if they were loads and made
 * every free-space pull overshoot its standoff. What is carried now is the spring's own impulse along the
 * beam over its stiffness, {@code w = ∫(a + τȧ)dt}, and the load is what that impulse did not buy in
 * momentum, {@code z = w + μ_ax·ȧ/k} with {@code μ_ax = μ/r} the pair's effective mass along the beam: a
 * disturbance observer on the balance {@code μ_ax·ä = F_spring + F_load + F_other}. With nothing else
 * pushing, {@code z} stays where it is — a reel's lag and a target's approach take up nothing — and only a
 * force the target does not answer with motion (a grounded hull's friction, a runner's engines) is taken
 * up, at the rate {@code κr/ω²}. The loop along the beam factors exactly into the bare spring and that
 * one real pole: {@code (s² + 2ζωr·s + ω²r)(s + κr/ω²)}, stable at every {@code κ} and {@code r} in
 * continuous time; {@link TractorBehaviour}'s bound on κ is kept as the margin the discrete cadence and
 * a hull the ground holds still spend.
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
     * @param loadIntegral {@code w} after this tick, metre-seconds: the spring's impulse along the beam over
     *     its stiffness, the state the caller carries to the next solve; zero when no load integral was
     *     asked for
     * @param loadForce the load taken up, as a force on the target, world axes, added to the spring's
     *     {@code unclampedForce} before the cap: {@code force = clamp(unclampedForce + loadForce)}; its
     *     magnitude is {@code μκr·z}, {@code z = w + ȧ/(rω²)}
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
        return solve(source, target, link, false, 0.0, forceCap,
                accelerationCap(behaviour, source.mass().massKg(), target.mass().massKg()), behaviour);
    }

    /**
     * Solves one link for one tick with its load integral (ADR-0072 D13): the spring, plus the load it
     * has taken up along the beam, carried from the last tick in {@code loadIntegral} and advanced by
     * this tick's axial ask. The caller keeps {@link Result#loadIntegral()} for the next tick.
     *
     * @param source the source ship's pinned body
     * @param target the target ship's pinned body
     * @param link what the link holds
     * @param loadIntegral {@code w} carried from the last tick, metre-seconds; {@link #FRESH_LOAD} at a latch
     * @param forceCap the derated cap from {@link #forceCap}, newtons
     * @param behaviour the shared behaviour
     * @return the result; {@link Result#finite()} is false if anything was not a number
     */
    public static Result solve(Body source, Body target, Link link, double loadIntegral, double forceCap,
            TractorBehaviour behaviour) {
        return solve(source, target, link, true, loadIntegral, forceCap,
                accelerationCap(behaviour, source.mass().massKg(), target.mass().massKg()), behaviour);
    }

    /**
     * Solves one link of a group (tractor v2, plan 3.2): as {@link #solve(Body, Body, Link, double, double,
     * TractorBehaviour)}, but clamped to the acceleration cap the caller gives rather than one beam's. A group of N
     * beams on one hull pulls as one beam with their caps together, so its acceleration cap is the sum of theirs:
     * N beams may pull N times what one may, as they could before they shared the load.
     *
     * @param source the source ship's pinned body
     * @param target the target ship's pinned body
     * @param link what the link holds
     * @param loadIntegral {@code w} carried from the last tick, metre-seconds; {@link #FRESH_LOAD} at a latch
     * @param forceCap the group's derated cap, newtons
     * @param accelerationCap the most the group may pull, newtons: the sum of its beams' {@link #accelerationCap}
     * @param behaviour the shared behaviour
     * @return the result; {@link Result#finite()} is false if anything was not a number
     */
    public static Result solve(Body source, Body target, Link link, double loadIntegral, double forceCap,
            double accelerationCap, TractorBehaviour behaviour) {
        return solve(source, target, link, true, loadIntegral, forceCap, accelerationCap, behaviour);
    }

    /**
     * How mobile the pair is along one direction, relative to the worst world axis the gains were set on:
     * {@code r = μ·(w_S(n) + w_T(n))}. The relative motion along {@code n} is {@code ẍ = −r·(F/μ)}; the load
     * integral's gain is scaled by it so its loop stays stable however small it is.
     *
     * @param source the source body
     * @param emitter the source's attachment point, its model space
     * @param target the target body
     * @param attachment the target's attachment point, its model space
     * @param direction the world direction, any non-zero length
     * @param effectiveMass μ, from {@link #effectiveMass}
     * @return {@code r}, positive
     */
    public static double mobilityRatio(Body source, ModelPoint emitter, Body target, ModelPoint attachment,
            WorldVector direction, double effectiveMass) {
        return effectiveMass
                * (pointMobility(source, emitter, direction) + pointMobility(target, attachment, direction));
    }

    /**
     * The mobility ratio the load observer's gain is scaled by: {@code r}, but no more than
     * {@code (ζω³/κ)·min(r_S, r_T)}, with {@code r_S = μ·w_S(n)} and {@code r_T = μ·w_T(n)} each hull's own
     * share of {@code r}. The observer's momentum term assumes both hulls free; when the ground holds one of
     * them only the other's share moves, and the loop then stays stable only while its gain is small against
     * that share. With the gain capped here it is stable, with a factor of two to spare, whichever of the two
     * the ground holds (ADR-0072, D13 correction). A share under {@value #IMMOVABLE_SHARE} of {@code r} is a
     * hull too heavy to swing on — the loop's motion there is that fraction of the other's, and it grows, if
     * at all, over minutes — and is left out, so a beam from a hull that heavy keeps the observer whole.
     *
     * @param source the source body
     * @param emitter the source's attachment point, its model space
     * @param target the target body
     * @param attachment the target's attachment point, its model space
     * @param direction the world direction, any non-zero length
     * @param effectiveMass μ, from {@link #effectiveMass}
     * @param behaviour the shared behaviour
     * @return the observer's ratio, non-negative, at most {@link #mobilityRatio}
     */
    public static double observerRatio(Body source, ModelPoint emitter, Body target, ModelPoint attachment,
            WorldVector direction, double effectiveMass, TractorBehaviour behaviour) {
        Objects.requireNonNull(behaviour, "behaviour");
        double sourceShare = effectiveMass * pointMobility(source, emitter, direction);
        double targetShare = effectiveMass * pointMobility(target, attachment, direction);
        double ratio = sourceShare + targetShare;
        double kappa = behaviour.loadIntegralPerSecondCubed();
        if (!(kappa > 0.0)) {
            return ratio;
        }
        double margin = behaviour.dampingRatio() * Math.pow(behaviour.omega(), 3) / kappa;
        double floor = IMMOVABLE_SHARE * ratio;
        double least = sourceShare < floor ? targetShare : targetShare < floor ? sourceShare
                : Math.min(sourceShare, targetShare);
        return Math.min(ratio, margin * least);
    }

    /** The share of the pair's mobility below which {@link #observerRatio} takes a hull to be immovable. */
    static final double IMMOVABLE_SHARE = 1.0e-4;

    /**
     * The load integral a link starts from — at its latch, and whenever it starts taking a load up along a
     * new axis: the load it holds is nothing, whatever the pair's momentum then. A solve reads it as
     * {@code w = −ȧ/(rω²)}, so {@code z = 0}. (A plain zero would read the pair's momentum at that moment
     * as a load some other force had bought, and pull against it until it decayed.)
     */
    public static final double FRESH_LOAD = Double.NaN;

    /**
     * The pair's momentum along the beam over the spring's stiffness, {@code μ_ax·ȧ/k = ȧ/(rω²)}: what a
     * solve adds to the carried {@code w} to find the load {@code z} it holds, and takes away again after
     * the step. Zero for a ratio that is not a positive number.
     *
     * @param axialRate {@code ȧ = v_rel · u_w}, m/s
     * @param ratio {@code r} along the beam, from {@link #mobilityRatio}
     * @param behaviour the shared behaviour
     * @return metre-seconds
     */
    public static double momentumOverStiffness(double axialRate, double ratio, TractorBehaviour behaviour) {
        Objects.requireNonNull(behaviour, "behaviour");
        if (!(ratio > 0.0) || !Double.isFinite(ratio) || !Double.isFinite(axialRate)) {
            return 0.0;
        }
        return axialRate / (ratio * behaviour.omega() * behaviour.omega());
    }

    /**
     * One tick of the load integral before its anti-windup clamp, for a target standing still against the
     * beam: {@link #loadIntegralStep(double, double, double, TractorBehaviour)} with no axial speed.
     *
     * @param loadIntegral {@code z}, metre-seconds
     * @param axialError {@code e · u_w}, metres; positive when the target stands beyond its rest point
     * @param behaviour the shared behaviour
     * @return the next {@code z}
     */
    public static double loadIntegralStep(double loadIntegral, double axialError, TractorBehaviour behaviour) {
        return loadIntegralStep(loadIntegral, axialError, 0.0, behaviour);
    }

    /**
     * One tick of the load taken up, {@code z}, before its anti-windup clamp: outside the deadband the
     * spring's axial ask over its stiffness, {@code a + τ·ȧ} with {@code τ = 2ζ/ω}, accumulates — from zero,
     * if what was taken up would push the target the wrong way — and within the deadband what was taken up
     * leaks away. A solve advances {@code w + ȧ/(rω²)} with it ({@link #momentumOverStiffness}).
     *
     * @param loadIntegral {@code z}, metre-seconds
     * @param axialError {@code a = e · u_w}, metres; positive when the target stands beyond its rest point
     * @param axialRate {@code ȧ = v_rel · u_w}, m/s; positive while the target draws away from its rest point
     * @param behaviour the shared behaviour
     * @return the next {@code z}
     */
    public static double loadIntegralStep(double loadIntegral, double axialError, double axialRate,
            TractorBehaviour behaviour) {
        double shaped = loadShape(loadIntegral, axialError, behaviour);
        if (Math.abs(axialError) <= behaviour.loadDeadbandMetres()) {
            return shaped;
        }
        double lead = 2.0 * behaviour.dampingRatio() / behaviour.omega();
        return shaped + (axialError + lead * axialRate) * TractorBehaviour.TICK_SECONDS;
    }

    /**
     * The load taken up, shaped before a tick adds to it: inside the deadband it leaks, and outside it a load
     * that would push the target past its rest point is dropped.
     *
     * @param load {@code z}, metre-seconds
     * @param axialError {@code a = e · u_w}, metres
     * @param behaviour the shared behaviour
     * @return the shaped {@code z}
     */
    public static double loadShape(double load, double axialError, TractorBehaviour behaviour) {
        Objects.requireNonNull(behaviour, "behaviour");
        if (Math.abs(axialError) <= behaviour.loadDeadbandMetres()) {
            return load * Math.exp(-behaviour.loadLeakPerSecond() * TractorBehaviour.TICK_SECONDS);
        }
        return axialError * load < 0.0 ? 0.0 : load;
    }

    /**
     * What a solve carries to the next tick, {@code w}, once its force is known: the shaped load plus the
     * tick's share of what was actually applied along the beam — {@code −(F_applied + μκr·z)/k}, which is
     * the spring's ask {@code a + τȧ} unless the cap or a one-sided tether took some of it away — within the
     * anti-windup limit, less the momentum term. Integrating the force as applied, not as asked, is what
     * keeps the observer honest when a clamp bites: a capped pull or a slack tether is not a load.
     *
     * @param shaped {@link #loadShape} of this tick's {@code z}
     * @param load the {@code z} this tick's force used
     * @param momentum {@link #momentumOverStiffness} this tick
     * @param axialError {@code a}, metres
     * @param appliedAxial the force applied to the target along the beam, newtons
     * @param gain {@code μκr}
     * @param stiffness {@code k = μω²}
     * @param limit the anti-windup limit on {@code |z|}
     * @param behaviour the shared behaviour
     * @return {@code w} for the next tick
     */
    public static double carriedLoad(double shaped, double load, double momentum, double axialError,
            double appliedAxial, double gain, double stiffness, double limit, TractorBehaviour behaviour) {
        if (Math.abs(axialError) <= behaviour.loadDeadbandMetres()) {
            return load - momentum;
        }
        double settled = shaped - (appliedAxial + gain * load) / stiffness * TractorBehaviour.TICK_SECONDS;
        return Math.max(-limit, Math.min(limit, settled)) - momentum;
    }

    private static Result solve(Body source, Body target, Link link, boolean integrate, double loadIntegral,
            double forceCap, double accelerationCap, TractorBehaviour behaviour) {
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
        double cap = Math.min(Math.max(0.0, forceCap), Math.max(0.0, accelerationCap));
        // The load taken up along the beam's own axis only (D13); zero for the bare spring. Its gain is μκr,
        // with r the pair's mobility along the beam over the worst axis's, and the load is the spring's
        // carried impulse less the momentum it bought (see the class comment).
        double nextIntegral = 0.0;
        double lx = 0.0;
        double ly = 0.0;
        double lz = 0.0;
        WorldVector axis = source.frame().toWorld(link.holdDirection());
        double ratio = 0.0;
        double gain = 0.0;
        if (integrate && finite(mu)) {
            ratio = mobilityRatio(source, link.emitter(), target, link.attachment(), axis, mu);
            gain = mu * behaviour.loadIntegralPerSecondCubed()
                    * observerRatio(source, link.emitter(), target, link.attachment(), axis, mu, behaviour);
        }
        boolean loaded = integrate && finite(mu) && !Double.isInfinite(loadIntegral) && Double.isFinite(gain)
                && gain > 0.0;
        double axial = 0.0;
        double momentum = 0.0;
        double shaped = 0.0;
        double load = 0.0;
        double limit = 0.0;
        if (loaded) {
            axial = error.dot(axis);
            double rate = relative.dot(axis);
            momentum = momentumOverStiffness(rate, ratio, behaviour);
            double carried = Double.isNaN(loadIntegral) ? -momentum : loadIntegral;
            shaped = loadShape(carried + momentum, axial, behaviour);
            load = loadIntegralStep(carried + momentum, axial, rate, behaviour);
            limit = cap / gain;
            load = Math.max(-limit, Math.min(limit, load));
            lx = gain * load * axis.x();
            ly = gain * load * axis.y();
            lz = gain * load * axis.z();
        }
        // In doubles first, for the same reason: an overflowed gain times error must be reported, not thrown.
        double ux = -stiffness * error.x() - damping * relative.x();
        double uy = -stiffness * error.y() - damping * relative.y();
        double uz = -stiffness * error.z() - damping * relative.z();
        if (!finite(mu) || !Double.isFinite(ux) || !Double.isFinite(uy) || !Double.isFinite(uz)
                || !Double.isFinite(Math.sqrt(ux * ux + uy * uy + uz * uz)) || !Double.isFinite(load)) {
            return nonFinite(emitterWorld, restWorld, attachmentWorld, beamLength, error, relative);
        }
        WorldVector unclamped = new WorldVector(ux, uy, uz);
        WorldVector loadForce = loaded ? new WorldVector(-lx, -ly, -lz) : WorldVector.ZERO;

        // The spring's ask, strained against on its own (D2), plus the load taken up (D13), within the cap.
        WorldVector force = clampMagnitude(loaded ? unclamped.plus(loadForce) : unclamped, cap);
        if (loaded) {
            nextIntegral = carriedLoad(shaped, load, momentum, axial, force.dot(axis), gain, stiffness, limit,
                    behaviour);
        }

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
                && finite(onTarget) && finite(onSource) && Double.isFinite(nextIntegral);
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
