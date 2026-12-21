package dev.voidcraft.adapter.vs;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Issue #599's physics-thread flight recorder: a short per-ship history of every Valkyrien Skies
 * physics step, and an incident written out when a step changed the hull's velocity by far more than
 * what Voidcraft applied (and gravity) can explain.
 *
 * <p><b>What a step's residual is.</b> The physics callback runs at the start of every step, before
 * the engine integrates it. So between two callbacks the body's velocity changed by what was applied
 * in the first ({@code F/m}), gravity, and whatever the engine's own solver added: contacts,
 * de-penetration, joints. {@code residual = (v[k] - v[k-1]) - (F[k-1]/m + g) * dt[k-1]} is therefore
 * an estimate of uncommanded motion, and a hull that "God picked up" shows it as a residual nothing commanded.
 * A step whose applied force alone explains a large change has a small residual and is not an
 * incident, however violent, which is how a launch Voidcraft caused is told from one the engine did.
 *
 * <p><b>Threads.</b> {@link #record} runs on the physics thread only. It writes one ring per ship,
 * which only that thread touches, and hands a finished incident (immutable strings) to a bounded
 * queue the game thread empties with {@link #drain}. Nothing here logs, allocates per step beyond one
 * small array, or touches a Minecraft or Voidcraft object.
 *
 * <p><b>Off by default.</b> {@code -Dvoidcraft.flightTrace=true} turns it on;
 * {@code -Dvoidcraft.flightTrace.residual=<m/s>} (default 2) and {@code ...speed=<m/s>} (default 150)
 * set the thresholds. Valkyrien Skies' own drag and lift (read from the ship's drag controller, scaled by
 * {@code ...aeroMultiplier}, default 10) are estimates from the most recent game-thread observation.
 * Several steps can share a reading. The reported age measures time since the read. VS does not
 * provide the force application time, so residuals may include changes in atmospheric load.
 * It is a measuring instrument, not a limit: it changes nothing the engine does.
 */
final class VsFlightRecorder {

    /** {@code -Dvoidcraft.flightTrace=true}. */
    static final boolean ENABLED = Boolean.getBoolean("voidcraft.flightTrace");

    /** Steps kept before an incident: three seconds at Valkyrien Skies' 60 Hz. */
    static final int HISTORY = 180;

    /** Steps recorded after an incident's trigger. */
    static final int AFTER = 90;

    private static final int MAX_QUEUED_INCIDENTS = 64;
    /** A frame the game thread has not replaced for this long is applied by a stalled server. */
    static final long STALE_FRAME_MILLIS = 500L;
    /** The longest capture a hold may keep open: a freeze renewed for as long as voxels are missing, plus margin. */
    private static final int MAX_CAPTURE = HISTORY + 20 * 60;
    private static final long COOLDOWN_STEPS = 600L;
    /** One summary line per ship every twenty seconds at 60 Hz, so a quiet run is seen to have been recorded. */
    private static final int SUMMARY_STEPS = 1200;

    private final double residualThreshold;
    private final double aeroMultiplier;
    private final double speedThreshold;
    private final Map<Long, Track> tracks = new ConcurrentHashMap<>();
    private final Queue<List<String>> incidents = new ConcurrentLinkedQueue<>();
    private final AtomicInteger queued = new AtomicInteger();

    VsFlightRecorder(double residualThreshold, double speedThreshold, double aeroMultiplier) {
        this.residualThreshold = residualThreshold;
        this.aeroMultiplier = aeroMultiplier;
        this.speedThreshold = speedThreshold;
    }

    static VsFlightRecorder fromSystemProperties() {
        return new VsFlightRecorder(
                doubleProperty("voidcraft.flightTrace.residual", 2.0),
                doubleProperty("voidcraft.flightTrace.speed", 150.0),
                // Valkyrien Skies 2.4.11 stores drag and lift before multiplying both by its drag and lift
                // multipliers (DragSettings, 10 by default) as it applies them.
                doubleProperty("voidcraft.flightTrace.aeroMultiplier", 10.0));
    }

    private static double doubleProperty(String name, double fallback) {
        try {
            double value = Double.parseDouble(System.getProperty(name, Double.toString(fallback)));
            return Double.isFinite(value) && value > 0.0 ? value : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /**
     * One step's observation, taken at the top of the physics callback and completed once the wrench
     * for the step is known.
     *
     * @param engineId the engine ship id
     * @param epoch the ship incarnation, which changes across a lifecycle fence or planet transfer
     * @param step the adapter's physics callback count, used only to report callbacks per step
     * @param nanos {@code System.nanoTime()} at the callback
     * @param delta the step's length, seconds
     * @param position the body's world position (centre of mass)
     * @param velocity world linear velocity at the start of the step, m/s
     * @param omega world angular velocity at the start of the step, rad/s
     * @param mass kilograms
     * @param gravityY world gravity on y, m/s^2 (negative down)
     * @param appliedForce the world force Voidcraft applied this step, newtons (zero when none)
     * @param appliedTorque the world torque Voidcraft applied this step, N·m
     * @param frameVersion the actuator frame applied, {@code 0} for none
     * @param frameTick the server tick that frame was built on, {@code -1} for none
     * @param isStatic whether the engine has the body pinned static
     * @param air latest game-thread drag and lift sample, in world newtons before VS scaling
     * @return the step's residual magnitude, m/s; {@code NaN} for the first step of a track
     */
    double record(long engineId, long epoch, long step, long nanos, double delta,
                  double[] position, double[] velocity, double[] omega, double mass, double gravityY,
                  double[] appliedForce, double[] appliedTorque,
                  long frameVersion, long frameTick, boolean isStatic, VsAirSample air) {
        Track track = tracks.get(engineId);
        if (track == null || track.epoch != epoch) {
            // A transfer can keep the engine id while changing the pose, velocity and dimension.
            // Start a new baseline and keep step numbers unique for this id in the trace.
            track = new Track(epoch, track == null ? 0L : track.sequence);
            tracks.put(engineId, track);
        }
        Sample previous = track.history.peekLast();
        // The step is this ship's own count. The engine fires the physics callback once per physics level
        // (dimension) each step, so the adapter's firing count advances by several per step and cannot say
        // whether two of one ship's samples are consecutive. A ship's own callbacks are consecutive steps of
        // her level; the adapter forgets her track when it drops her record, so a returning id starts afresh.
        long firing = step;
        if (track.windowSteps == 0) {
            track.windowFirstFiring = firing;
        }
        step = ++track.sequence;
        double[] residual = {Double.NaN, Double.NaN, Double.NaN};
        double residualLength = Double.NaN;
        if (previous != null && previous.mass > 0.0) {
            previous.air.update(air, nanos, aeroMultiplier);
            for (int axis = 0; axis < 3; axis++) {
                double commanded = (previous.appliedForce[axis] + previous.air.total[axis])
                        / previous.mass * previous.delta;
                if (axis == 1) {
                    commanded += previous.gravityY * previous.delta;
                }
                residual[axis] = (velocity[axis] - previous.velocity[axis]) - commanded;
            }
            residualLength = Math.sqrt(residual[0] * residual[0] + residual[1] * residual[1]
                    + residual[2] * residual[2]);
        }
        // Valkyrien Skies' load freeze (ShipData.loadFreezeUntilGameTick, renewed every tick a ship's voxels are
        // not all loaded and for shipLoadFreezeSeconds after) keeps the body dynamic but drives it to a
        // kinematic target at its own pose: from here it shows as a pose that does not move while the velocity
        // the engine reports is not zero.
        boolean held = previous != null
                && Math.abs(position[0] - previous.position[0]) + Math.abs(position[1] - previous.position[1])
                        + Math.abs(position[2] - previous.position[2]) < 1.0e-9
                && Math.abs(previous.velocity[0]) + Math.abs(previous.velocity[1])
                        + Math.abs(previous.velocity[2]) > 1.0e-3;
        if (held) {
            track.windowHeldSteps++;
            if (!track.wasHeld && track.capturing == null && step - track.lastIncidentStep > COOLDOWN_STEPS) {
                track.lastIncidentStep = step;
                track.triggerCause = "held";
                track.pendingHeldTrigger = true;
            }
        } else if (track.wasHeld) {
            track.releasedAtStep = step;
        }
        track.wasHeld = held;
        if (frameVersion != track.lastFrameVersion) {
            track.lastFrameVersion = frameVersion;
            track.frameSinceNanos = nanos;
        }
        Sample sample = new Sample(step, nanos, delta, position.clone(), velocity.clone(), omega.clone(), mass,
                gravityY, appliedForce.clone(), appliedTorque.clone(), frameVersion, frameTick,
                (nanos - track.frameSinceNanos) / 1_000_000L, isStatic, residual, residualLength,
                new AirEstimate(), held);
        track.history.addLast(sample);
        double speedNow = Math.sqrt(velocity[0] * velocity[0] + velocity[1] * velocity[1]
                + velocity[2] * velocity[2]);
        if (Double.isFinite(residualLength) && residualLength > track.windowMaxResidual) {
            track.windowMaxResidual = residualLength;
            track.windowMaxResidualStep = step;
        }
        track.windowMaxSpeed = Math.max(track.windowMaxSpeed, speedNow);
        if (++track.windowSteps >= SUMMARY_STEPS) {
            if (queued.incrementAndGet() <= MAX_QUEUED_INCIDENTS) {
                incidents.add(List.of(String.format(Locale.ROOT,
                        "FLIGHTTRACE SUMMARY ship=%d steps=%d max_residual=%.4f at_step=%d max_speed=%.3f mass=%.1f"
                                + " y=%.2f callbacks_per_step=%.2f held_steps=%d",
                        engineId, track.windowSteps, track.windowMaxResidual, track.windowMaxResidualStep,
                        track.windowMaxSpeed, mass, position[1],
                        (firing - track.windowFirstFiring) / (double) Math.max(1, track.windowSteps - 1),
                        track.windowHeldSteps)));
            } else {
                queued.decrementAndGet();
            }
            track.windowSteps = 0;
            track.windowMaxResidual = 0.0;
            track.windowMaxSpeed = 0.0;
            track.windowHeldSteps = 0;
        }
        if (track.history.size() > HISTORY) {
            track.history.removeFirst();
        }
        if (track.capturing != null) {
            track.capturing.add(sample);
            track.capturedAfter++;
            boolean staleNow = sample.frameAgeMillis() > STALE_FRAME_MILLIS;
            if (track.stale && !staleNow) {
                track.freshAgainAtStep = step;
            }
            track.stale = staleNow;
            // A hold's or a stall's capture stays open while it lasts and for AFTER steps past its end, which is
            // when what it did shows.
            boolean holdOpen = ("held".equals(track.triggerCause) && (held || step - track.releasedAtStep < AFTER)
                    || "stale".equals(track.triggerCause) && (staleNow || step - track.freshAgainAtStep < AFTER))
                    && track.capturing.size() < MAX_CAPTURE;
            if (!holdOpen && track.capturedAfter >= AFTER) {
                finish(engineId, track);
            }
            return residualLength;
        }
        double speed = Math.sqrt(velocity[0] * velocity[0] + velocity[1] * velocity[1] + velocity[2] * velocity[2]);
        boolean residualTrip = Double.isFinite(residualLength) && residualLength > residualThreshold;
        boolean speedTrip = speed > speedThreshold && !track.overSpeed;
        track.overSpeed = speed > speedThreshold;
        // The game thread has not replaced the frame for STALE_FRAME_MILLIS: the server is stalled while this
        // thread keeps applying the last wrench it was given.
        boolean stale = sample.frameAgeMillis() > STALE_FRAME_MILLIS;
        boolean staleTrip = stale && !track.stale;
        track.stale = stale;
        if (track.pendingHeldTrigger) {
            // A hold starts an incident at once and captures past its release (the capture is extended below).
            track.pendingHeldTrigger = false;
            track.trigger = sample;
            track.capturing = new ArrayList<>(List.copyOf(track.history));
            track.capturedAfter = 0;
            return residualLength;
        }
        // A stall is rare and is the thing this recorder is for, so it is captured even inside another incident's
        // cooldown (a hull usually trips the speed threshold just before the stall that matters).
        if ((residualTrip || speedTrip) && step - track.lastIncidentStep > COOLDOWN_STEPS || staleTrip) {
            track.lastIncidentStep = step;
            track.trigger = sample;
            track.triggerCause = residualTrip ? "residual" : speedTrip ? "speed" : "stale";
            track.capturing = new ArrayList<>(List.copyOf(track.history));
            track.capturedAfter = 0;
        }
        return residualLength;
    }

    /** Forgets a ship the engine no longer has. Game thread; the map is concurrent. */
    void forget(long engineId) {
        tracks.remove(engineId);
    }

    /** Empties every finished incident into {@code sink}. Game thread. */
    void drain(java.util.function.Consumer<List<String>> sink) {
        List<String> incident;
        while ((incident = incidents.poll()) != null) {
            queued.decrementAndGet();
            sink.accept(incident);
        }
    }

    private void finish(long engineId, Track track) {
        List<Sample> samples = track.capturing;
        Sample trigger = track.trigger;
        track.capturing = null;
        if (queued.incrementAndGet() > MAX_QUEUED_INCIDENTS) {
            queued.decrementAndGet();
            return;
        }
        List<String> lines = new ArrayList<>(samples.size() + 2);
        double worst = 0.0;
        long worstStep = trigger.step;
        for (Sample sample : samples) {
            if (Double.isFinite(sample.residualLength) && sample.residualLength > worst) {
                worst = sample.residualLength;
                worstStep = sample.step;
            }
        }
        lines.add(String.format(Locale.ROOT,
                "FLIGHTTRACE INCIDENT ship=%d cause=%s trigger_step=%d mass=%.1f residual_threshold=%.2f"
                        + " speed_threshold=%.1f worst_residual=%.3f worst_step=%d samples=%d",
                engineId, track.triggerCause, trigger.step, trigger.mass, residualThreshold, speedThreshold,
                worst, worstStep, samples.size()));
        for (Sample sample : samples) {
            lines.add(String.format(Locale.ROOT,
                    "FLIGHTTRACE STEP ship=%d step=%d rel=%d dt=%.5f wall_ms=%.2f static=%s"
                            + " pos=%.3f,%.3f,%.3f vel=%.4f,%.4f,%.4f omega=%.4f,%.4f,%.4f"
                            + " force=%.1f,%.1f,%.1f torque=%.1f,%.1f,%.1f a_cmd=%.4f,%.4f,%.4f"
                            + " a_aero=%.4f,%.4f,%.4f a_lift=%.4f,%.4f,%.4f"
                            + " residual=%.4f,%.4f,%.4f |res|=%.4f frame=v%d tick=%d frame_age_ms=%d held=%s"
                            + " aero_source=%s aero_read_age_ms=%d drag_known=%s lift_known=%s",
                    engineId, sample.step, sample.step - trigger.step, sample.delta,
                    (sample.nanos - trigger.nanos) / 1.0e6, sample.isStatic,
                    sample.position[0], sample.position[1], sample.position[2],
                    sample.velocity[0], sample.velocity[1], sample.velocity[2],
                    sample.omega[0], sample.omega[1], sample.omega[2],
                    sample.appliedForce[0], sample.appliedForce[1], sample.appliedForce[2],
                    sample.appliedTorque[0], sample.appliedTorque[1], sample.appliedTorque[2],
                    sample.appliedForce[0] / sample.mass, sample.appliedForce[1] / sample.mass,
                    sample.appliedForce[2] / sample.mass,
                    sample.air.total[0] / sample.mass, sample.air.total[1] / sample.mass,
                    sample.air.total[2] / sample.mass,
                    sample.air.lift[0] / sample.mass, sample.air.lift[1] / sample.mass,
                    sample.air.lift[2] / sample.mass,
                    sample.residual[0], sample.residual[1], sample.residual[2], sample.residualLength,
                    sample.frameVersion, sample.frameTick, sample.frameAgeMillis, sample.held,
                    sample.air.reading == null ? "pending" : "game_sample", sample.air.ageMillis,
                    sample.air.reading != null && sample.air.reading.drag().available(),
                    sample.air.reading != null && sample.air.reading.lift().available()));
        }
        lines.add(String.format(Locale.ROOT, "FLIGHTTRACE END ship=%d trigger_step=%d", engineId, trigger.step));
        incidents.add(List.copyOf(lines));
    }

    private static final class Track {
        private final long epoch;
        private final ArrayDeque<Sample> history = new ArrayDeque<>(HISTORY + 1);
        private List<Sample> capturing;
        private Sample trigger;
        private String triggerCause = "";
        private long lastIncidentStep = Long.MIN_VALUE / 2;
        private long lastFrameVersion = Long.MIN_VALUE;
        private long frameSinceNanos;
        private boolean overSpeed;
        private long sequence;
        private long windowFirstFiring;
        private int windowHeldSteps;
        private boolean wasHeld;
        private boolean pendingHeldTrigger;
        private long releasedAtStep;
        private int capturedAfter;
        private boolean stale;
        private long freshAgainAtStep;
        private int windowSteps;
        private double windowMaxResidual;
        private long windowMaxResidualStep;
        private double windowMaxSpeed;

        private Track(long epoch, long sequence) {
            this.epoch = epoch;
            this.sequence = sequence;
        }
    }

    /** Filled by the following physics callback when this interval's residual is calculated. */
    private static final class AirEstimate {
        private final double[] total = new double[3];
        private final double[] lift = new double[3];
        private VsAirSample reading;
        private long ageMillis = -1;

        private void update(VsAirSample sample, long nanos, double multiplier) {
            reading = sample;
            ageMillis = (nanos - sample.readAtNanos()) / 1_000_000L;
            for (int i = 0; i < 3; i++) {
                lift[i] = sample.lift().component(i) * multiplier;
                total[i] = sample.drag().component(i) * multiplier + lift[i];
            }
        }
    }

    private record Sample(long step, long nanos, double delta, double[] position, double[] velocity,
                          double[] omega, double mass, double gravityY, double[] appliedForce,
                          double[] appliedTorque, long frameVersion, long frameTick, long frameAgeMillis,
                          boolean isStatic, double[] residual, double residualLength, AirEstimate air,
                          boolean held) {
    }
}
