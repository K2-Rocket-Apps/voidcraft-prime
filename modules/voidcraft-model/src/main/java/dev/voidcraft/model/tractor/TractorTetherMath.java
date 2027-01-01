package dev.voidcraft.model.tractor;

import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;

/**
 * A TOW beam as pure arithmetic: a one-sided tether at the crew's tow length (ADR-0081 D2).
 *
 * <p>A HOLD (ADR-0072 D2) carries a rest point rigidly with the source, so the target is held where it
 * was relative to the source in all three directions and its spin is damped to the source's. A tow is a
 * rope instead. With {@code E} the emitter (source model space), {@code A} the latched cell (target
 * model space), {@code ℓ} the tow length and {@code û} the beam's <em>current</em> direction from
 * {@code E_w} to {@code A_w}:
 *
 * <pre>
 *   L      = |A_w − E_w|,  a = L − ℓ              how far beyond the tow length the target stands
 *   v_ax   = (v_T(A_w) − v_S(E_w)) · û             how fast it is moving away along the beam
 *   r      = μ·(w_S(û) + w_T(û))                   the pair's mobility along the beam
 *   p      = v_ax / (rω²)                          its momentum along the beam over k
 *   z      = clamp(loadIntegralStep(w + p, a, v_ax), 0, cap/μκr)   D13's load, which only ever pulls
 *   T      = [a > 0]·(k·a + c·v_ax) + μκr·z        along the beam, toward the emitter when positive
 *   F_T    = −clamp(T, ±cap)·û at A,   F_S = +clamp(T, ±cap)·û at E
 *   w      = what the applied T took up, less p    carried to the next tick (TractorSpringMath#carriedLoad)
 * </pre>
 *
 * with {@code k = μω²} and {@code c = 2ζμω} on the same worst-axis generalised effective mass
 * {@link TractorSpringMath#effectiveMass} the hold uses, and the same caps, but at
 * {@link TractorBehaviour#TETHER_FREQUENCY_RATIO} times the hold's ω ({@link TractorBehaviour#tether()}): a rope
 * is stiffer than a hold's field, and a towed hull that fights its tether is held about its length rather than
 * stretching it by a sixth. So along a taut beam a tow is the hold's spring and load observer (ADR-0072 D2,
 * D13 and its correction), stiffer — including its
 * damping, which brakes a target closing on its length so it arrives there rather than overrunning it —
 * and inside its length it applies nothing: it never holds a target off. Across the beam, and in attitude,
 * it applies nothing either, and a towed hull trails and swings behind a turning ship. The one-sided
 * switch only ever removes force: the energy {@code ½k·(a⁺)² + kinetic} changes at {@code −c·ȧ²} while
 * taut and not at all while slack, so it is passive and cannot make the loop less stable.
 *
 * <p><b>What a tether cannot do.</b> Once a target is inside its length nothing holds it off. A tow reeled
 * in on free bodies stops at its length where the spring along the beam is critically damped; where the
 * pair is more mobile along the beam than across it the spring is softer and underdamped, the target
 * crosses its length still moving, and it coasts on toward the source, as a barge overruns a tug that
 * stops. A target with a load of its own — its engine, the ground — is held about its length instead, in
 * a small cycle while the load leaks inside its deadband. {@code TractorTowDockStabilityTest} measures
 * both.
 *
 * <p>Strain is the spring's own ask past the cap, as for a hold ({@link TractorSpringMath.Result#overload}):
 * a hull that snaps a tether taut faster than the beam can take up tears a light beam off, and a load
 * heavier than the cap is carried at the cap and paid for in heat.
 */
public final class TractorTetherMath {

    /** A beam shorter than this has no direction to pull along; it applies nothing. */
    static final double MIN_BEAM_METRES = 1.0e-6;

    private TractorTetherMath() {
    }

