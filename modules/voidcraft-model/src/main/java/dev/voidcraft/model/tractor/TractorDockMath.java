package dev.voidcraft.model.tractor;

import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;

/**
 * A DOCK beam as pure arithmetic (ADR-0081 D3): lead a craft to a dock point on the source hull, turn her
 * to the dock's attitude, slowly, and hold her there.
 *
 * <p><b>Position.</b> A hold's spring and load integral (ADR-0072 D2, D13), with three differences. The
 * point held is the craft's own reference point {@code R} (target model space) — for a hangar craft the
 * cell her hull origin sits at when she is docked — not the latched cell. The force is applied at her
 * centre of mass {@code C}, so the position loop never turns her: a craft whose reference point is on her
 * belly, towed against a drag that force applied at {@code R} would have to overcome, would be pitched by
 * it, and the attitude spring, which has no integral, would hold her a few degrees off the dock's
 * attitude for as long as the drag lasted — seven, for the Tender's shuttle in the harness. Turning her is
 * the attitude loop's alone. And the rest point {@code P*} (source model space) is not fixed:
 * {@link #advance} carries it from where
 * the craft was when DOCK began to the dock point {@code D} at {@code dockApproachMetresPerSecond}, and
 * waits whenever the craft lags more than {@code dockLeadMetres} behind it. So the craft closes at the
 * approach speed however far out she started, and arrives gently: the spring only ever has a short error
 * to work on. A dock's error has no one beam axis, so the load observer (ADR-0072 D13 and its correction)
 * is a vector here, on the pair's mobility matrix {@code W = W_S(E) + W_T(C)} (relative acceleration per
 * newton, world axes) and its inverse, the effective-mass matrix {@code M = W⁻¹}:
 *
 * <pre>
 *   e      = R_w − P*_w,   v = v_T(R_w) − v_S(P*_w)
 *   p      = M·v / k                                the pair's momentum over k
 *   z      = step(w + p, e, v)                      per world axis, the deadband on |e|
 *   F      = clamp(−(k·e + c·v) − μ²κ·W·z)          k = μω², c = 2ζμω, μ at E and C
 *   w      = z − p                                  carried to the next tick
 * </pre>
 *
 * <p>With nothing else pushing, {@code k·ż = −μ²κ·W·z}: the load decays on {@code κ·μW/ω²}, whose
 * eigenvalues are the mobility ratios {@code r} along its principal directions, and the position loop is
 * the hold's bare spring; along any one direction it is a hold's scalar observer
 * ({@code μ²κ·w(u) = μκr}).
 *
 * <p><b>Attitude.</b> The craft's forward and up axes (target model) are turned onto the dock's (source
 * model) by a rotational spring on the pair's effective inertia {@code I} about the correction axis, at
 * the same ω and ζ, whose asked relative spin is limited to {@code dockTurnRadiansPerSecond}:
 *
 * <pre>
 *   θ      = the rotation vector taking the craft's attitude to the dock's, world axes
 *   ω*     = clamp((ω / 2ζ)·θ, dockTurnRadiansPerSecond)
 *   τ      = −2ζω·I·((ω_T − ω_S) − ω*)             = I·ω²·θ − 2ζω·I·(ω_T − ω_S) while unclamped
 * </pre>
 *
 * capped at the force cap times {@code torqueArmMetres}, like a hold's damping torque. Inside the rate
 * limit the rotational loop is the translational one's second-order form at the same ω and ζ, so the
 * stability table of ADR-0072 D2 is its table; outside it, it is a damper toward a constant spin.
 *
 * <p>The craft receives {@code F} at {@code C} and {@code τ}; the source {@code −F} at its emitter and
 * {@code −τ}. Linear momentum is conserved; angular momentum is not, on purpose, as for a hold.
 */
public final class TractorDockMath {

    private TractorDockMath() {
    }

