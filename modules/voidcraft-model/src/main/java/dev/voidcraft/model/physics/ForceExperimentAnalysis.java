package dev.voidcraft.model.physics;

import dev.voidcraft.model.space.ModelPoint;
import java.util.List;
import java.util.Objects;

/**
 * Pure summaries of Issue #11 live samples.
 *
 * <p>The probe records kinematics; this class turns a window of those records into the
 * {@code experiment-result} fields the evidence gate reads. Keeping the arithmetic here means
 * the live harness cannot silently use a different formula from the one the unit tests pin.
 *
 * <p>A Minecraft tick is 50 ms. Cadence and units convert server-tick counts with
 * {@link #SERVER_TICK_SECONDS}.
 */
public final class ForceExperimentAnalysis {

    /** Duration of one Minecraft server tick, in seconds. */
    public static final double SERVER_TICK_SECONDS = 0.05;

    /**
     * rad/s. Below this, a diagnostic comparison has not actually yawed and must not be reported
     * as agreement — two zeros would otherwise pass.
     */
    public static final double MIN_DIAGNOSTIC_YAW = 0.05;

    private ForceExperimentAnalysis() {
    }

    /**
     * One sampled observation of one ship, taken on the game thread from Ship API kinematics and
     * the adapter's physics snapshot.
     */
    public record KinematicSample(
            long serverTick,
            double physTickDeltaSeconds,
            long physTickIndex,
            double massKg,
            double worldVx,
            double worldVy,
            double worldVz,
            double linearSpeed,
            double angularSpeed,
            double shipAngularY,
            double comX,
            double comY,
            double comZ,
            double bodyOriginX,
            double bodyOriginY,
            double bodyOriginZ,
            double inertiaTrace,
            boolean sleeping,
            boolean kinematicsFinite) {

        public KinematicSample {
            if (serverTick < 0L) {
                throw new IllegalArgumentException("server tick must not be negative, got " + serverTick);
            }
        }
    }

    /** Physics ticks per server tick, and the mean {@code PhysTickEvent} delta in seconds. */
    public record CadenceResult(double physPerServerTick, double meanDeltaSeconds) {
    }

    /** Commanded force versus the force implied by {@code m Δv / Δt} along world +X. */
    public record UnitsResult(double commandedForceNewtons, double massKg, double ratio) {
    }

    /**
     * Peak linear and angular speeds in a translation window, how much |ω| grew, and the signed
     * change in ship-axes ω_y. Growth of |ω| alone cannot see yaw that turns leftover spin around.
     */
    public record TranslateResult(
            double peakLinearSpeed,
            double peakAngularSpeed,
            double startAngularSpeed,
            double angularGrowth,
            double signedYawDelta) {
    }

    /**
     * Off-centre torque window: expected τ_y, peak |ω|, how much |ω| grew, and the sign of
     * ship-axes ω_y.
     */
    public record OffCenterResult(
            double expectedTorqueY, double peakAngularSpeed, double angularGrowth, double angularSign) {
    }

    /** Euclidean shift of the centre of mass in model space. */
    public record ComChangeResult(double comShiftMetres) {
    }

    /**
     * Physics ticks per server tick over the window, and the mean event delta.
     *
     * @param samples ordered observations; fewer than two yields NaN fields
     * @return the cadence
     */
    public static CadenceResult cadence(List<KinematicSample> samples) {
        Objects.requireNonNull(samples, "samples");
        if (samples.size() < 2) {
            return new CadenceResult(Double.NaN, Double.NaN);
        }
        KinematicSample first = samples.get(0);
        KinematicSample last = samples.get(samples.size() - 1);
        long dticks = last.serverTick() - first.serverTick();
        double physPerServer = dticks == 0L
                ? Double.NaN
                : (double) (last.physTickIndex() - first.physTickIndex()) / (double) dticks;
        double sum = 0.0;
        int counted = 0;
        for (KinematicSample sample : samples) {
            if (Double.isFinite(sample.physTickDeltaSeconds())) {
                sum += sample.physTickDeltaSeconds();
                counted++;
            }
        }
        double mean = counted == 0 ? Double.NaN : sum / counted;
        return new CadenceResult(physPerServer, mean);
    }

    /**
     * Implied/commanded force ratio along world +X, using the first and last samples.
     *
     * @param samples ordered observations
     * @param commandedForceNewtons the world +X force that was held
     * @return the ratio; NaN when the window has no duration or no mass
     */
    public static UnitsResult units(List<KinematicSample> samples, double commandedForceNewtons) {
        Objects.requireNonNull(samples, "samples");
        if (samples.size() < 2) {
            return new UnitsResult(commandedForceNewtons, Double.NaN, Double.NaN);
        }
        KinematicSample first = samples.get(0);
        KinematicSample last = samples.get(samples.size() - 1);
        double dt = (last.serverTick() - first.serverTick()) * SERVER_TICK_SECONDS;
        double mass = last.massKg();
        if (!(dt > 0.0) || !(mass > 0.0) || !Double.isFinite(commandedForceNewtons)
                || commandedForceNewtons == 0.0) {
            return new UnitsResult(commandedForceNewtons, mass, Double.NaN);
        }
        double deltaV = last.worldVx() - first.worldVx();
        double implied = mass * deltaV / dt;
        return new UnitsResult(commandedForceNewtons, mass, implied / commandedForceNewtons);
    }

