package dev.voidcraft.adapter.vs;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Issue #599: an actuator frame is a command for the game tick that published it, not for ever.
 *
 * <p><b>The defect this closes.</b> The mailbox holds the newest frame until the game thread replaces it, and the
 * physics callback applies it on every physics step ({@code ActuatorMailbox#read}): three steps a tick when the
 * server keeps up. Valkyrien Skies 2.4.11 does not tie its physics thread to the game thread in its default
 * configuration ({@code synchronizePhysics} is off), so while the server thread is stalled (a chunk generation burst,
 * an autosave, a collection, a capital hull building) the physics thread goes on stepping and goes on applying the last
 * wrench, with nothing reading the hull's motion and nothing correcting it. A Helm frame is feedback: weight support
 * plus a climb, a burn or a turn computed from the velocity the hull had a tick ago. Held for seconds it is open-loop
 * acceleration. Live (scripts/ship-launch-repro.sh, {@code LAUNCH_MODE=stall}), a 2.5 s stall as Up was pressed took
 * the Endeavour from 5.2 to 20.0 m/s upward and 33 m higher, against a commanded ten; a 16.7 s stall was logged
 * while a Tempest built. Crew are moved on the stalled game thread, so the hull rose through them.
 *
 * <p><b>The rule.</b> A frame is applied for at most {@link #limitSteps()} physics steps (default
 * {@value #DEFAULT_LIMIT_STEPS}, a quarter of a second at 60 Hz: five game ticks, where a server keeping up replaces
 * it every three steps and the busiest live run measured a frame 103 ms old). Past that the frame has expired, and the
 * caller applies {@link #holdWorldUp} instead: the part of the frame's own force that carried her weight, straight up
 * in the world and never more than her weight, and {@link #brakeSpin}: a torque against her spin, never more than the
 * frame's own torque. No maneuver, no climb, no turn. She coasts on the momentum she had, held up and steadied, until
 * the game thread publishes again; the next frame is applied in full at once. It invents no thrust: the hold is never
 * more than the expired frame delivered upward, and the brake never more than it delivered in torque.
 *
 * <p>Why the brake: dropping the frame's torque stops a held turn command from spinning her up, but a hull caught
 * mid-turn keeps the spin she had, and a capital hull has no aerodynamic damping (ADR-0082). Live, a Tempest pitching
 * nose down when an 18 s stall began turned 31 degrees in 2.6 s with the limit off, her spin rising from 0.01 to
 * 0.41 rad/s; with the limit on and no brake her spin stayed at 0.045 rad/s, 46 degrees over the stall, and at the
 * Helm's own pitch rate (about 0.2 rad/s) an 18 s stall would still turn her over.
 *
 * <p>{@code -Dvoidcraft.actuatorFrameSteps=<n>} sets the limit; {@code 0} restores the old unbounded hold, so a run
 * can be measured with and without it. Physics thread only, except {@link #drainEnded}, which the game thread calls.
 */
final class VsActuatorFrameExpiry {

    /** Physics steps a frame may be applied before it is treated as expired. */
    static final int DEFAULT_LIMIT_STEPS = 15;

    private final int limitSteps;
    private final Map<Long, Track> tracks = new ConcurrentHashMap<>();

    VsActuatorFrameExpiry(int limitSteps) {
        if (limitSteps < 0) {
            throw new IllegalArgumentException("limit must be >= 0, got " + limitSteps);
        }
        this.limitSteps = limitSteps;
    }

    static VsActuatorFrameExpiry fromSystemProperties() {
        String value = System.getProperty("voidcraft.actuatorFrameSteps");
        int limit = DEFAULT_LIMIT_STEPS;
        if (value != null) {
            try {
                limit = Math.max(0, Integer.parseInt(value.trim()));
            } catch (NumberFormatException e) {
                limit = DEFAULT_LIMIT_STEPS;
            }
        }
        return new VsActuatorFrameExpiry(limit);
    }

    /** @return the steps a frame may be applied for; {@code 0} means without limit */
    int limitSteps() {
        return limitSteps;
    }

    /**
     * Counts one more physics step under a frame and says whether that frame has now expired.
     *
     * @param engineId the engine ship
     * @param frameVersion the frame about to be applied
     * @param nanos {@code System.nanoTime()} now, for the report
     * @return true when the frame has been applied for more than {@link #limitSteps()} steps
     */
    boolean expired(long engineId, long frameVersion, long nanos) {
        Track track = tracks.computeIfAbsent(engineId, ignored -> new Track());
        if (track.frameVersion != frameVersion) {
            if (track.expiredSteps > 0) {
                track.ended.add(new Episode(engineId, track.frameVersion, track.expiredSteps,
                        (nanos - track.firstAppliedNanos) / 1_000_000L));
            }
            track.frameVersion = frameVersion;
            track.steps = 0;
            track.expiredSteps = 0;
            track.firstAppliedNanos = nanos;
        }
        track.steps++;
        boolean expired = limitSteps > 0 && track.steps > limitSteps;
        if (expired) {
            track.expiredSteps++;
        }
        return expired;
    }

    /**
     * Whether the step {@link #expired} has just counted is the first one this frame version was applied on: the one
     * step a frame's one-time impulse is applied (Issue #672). Physics thread, after {@code expired} for this ship.
     *
     * @param engineId the engine ship
     * @param frameVersion the frame being applied
     * @return true on that frame's first step only
     */
    boolean firstStep(long engineId, long frameVersion) {
        Track track = tracks.get(engineId);
        return track != null && track.frameVersion == frameVersion && track.steps == 1;
    }

    /** Forgets a ship. Game thread; the map is concurrent. */
    void forget(long engineId) {
        tracks.remove(engineId);
    }

    /**
     * Hands every finished expiry (a frame that expired and has since been replaced) to the game thread.
     *
     * @return the episodes, oldest first per ship
     */
    List<Episode> drainEnded() {
        List<Episode> out = new ArrayList<>();
        for (Track track : tracks.values()) {
            Episode episode;
            while ((episode = track.ended.poll()) != null) {
                out.add(episode);
            }
        }
        return out;
    }

    /**
     * The force an expired frame still applies: the upward part of its own world force that carried her weight.
     *
     * @param frameForceWorldUp the expired frame's force along world up, newtons
     * @param massKg the body's mass
     * @param gravity the dimension's gravity, m/s^2, positive down ({@code 0} in space)
     * @return the world-up force to hold her with, in {@code [0, min(frame, weight)]}
     */
    static double holdWorldUp(double frameForceWorldUp, double massKg, double gravity) {
        if (!Double.isFinite(frameForceWorldUp) || !Double.isFinite(massKg) || !Double.isFinite(gravity)
                || massKg <= 0.0 || gravity <= 0.0 || frameForceWorldUp <= 0.0) {
            return 0.0;
        }
        return Math.min(frameForceWorldUp, massKg * gravity);
    }

    /**
     * The torque an expired frame still applies: against her spin, to bring it to rest within a step if it can.
     *
     * @param omegaModel her angular velocity in model (ship) axes, rad/s
     * @param inertiaRowMajor her moment of inertia about her centre of mass in model axes, kg m^2, row-major 3x3
     * @param dt the step, seconds
     * @param frameTorqueMagnitude the magnitude of the expired frame's own torque, N m: the cap
     * @return the model-axis torque to apply, no larger in magnitude than the cap; zeros when anything is not finite
     */
    static double[] brakeSpin(double[] omegaModel, double[] inertiaRowMajor, double dt, double frameTorqueMagnitude) {
        double[] none = {0.0, 0.0, 0.0};
        if (omegaModel == null || omegaModel.length != 3 || inertiaRowMajor == null || inertiaRowMajor.length != 9
                || !Double.isFinite(dt) || dt <= 0.0 || !Double.isFinite(frameTorqueMagnitude)
                || frameTorqueMagnitude <= 0.0) {
            return none;
        }
        double[] torque = new double[3];
        for (int row = 0; row < 3; row++) {
            double angularMomentum = 0.0;
            for (int column = 0; column < 3; column++) {
                angularMomentum += inertiaRowMajor[row * 3 + column] * omegaModel[column];
            }
            torque[row] = -angularMomentum / dt;
        }
        double magnitude = Math.sqrt(torque[0] * torque[0] + torque[1] * torque[1] + torque[2] * torque[2]);
        if (!Double.isFinite(magnitude) || magnitude == 0.0) {
            return none;
        }
        double scale = Math.min(1.0, frameTorqueMagnitude / magnitude);
        return new double[] {torque[0] * scale, torque[1] * scale, torque[2] * scale};
    }

    /**
     * One expiry: the frame, how many steps it was held as weight only, and how long after it was first applied
     * the game thread replaced it.
     *
     * @param engineId the engine ship
     * @param frameVersion the expired frame
     * @param expiredSteps steps it was held as weight only
     * @param heldMillis milliseconds from its first application to its replacement
     */
    /** The most ships one stall's line names; the rest are counted. */
    static final int SUMMARY_SHIPS = 8;

    /**
     * One line for every episode one drain ended: a stall ends every moving ship's episode together, and a line each
     * was several warnings a stall, each taken under the log's lock on the server thread (the 2026-12-29 chase).
     *
     * @param episodes what one drain returned, not empty
     * @param nameOf a ship's name from her engine id
     * @param limitSteps the steps a frame is held for before it expires
     * @return the line
     */
    static String summary(List<Episode> episodes, java.util.function.LongFunction<String> nameOf, int limitSteps) {
        StringBuilder line = new StringBuilder(160 + 64 * Math.min(episodes.size(), SUMMARY_SHIPS));
        line.append("Issue #599: the server stalled while the physics thread kept stepping ").append(episodes.size())
                .append(episodes.size() == 1 ? " ship" : " ships").append(". After ").append(limitSteps)
                .append(" physics steps each held her weight and braked her spin; the maneuver her frame carried was"
                        + " not applied: ");
        long longest = 0;
        for (int i = 0; i < episodes.size(); i++) {
            Episode episode = episodes.get(i);
            longest = Math.max(longest, episode.heldMillis());
            if (i < SUMMARY_SHIPS) {
                line.append(i == 0 ? "" : "; ").append(nameOf.apply(episode.engineId())).append(" (engine ship ")
                        .append(episode.engineId()).append(", frame v").append(episode.frameVersion()).append(", ")
                        .append(episode.heldMillis()).append(" ms, ").append(episode.expiredSteps())
                        .append(" more steps)");
            }
        }
        if (episodes.size() > SUMMARY_SHIPS) {
            line.append("; and ").append(episodes.size() - SUMMARY_SHIPS).append(" more");
        }
        return line.append(". Longest ").append(longest).append(" ms.").toString();
    }

    record Episode(long engineId, long frameVersion, int expiredSteps, long heldMillis) {
    }

    private static final class Track {
        private long frameVersion = Long.MIN_VALUE;
        private int steps;
        private int expiredSteps;
        private long firstAppliedNanos;
        private final java.util.concurrent.ConcurrentLinkedQueue<Episode> ended =
                new java.util.concurrent.ConcurrentLinkedQueue<>();
    }
}