    /**
     * What a docking link holds.
     *
     * @param emitter {@code E}, the emitter cell centre, source model space: where the reaction is applied
     * @param rest {@code P*}, the rest point this tick, source model space
     * @param dock {@code D}, the dock point, source model space
     * @param dockForward the dock's forward axis, source model axes, unit
     * @param dockUp the dock's up axis, source model axes, unit, perpendicular to {@code dockForward}
     * @param reference {@code R}, the craft's reference point, target model space
     * @param craftForward the craft's forward axis, target model axes, unit
     * @param craftUp the craft's up axis, target model axes, unit, perpendicular to {@code craftForward}
     */
    public record Link(ModelPoint emitter, ModelPoint rest, ModelPoint dock, ModelVector dockForward,
            ModelVector dockUp, ModelPoint reference, ModelVector craftForward, ModelVector craftUp) {

        public Link {
            Objects.requireNonNull(emitter, "emitter");
            Objects.requireNonNull(rest, "rest");
            Objects.requireNonNull(dock, "dock");
            Objects.requireNonNull(reference, "reference");
            requireFrame(dockForward, dockUp, "dock");
            requireFrame(craftForward, craftUp, "craft");
        }

        /**
         * This link with its rest point moved.
         *
         * @param next the new rest point, source model space
         * @return the link
         */
        public Link withRest(ModelPoint next) {
            return new Link(emitter, next, dock, dockForward, dockUp, reference, craftForward, craftUp);
        }

        private static void requireFrame(ModelVector forward, ModelVector up, String name) {
            Objects.requireNonNull(forward, name + "Forward");
            Objects.requireNonNull(up, name + "Up");
            if (!(Math.abs(forward.length() - 1.0) < 1e-6) || !(Math.abs(up.length() - 1.0) < 1e-6)) {
                throw new IllegalArgumentException(name + " axes must be unit vectors");
            }
            if (!(Math.abs(forward.dot(up)) < 1e-6)) {
                throw new IllegalArgumentException(name + " forward and up must be perpendicular");
            }
        }
    }

    /**
     * One DOCK solve.
     *
     * @param spring the position spring's result, as a hold's: {@code attachmentWorld} is {@code R_w},
     *     {@code restWorld} is {@code P*_w}, {@code torque} is the alignment torque; its scalar
     *     {@code loadIntegral} is zero, the vector one is {@link #loadIntegral}
     * @param loadIntegral {@code w} after this tick, world axes, metre-seconds
     * @param attitudeErrorRadians the angle between the craft's attitude and the dock's
     * @param distanceToDockMetres how far {@code R_w} stands from {@code D_w}
     */
    public record Result(TractorSpringMath.Result spring, WorldVector loadIntegral, double attitudeErrorRadians,
            double distanceToDockMetres) {

        public Result {
            Objects.requireNonNull(spring, "spring");
            Objects.requireNonNull(loadIntegral, "loadIntegral");
        }

        /** @return whether every input and output was a finite number */
        public boolean finite() {
            return spring.finite() && Double.isFinite(attitudeErrorRadians) && Double.isFinite(distanceToDockMetres);
        }

        /**
         * Whether the craft is docked: the rest point has reached the dock, and she stands within the
         * behaviour's position, attitude and speed tolerances of it.
         *
         * @param restAtDock whether {@link #advance} has carried the rest point all the way
         * @param behaviour the shared behaviour
         * @return true when DOCKED
         */
        public boolean docked(boolean restAtDock, TractorBehaviour behaviour) {
            return restAtDock && finite()
                    && distanceToDockMetres <= behaviour.dockedPositionMetres()
                    && Math.toDegrees(attitudeErrorRadians) <= behaviour.dockedAttitudeDegrees()
                    && spring.relativeVelocity().length() <= behaviour.dockedSpeedMetresPerSecond();
        }
    }