    /**
     * Peak linear and angular speeds in the window.
     *
     * @param samples observations
     * @return peaks; both zero when the window is empty
     */
    public static TranslateResult translate(List<KinematicSample> samples) {
        Objects.requireNonNull(samples, "samples");
        double peakLinear = 0.0;
        double peakAngular = 0.0;
        for (KinematicSample sample : samples) {
            peakLinear = Math.max(peakLinear, sample.linearSpeed());
            peakAngular = Math.max(peakAngular, sample.angularSpeed());
        }
        double startAngular = samples.isEmpty() ? 0.0 : samples.get(0).angularSpeed();
        double growth = Math.max(0.0, peakAngular - startAngular);
        double signedYawDelta = 0.0;
        if (samples.size() >= 2) {
            signedYawDelta = samples.get(samples.size() - 1).shipAngularY() - samples.get(0).shipAngularY();
        }
        return new TranslateResult(peakLinear, peakAngular, startAngular, growth, signedYawDelta);
    }

    /**
     * Peak angular speed and the sign of ship-axes yaw at the sample of largest |ω_y|.
     *
     * @param samples observations
     * @param expectedTorqueY the τ_y {@link Wrench#fromForceAt} predicted
     * @return the off-centre summary
     */
    public static OffCenterResult offCenter(List<KinematicSample> samples, double expectedTorqueY) {
        Objects.requireNonNull(samples, "samples");
        double peakAngular = 0.0;
        double signedYaw = 0.0;
        double absYaw = 0.0;
        for (KinematicSample sample : samples) {
            peakAngular = Math.max(peakAngular, sample.angularSpeed());
            double yaw = sample.shipAngularY();
            if (Math.abs(yaw) >= absYaw) {
                absYaw = Math.abs(yaw);
                signedYaw = yaw;
            }
        }
        double sign = signedYaw == 0.0 ? 0.0 : Math.signum(signedYaw);
        double startAngular = samples.isEmpty() ? 0.0 : samples.get(0).angularSpeed();
        double growth = Math.max(0.0, peakAngular - startAngular);
        return new OffCenterResult(expectedTorqueY, peakAngular, growth, sign);
    }

    /**
     * Ship-axes ω_y at the sample of largest |ω_y|.
     *
     * <p>This is what a mapping comparison must pass to {@link #diagnosticAgrees}: unsigned
     * {@code |ω|} peaks make the sign check vacuous.
     *
     * @param samples observations
     * @return the signed yaw; zero when the window is empty
     */
    public static double signedYawPeak(List<KinematicSample> samples) {
        Objects.requireNonNull(samples, "samples");
        double signedYaw = 0.0;
        double absYaw = 0.0;
        for (KinematicSample sample : samples) {
            double yaw = sample.shipAngularY();
            if (Math.abs(yaw) >= absYaw) {
                absYaw = Math.abs(yaw);
                signedYaw = yaw;
            }
        }
        return signedYaw;
    }

    /**
     * Euclidean distance between two centres of mass.
     *
     * @param before the earlier centre
     * @param after the later centre
     * @return the shift in metres
     */
    public static ComChangeResult comChange(ModelPoint before, ModelPoint after) {
        Objects.requireNonNull(before, "before");
        Objects.requireNonNull(after, "after");
        return new ComChangeResult(after.minus(before).length());
    }

    /**
     * Whether {@code applyModelForce} at a point produced a comparable yaw to the production wrench.
     *
     * <p>Both rates must exceed {@link #MIN_DIAGNOSTIC_YAW} so two idle windows cannot agree. Signs
     * must match, and the magnitude ratio must lie in {@code [0.5, 2.0]}.
     *
     * @param peakAngularDiagnostic yaw rate under the diagnostic override
     * @param peakAngularWrench yaw rate under {@code applyModelForce} at CoM plus torque
     * @return true only when both windows actually yawed the same way
     */
    public static boolean diagnosticAgrees(double peakAngularDiagnostic, double peakAngularWrench) {
        if (!Double.isFinite(peakAngularDiagnostic) || !Double.isFinite(peakAngularWrench)) {
            return false;
        }
        if (Math.abs(peakAngularDiagnostic) < MIN_DIAGNOSTIC_YAW
                || Math.abs(peakAngularWrench) < MIN_DIAGNOSTIC_YAW) {
            return false;
        }
        if (Math.signum(peakAngularDiagnostic) != Math.signum(peakAngularWrench)) {
            return false;
        }
        double ratio = Math.abs(peakAngularDiagnostic / peakAngularWrench);
        return ratio >= 0.5 && ratio <= 2.0;
    }

    /**
     * Whether any sample in the window reported the body sleeping.
     *
     * @param samples observations
     * @return true when at least one sample was sleeping
     */
    public static boolean wasSleeping(List<KinematicSample> samples) {
        Objects.requireNonNull(samples, "samples");
        for (KinematicSample sample : samples) {
            if (sample.sleeping()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the body slept and later did not.
     *
     * @param samples observations in time order
     * @return true when a sleeping sample is followed by a non-sleeping one
     */
    public static boolean woke(List<KinematicSample> samples) {
        Objects.requireNonNull(samples, "samples");
        boolean sawSleep = false;
        for (KinematicSample sample : samples) {
            if (sample.sleeping()) {
                sawSleep = true;
            } else if (sawSleep) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether every sample in the window produced a finite kinematics view.
     *
     * @param samples observations
     * @return true only when the window is non-empty and no sample was non-finite
     */
    public static boolean kinematicsFinite(List<KinematicSample> samples) {
        Objects.requireNonNull(samples, "samples");
        if (samples.isEmpty()) {
            return false;
        }
        for (KinematicSample sample : samples) {
            if (!sample.kinematicsFinite()) {
                return false;
            }
        }
        return true;
    }
}
