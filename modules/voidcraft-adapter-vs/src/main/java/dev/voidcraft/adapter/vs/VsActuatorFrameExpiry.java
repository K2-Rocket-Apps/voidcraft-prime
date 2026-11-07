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
 * in the world and never more than her weight, and nothing else: no maneuver, no climb, no torque. She coasts on the
 * momentum she had, held up as she was, until the game thread publishes again; the next frame is applied in full at
 * once. It invents no thrust: the hold is never more than the expired frame delivered upward.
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
     * One expiry: the frame, how many steps it was held as weight only, and how long after it was first applied
     * the game thread replaced it.
     *
     * @param engineId the engine ship
     * @param frameVersion the expired frame
     * @param expiredSteps steps it was held as weight only
     * @param heldMillis milliseconds from its first application to its replacement
     */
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