    /**
     * One tick of the rest point's approach: toward the dock by at most one tick's approach, and not at
     * all while the craft lags more than {@code dockLeadMetres} behind it.
     *
     * @param rest the rest point, source model space
     * @param dock the dock point, source model space
     * @param lagMetres how far the craft's reference point stands from the rest point now
     * @param behaviour the shared behaviour
     * @return the next rest point
     */
    public static ModelPoint advance(ModelPoint rest, ModelPoint dock, double lagMetres, TractorBehaviour behaviour) {
        Objects.requireNonNull(rest, "rest");
        Objects.requireNonNull(dock, "dock");
        Objects.requireNonNull(behaviour, "behaviour");
        if (!(lagMetres <= behaviour.dockLeadMetres())) {
            return rest;
        }
        ModelVector toDock = dock.minus(rest);
        double remaining = toDock.length();
        double step = behaviour.dockApproachMetresPerTick();
        if (remaining <= step) {
            return dock;
        }
        return rest.plus(toDock.scaled(step / remaining));
    }

    /**
     * Solves one docking link for one tick.
     *
     * @param source the carrier's pinned body
     * @param target the craft's pinned body
     * @param link what the link holds
     * @param loadIntegral {@code w} carried from the last tick, world axes; null at the start, which holds no
     *     load whatever the pair's momentum then ({@link TractorSpringMath#FRESH_LOAD})
     * @param forceCap the derated cap from {@link TractorSpringMath#forceCap}, newtons
     * @param behaviour the shared behaviour
     * @return the result; not {@link Result#finite()} if anything was not a number
     */
    public static Result solve(TractorSpringMath.Body source, TractorSpringMath.Body target, Link link,
            WorldVector loadIntegral, double forceCap, TractorBehaviour behaviour) {
        return solve(source, target, link, loadIntegral, forceCap,
                TractorSpringMath.accelerationCap(behaviour, source.mass().massKg(), target.mass().massKg()),
                behaviour);
    }

    /**
     * Solves one DOCK link of a group (tractor v2, plan 3.2): as the single beam's, clamped to the group's
     * acceleration cap, the sum of its beams'.
     *
     * @param source the carrier's pinned body
     * @param target the craft's pinned body
     * @param link what the link holds
     * @param loadIntegral {@code w} carried from the last tick, world axes; null at the start
     * @param forceCap the group's derated cap, newtons
     * @param accelerationCap the most the group may pull, newtons
     * @param behaviour the shared behaviour
     * @return the result; not {@link Result#finite()} if anything was not a number
     */
    public static Result solve(TractorSpringMath.Body source, TractorSpringMath.Body target, Link link,
            WorldVector loadIntegral, double forceCap, double accelerationCap, TractorBehaviour behaviour) {
        try {
            return solveChecked(source, target, link, loadIntegral, forceCap, accelerationCap, behaviour);
        } catch (IllegalArgumentException overflowed) {
            // The coordinate types refuse a non-finite component: reported as a non-finite result, which the
            // caller drops as NUMERIC_FAULT, never an exception out of the server tick.
            WorldPoint origin = source.frame().toWorld(link.emitter());
            return nonFinite(origin, origin, origin, 0.0, WorldVector.ZERO);
        }
    }

    private static Result solveChecked(TractorSpringMath.Body source, TractorSpringMath.Body target, Link link,
            WorldVector loadIntegral, double forceCap, double accelerationCap, TractorBehaviour behaviour) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(link, "link");
        Objects.requireNonNull(behaviour, "behaviour");
        WorldPoint emitterWorld = source.frame().toWorld(link.emitter());
        WorldPoint restWorld = source.frame().toWorld(link.rest());
        WorldPoint dockWorld = source.frame().toWorld(link.dock());
        WorldPoint referenceWorld = target.frame().toWorld(link.reference());
        double beamLength = referenceWorld.distanceTo(emitterWorld);
        double toDock = referenceWorld.distanceTo(dockWorld);
        WorldVector error = referenceWorld.minus(restWorld);
        // The force goes through the craft's centre of mass, so it is her effective mass there that the
        // spring sees: her reference point moves under it with her centre, and turning is the attitude loop's.
        ModelPoint centre = target.mass().centreOfMassInModel();
        WorldVector relative;
        double mu;
        try {
            relative = target.velocityAt(referenceWorld).minus(source.velocityAt(restWorld));
            mu = TractorSpringMath.effectiveMass(source, link.emitter(), target, centre);
        } catch (IllegalArgumentException | IllegalStateException unusable) {
            return nonFinite(emitterWorld, restWorld, referenceWorld, beamLength, error);
        }
        double omega = behaviour.omega();
        double zeta = behaviour.dampingRatio();
        double stiffness = mu * omega * omega;
        double damping = 2.0 * zeta * mu * omega;
        double cap = Math.min(Math.max(0.0, forceCap), Math.max(0.0, accelerationCap));