    /**
     * Solves one tow link for one tick.
     *
     * @param source the source ship's pinned body
     * @param target the target ship's pinned body
     * @param emitter {@code E}, the emitter cell centre in the source's model space
     * @param attachment {@code A}, the latched cell centre in the target's model space
     * @param towLength {@code ℓ}, the tether's length in metres, non-negative
     * @param loadIntegral {@code w} carried from the last tick, metre-seconds;
     *     {@link TractorSpringMath#FRESH_LOAD} at a latch
     * @param forceCap the derated cap from {@link TractorSpringMath#forceCap}, newtons
     * @param behaviour the shared behaviour; the tether solves with {@link TractorBehaviour#tether()}
     * @return the result: {@code restWorld} is where the tether's end would rest along the beam,
     *     {@code error} the stretch along it, {@code torque} zero; not {@link TractorSpringMath.Result#finite()}
     *     if anything was not a number
     */
    public static TractorSpringMath.Result solve(TractorSpringMath.Body source, TractorSpringMath.Body target,
            ModelPoint emitter, ModelPoint attachment, double towLength, double loadIntegral, double forceCap,
            TractorBehaviour behaviour) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(emitter, "emitter");
        Objects.requireNonNull(attachment, "attachment");
        Objects.requireNonNull(behaviour, "behaviour");
        return solve(source, target, emitter, attachment, towLength, loadIntegral, forceCap,
                TractorSpringMath.accelerationCap(behaviour, source.mass().massKg(), target.mass().massKg()),
                behaviour);
    }

    /**
     * Solves one tow link of a group (tractor v2, plan 3.2): as {@link #solve(TractorSpringMath.Body,
     * TractorSpringMath.Body, ModelPoint, ModelPoint, double, double, double, TractorBehaviour)}, clamped to the
     * group's acceleration cap, the sum of its beams'.
     *
     * @param source the source ship's pinned body
     * @param target the target ship's pinned body
     * @param emitter {@code E}, the emitter cell centre in the source's model space
     * @param attachment {@code A}, the latched cell centre in the target's model space
     * @param towLength {@code ℓ}, the tether's length in metres, non-negative
     * @param loadIntegral {@code w} carried from the last tick; {@link TractorSpringMath#FRESH_LOAD} at a latch
     * @param forceCap the group's derated cap, newtons
     * @param accelerationCap the most the group may pull, newtons
     * @param behaviour the shared behaviour; the tether solves with {@link TractorBehaviour#tether()}
     * @return the result, as the single beam's
     */
    public static TractorSpringMath.Result solve(TractorSpringMath.Body source, TractorSpringMath.Body target,
            ModelPoint emitter, ModelPoint attachment, double towLength, double loadIntegral, double forceCap,
            double accelerationCap, TractorBehaviour behaviour) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(emitter, "emitter");
        Objects.requireNonNull(attachment, "attachment");
        Objects.requireNonNull(behaviour, "behaviour");
        return solveTether(source, target, emitter, attachment, towLength, loadIntegral, forceCap, accelerationCap,
                behaviour.tether());
    }

    private static TractorSpringMath.Result solveTether(TractorSpringMath.Body source, TractorSpringMath.Body target,
            ModelPoint emitter, ModelPoint attachment, double towLength, double loadIntegral, double forceCap,
            double accelerationCap, TractorBehaviour behaviour) {
        WorldPoint emitterWorld = source.frame().toWorld(emitter);
        WorldPoint attachmentWorld = target.frame().toWorld(attachment);
        WorldVector beam = attachmentWorld.minus(emitterWorld);
        double length = beam.length();
        if (!Double.isFinite(length) || !Double.isFinite(towLength) || towLength < 0.0
                || Double.isInfinite(loadIntegral)) {
            return nonFinite(emitterWorld, attachmentWorld, length);
        }
        if (!(length > MIN_BEAM_METRES)) {
            // Grip and emitter coincide: nothing to pull along, and nothing strains.
            return new TractorSpringMath.Result(emitterWorld, emitterWorld, attachmentWorld, length, WorldVector.ZERO,
                    WorldVector.ZERO, 0.0, WorldVector.ZERO, WorldVector.ZERO, WorldVector.ZERO, Wrench.ZERO,
                    Wrench.ZERO, 0.0, WorldVector.ZERO, true);
        }
        WorldVector along = beam.scaled(1.0 / length);
        WorldPoint restWorld = emitterWorld.plus(along.scaled(towLength));
        double stretch = length - towLength;
        WorldVector relative;
        try {
            relative = target.velocityAt(attachmentWorld).minus(source.velocityAt(emitterWorld));
        } catch (IllegalArgumentException overflowed) {
            return nonFinite(emitterWorld, attachmentWorld, length);
        }
        double mu;
        try {
            mu = TractorSpringMath.effectiveMass(source, emitter, target, attachment);
        } catch (IllegalStateException singular) {
            return nonFinite(emitterWorld, attachmentWorld, length);
        }
        double omega = behaviour.omega();
        double stiffness = mu * omega * omega;
        double damping = 2.0 * behaviour.dampingRatio() * mu * omega;
        double cap = Math.min(Math.max(0.0, forceCap), Math.max(0.0, accelerationCap));
        double opening = relative.dot(along);
        // The spring's own ask: only a taut tether acts, pulling on its stretch and braking a target that
        // closes on its length; inside its length it asks nothing.
        double ask = stretch > 0.0 ? stiffness * stretch + damping * opening : 0.0;
        double ratio = Double.isFinite(mu)
                ? TractorSpringMath.mobilityRatio(source, emitter, target, attachment, along, mu)
                : 0.0;
        double gain = Double.isFinite(mu)
                ? mu * behaviour.loadIntegralPerSecondCubed()
                        * TractorSpringMath.observerRatio(source, emitter, target, attachment, along, mu, behaviour)
                : 0.0;
        boolean loaded = gain > 0.0 && Double.isFinite(gain);
        double load = 0.0;
        double shaped = 0.0;
        double momentum = 0.0;
        double limit = 0.0;
        if (loaded) {
            // D13's load observer along the beam, as a hold's: the spring's carried impulse less the momentum
            // it bought, one-sided, since a tether cannot take up a push.
            momentum = TractorSpringMath.momentumOverStiffness(opening, ratio, behaviour);
            double carried = Double.isNaN(loadIntegral) ? -momentum : loadIntegral;
            limit = cap / gain;
            shaped = Math.max(0.0, TractorSpringMath.loadShape(carried + momentum, stretch, behaviour));
            load = TractorSpringMath.loadIntegralStep(carried + momentum, stretch, opening, behaviour);
            load = Math.min(Math.max(0.0, load), limit);
        }
        double tension = ask + gain * load;
        if (!Double.isFinite(mu) || !Double.isFinite(ask) || !Double.isFinite(tension) || !Double.isFinite(load)) {
            return nonFinite(emitterWorld, attachmentWorld, length);
        }
        double carried = Math.max(-cap, Math.min(tension, cap));
        // What was carried to the next tick integrates the tension as applied: a slack tether, or a capped
        // one, takes up nothing it did not pull.
        double nextIntegral = loaded
                ? Math.max(0.0, TractorSpringMath.carriedLoad(shaped, load, momentum, stretch, -carried, gain,
                        stiffness, limit, behaviour) + momentum) - momentum
                : 0.0;
        WorldVector force = along.scaled(-carried);
        WorldVector unclamped = along.scaled(-ask);
        WorldVector loadForce = along.scaled(-gain * load);
        Wrench onTarget = Wrench.fromForceAt(
                target.frame().toModel(force), attachment, target.mass().centreOfMassInModel());
        Wrench onSource = Wrench.fromForceAt(
                source.frame().toModel(force.scaled(-1.0)), emitter, source.mass().centreOfMassInModel());
        boolean finite = finite(force) && finite(onTarget) && finite(onSource) && finite(relative)
                && Double.isFinite(nextIntegral);
        return new TractorSpringMath.Result(emitterWorld, restWorld, attachmentWorld, length, along.scaled(stretch),
                relative, mu, unclamped, force, WorldVector.ZERO, onSource, onTarget, nextIntegral, loadForce, finite);
    }

    private static TractorSpringMath.Result nonFinite(WorldPoint emitterWorld, WorldPoint attachmentWorld,
            double length) {
        return new TractorSpringMath.Result(emitterWorld, emitterWorld, attachmentWorld, length, WorldVector.ZERO,
                WorldVector.ZERO, Double.NaN, WorldVector.ZERO, WorldVector.ZERO, WorldVector.ZERO, Wrench.ZERO,
                Wrench.ZERO, 0.0, WorldVector.ZERO, false);
    }

    private static boolean finite(WorldVector vector) {
        return Double.isFinite(vector.x()) && Double.isFinite(vector.y()) && Double.isFinite(vector.z());
    }

    private static boolean finite(Wrench wrench) {
        ModelVector f = wrench.forceNewtons();
        ModelVector t = wrench.torqueNewtonMetres();
        return Double.isFinite(f.x()) && Double.isFinite(f.y()) && Double.isFinite(f.z())
                && Double.isFinite(t.x()) && Double.isFinite(t.y()) && Double.isFinite(t.z());
    }
}