        double[][] mobility = mobilityMatrix(source, link.emitter(), target, centre);
        // The observer's gain, scaled down as a hold's is (TractorSpringMath#observerRatio) so the loop stays
        // stable when the ground holds either hull: the least favourable world axis sets it.
        double kappa = Double.isFinite(mu)
                ? behaviour.loadIntegralPerSecondCubed() * heldScale(source, target, link.emitter(), centre, mu,
                        behaviour)
                : 0.0;
        double[][] mass = inverse(mobility);
        WorldVector next = WorldVector.ZERO;
        WorldVector loadForce = WorldVector.ZERO;
        WorldVector momentum = WorldVector.ZERO;
        WorldVector shaped = WorldVector.ZERO;
        boolean within = error.length() <= behaviour.loadDeadbandMetres();
        boolean loaded = kappa > 0.0 && Double.isFinite(mu) && mass != null;
        if (loaded) {
            momentum = times(mass, relative).scaled(1.0 / stiffness);
            WorldVector held = loadIntegral == null ? WorldVector.ZERO : loadIntegral.plus(momentum);
            double lead = 2.0 * zeta / omega;
            WorldVector load;
            if (within) {
                double decay = Math.exp(-behaviour.loadLeakPerSecond() * TractorBehaviour.TICK_SECONDS);
                shaped = held.scaled(decay);
                load = shaped;
            } else {
                shaped = new WorldVector(shape(held.x(), error.x()), shape(held.y(), error.y()),
                        shape(held.z(), error.z()));
                load = shaped.plus(error.plus(relative.scaled(lead)).scaled(TractorBehaviour.TICK_SECONDS));
            }
            load = withinCap(load, mobility, mu * mu * kappa, cap);
            loadForce = times(mobility, load).scaled(-mu * mu * kappa);
            next = load;
        }
        double ux = -stiffness * error.x() - damping * relative.x();
        double uy = -stiffness * error.y() - damping * relative.y();
        double uz = -stiffness * error.z() - damping * relative.z();
        if (!Double.isFinite(mu) || !Double.isFinite(ux) || !Double.isFinite(uy) || !Double.isFinite(uz)
                || !finite(next) || !finite(loadForce)) {
            return nonFinite(emitterWorld, restWorld, referenceWorld, beamLength, error);
        }
        WorldVector unclamped = new WorldVector(ux, uy, uz);
        WorldVector force = TractorSpringMath.clampMagnitude(unclamped.plus(loadForce), cap);
        if (loaded) {
            // Carried to the next tick: the shaped load plus the force as applied, not as asked (see
            // TractorSpringMath#carriedLoad), within the cap, less the momentum term.
            WorldVector settled = within
                    ? next
                    : shaped.minus(force.minus(loadForce).scaled(TractorBehaviour.TICK_SECONDS / stiffness));
            next = withinCap(settled, mobility, mu * mu * kappa, cap).minus(momentum);
        }

        Alignment alignment = alignment(source, target, link);
        WorldVector torque = alignmentTorque(source, target, alignment.error(), behaviour, cap);

        Wrench onTarget = Wrench.fromForceAt(target.frame().toModel(force), centre, centre)
                .plus(new Wrench(ModelVector.ZERO, target.frame().toModel(torque)));
        Wrench onSource = Wrench.fromForceAt(
                source.frame().toModel(force.scaled(-1.0)), link.emitter(), source.mass().centreOfMassInModel())
                .plus(new Wrench(ModelVector.ZERO, source.frame().toModel(torque.scaled(-1.0))));
        boolean finite = finite(force) && finite(torque) && finite(onTarget) && finite(onSource)
                && Double.isFinite(alignment.angle()) && finite(next);
        TractorSpringMath.Result spring = new TractorSpringMath.Result(emitterWorld, restWorld, referenceWorld,
                beamLength, error, relative, mu, unclamped, force, torque, onSource, onTarget, 0.0, loadForce, finite);
        return new Result(spring, next, alignment.angle(), toDock);
    }

    /** The least, over the world axes, of the observer's ratio over the pair's whole mobility ratio. */
    private static double heldScale(TractorSpringMath.Body source, TractorSpringMath.Body target, ModelPoint emitter,
            ModelPoint centre, double mu, TractorBehaviour behaviour) {
        double scale = 1.0;
        WorldVector[] axes = {new WorldVector(1, 0, 0), new WorldVector(0, 1, 0), new WorldVector(0, 0, 1)};
        for (WorldVector axis : axes) {
            double whole = TractorSpringMath.mobilityRatio(source, emitter, target, centre, axis, mu);
            double held = TractorSpringMath.observerRatio(source, emitter, target, centre, axis, mu, behaviour);
            if (whole > 0.0) {
                scale = Math.min(scale, held / whole);
            }
        }
        return scale;
    }

    /** D13's shaping for one axis of the load: dropped when it would push the craft past its rest point. */
    private static double shape(double load, double error) {
        return error * load < 0.0 ? 0.0 : load;
    }

    /** A load scaled down, if need be, so the force it asks, {@code gain·W·z}, is within the cap. */
    private static WorldVector withinCap(WorldVector load, double[][] mobility, double gain, double cap) {
        double magnitude = times(mobility, load).length() * gain;
        return magnitude > cap && magnitude > 0.0 ? load.scaled(cap / magnitude) : load;
    }

    /**
     * The pair's mobility matrix, world axes: column {@code j} is how the craft's point accelerates away from
     * the carrier's emitter under a newton along world axis {@code j} at the one and its reaction at the
     * other, {@code W = W_S(E) + W_T(P)} with {@code W_B(P)·f = f/m + (I⁻¹(r × f)) × r}; the DOCK solve takes
     * {@code P} at the craft's centre of mass, where its force is applied.
     */
    static double[][] mobilityMatrix(TractorSpringMath.Body source, ModelPoint emitter, TractorSpringMath.Body target,
            ModelPoint reference) {
        double[][] matrix = new double[3][3];
        WorldVector[] axes = {new WorldVector(1, 0, 0), new WorldVector(0, 1, 0), new WorldVector(0, 0, 1)};
        for (int j = 0; j < 3; j++) {
            WorldVector column = pointResponse(source, emitter, axes[j])
                    .plus(pointResponse(target, reference, axes[j]));
            matrix[0][j] = column.x();
            matrix[1][j] = column.y();
            matrix[2][j] = column.z();
        }
        return matrix;
    }

    private static WorldVector pointResponse(TractorSpringMath.Body body, ModelPoint point, WorldVector force) {
        ModelVector f = body.frame().toModel(force);
        ModelVector arm = point.minus(body.mass().centreOfMassInModel());
        ModelVector spin = body.inertia().inverseTimes(arm.cross(f));
        ModelVector acceleration = f.scaled(1.0 / body.mass().massKg()).plus(spin.cross(arm));
        return body.frame().toWorld(acceleration);
    }

    /** The inverse of a 3×3 matrix, or null if it has none worth the name. */
    static double[][] inverse(double[][] m) {
        double c00 = m[1][1] * m[2][2] - m[1][2] * m[2][1];
        double c01 = m[1][2] * m[2][0] - m[1][0] * m[2][2];
        double c02 = m[1][0] * m[2][1] - m[1][1] * m[2][0];
        double det = m[0][0] * c00 + m[0][1] * c01 + m[0][2] * c02;
        if (!(Math.abs(det) > 0.0) || !Double.isFinite(det)) {
            return null;
        }
        double[][] inv = new double[3][3];
        inv[0][0] = c00 / det;
        inv[1][0] = c01 / det;
        inv[2][0] = c02 / det;
        inv[0][1] = (m[0][2] * m[2][1] - m[0][1] * m[2][2]) / det;
        inv[1][1] = (m[0][0] * m[2][2] - m[0][2] * m[2][0]) / det;
        inv[2][1] = (m[0][1] * m[2][0] - m[0][0] * m[2][1]) / det;
        inv[0][2] = (m[0][1] * m[1][2] - m[0][2] * m[1][1]) / det;
        inv[1][2] = (m[0][2] * m[1][0] - m[0][0] * m[1][2]) / det;
        inv[2][2] = (m[0][0] * m[1][1] - m[0][1] * m[1][0]) / det;
        for (double[] row : inv) {
            for (double value : row) {
                if (!Double.isFinite(value)) {
                    return null;
                }
            }
        }
        return inv;
    }

    static WorldVector times(double[][] m, WorldVector v) {
        return new WorldVector(
                m[0][0] * v.x() + m[0][1] * v.y() + m[0][2] * v.z(),
                m[1][0] * v.x() + m[1][1] * v.y() + m[1][2] * v.z(),
                m[2][0] * v.x() + m[2][1] * v.y() + m[2][2] * v.z());
    }

    /**
     * The attitude error: the rotation vector, world axes, that turns the craft's forward and up onto the
     * dock's, and its angle.
     *
     * @param error the rotation vector, radians about its own axis
     * @param angle its magnitude, radians, 0..π
     */
    record Alignment(WorldVector error, double angle) {
    }

    static Alignment alignment(TractorSpringMath.Body source, TractorSpringMath.Body target, Link link) {
        WorldVector wantForward = unit(source.frame().toWorld(link.dockForward()));
        WorldVector wantUp = unit(source.frame().toWorld(link.dockUp()));
        WorldVector haveForward = unit(target.frame().toWorld(link.craftForward()));
        WorldVector haveUp = unit(target.frame().toWorld(link.craftUp()));
        return rotationBetween(haveForward, haveUp, wantForward, wantUp);
    }

    /**
     * The rotation vector taking one orthonormal frame (forward, up, forward × up) onto another: the axis
     * and angle of {@code M = D·Cᵀ}, with {@code C}'s and {@code D}'s columns the two frames' axes.
     */
    static Alignment rotationBetween(WorldVector haveForward, WorldVector haveUp, WorldVector wantForward,
            WorldVector wantUp) {
        WorldVector haveSide = haveForward.cross(haveUp);
        WorldVector wantSide = wantForward.cross(wantUp);
        WorldVector[] have = {haveForward, haveUp, haveSide};
        WorldVector[] want = {wantForward, wantUp, wantSide};
        double[][] m = new double[3][3];
        for (int k = 0; k < 3; k++) {
            double[] d = {want[k].x(), want[k].y(), want[k].z()};
            double[] c = {have[k].x(), have[k].y(), have[k].z()};
            for (int i = 0; i < 3; i++) {
                for (int j = 0; j < 3; j++) {
                    m[i][j] += d[i] * c[j];
                }
            }
        }
        double trace = m[0][0] + m[1][1] + m[2][2];
        double cos = Math.max(-1.0, Math.min(1.0, (trace - 1.0) / 2.0));
        double angle = Math.acos(cos);
        if (angle < 1e-9) {
            return new Alignment(WorldVector.ZERO, 0.0);
        }
        double sin = Math.sin(angle);
        double ax;
        double ay;
        double az;
        if (sin > 1e-6) {
            ax = (m[2][1] - m[1][2]) / (2.0 * sin);
            ay = (m[0][2] - m[2][0]) / (2.0 * sin);
            az = (m[1][0] - m[0][1]) / (2.0 * sin);
        } else {
            // A half turn: M = 2nnᵀ − I, so the axis is the largest column of M + I.
            double xx = Math.sqrt(Math.max(0.0, (m[0][0] + 1.0) / 2.0));
            double yy = Math.sqrt(Math.max(0.0, (m[1][1] + 1.0) / 2.0));
            double zz = Math.sqrt(Math.max(0.0, (m[2][2] + 1.0) / 2.0));
            if (xx >= yy && xx >= zz) {
                ax = xx;
                ay = (m[0][1] + m[1][0]) / (4.0 * xx);
                az = (m[0][2] + m[2][0]) / (4.0 * xx);
            } else if (yy >= zz) {
                ay = yy;
                ax = (m[0][1] + m[1][0]) / (4.0 * yy);
                az = (m[1][2] + m[2][1]) / (4.0 * yy);
            } else {
                az = zz;
                ax = (m[0][2] + m[2][0]) / (4.0 * zz);
                ay = (m[1][2] + m[2][1]) / (4.0 * zz);
            }
        }
        double norm = Math.sqrt(ax * ax + ay * ay + az * az);
        if (!(norm > 0.0)) {
            return new Alignment(WorldVector.ZERO, angle);
        }
        return new Alignment(new WorldVector(ax / norm * angle, ay / norm * angle, az / norm * angle), angle);
    }

    /**
     * The alignment torque on the craft, world axes: a rotational spring toward the dock's attitude whose
     * asked relative spin is rate-limited, damping the relative spin of the two hulls on the way.
     */
    static WorldVector alignmentTorque(TractorSpringMath.Body source, TractorSpringMath.Body target, WorldVector error,
            TractorBehaviour behaviour, double cap) {
        double omega = behaviour.omega();
        double zeta = behaviour.dampingRatio();
        WorldVector wanted = error.scaled(omega / (2.0 * zeta));
        double wantedRate = wanted.length();
        if (wantedRate > behaviour.dockTurnRadiansPerSecond()) {
            wanted = wanted.scaled(behaviour.dockTurnRadiansPerSecond() / wantedRate);
        }
        WorldVector slip = target.angular().minus(source.angular()).minus(wanted);
        double rate = slip.length();
        if (!(rate > 1e-12)) {
            return WorldVector.ZERO;
        }
        WorldVector axis = slip.scaled(1.0 / rate);
        double compliance = angularCompliance(source, axis) + angularCompliance(target, axis);
        double inertia = 1.0 / compliance;
        WorldVector torque = slip.scaled(-2.0 * zeta * omega * inertia);
        return TractorSpringMath.clampMagnitude(torque, cap * behaviour.torqueArmMetres());
    }

    private static double angularCompliance(TractorSpringMath.Body body, WorldVector axis) {
        ModelVector n = body.frame().toModel(axis);
        return n.dot(body.inertia().inverseTimes(n));
    }

    private static WorldVector unit(WorldVector vector) {
        return vector.scaled(1.0 / vector.length());
    }

    private static Result nonFinite(WorldPoint emitterWorld, WorldPoint restWorld, WorldPoint referenceWorld,
            double beamLength, WorldVector error) {
        TractorSpringMath.Result spring = new TractorSpringMath.Result(emitterWorld, restWorld, referenceWorld,
                beamLength, error, WorldVector.ZERO, Double.NaN, WorldVector.ZERO, WorldVector.ZERO, WorldVector.ZERO,
                Wrench.ZERO, Wrench.ZERO, 0.0, WorldVector.ZERO, false);
        return new Result(spring, WorldVector.ZERO, Double.NaN, Double.NaN);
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
