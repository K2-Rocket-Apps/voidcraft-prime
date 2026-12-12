package dev.voidcraft.client.collision;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Issue #684 (E2): the scrape's grinding loops, each of which always ends.
 *
 * <p>A loop is keyed by its episode on its ship. Each scrape event of that episode starts it or keeps it alive. It
 * stops when no scrape event has kept it alive for {@link #IDLE_TICKS} (the slide ended or the events stopped
 * arriving) or when it has played {@link #MAX_TICKS}, whichever comes first, and also when its ship leaves the client
 * or the client disconnects. So a lost packet, an unloaded ship or a server that stops sending can never leave a
 * grind playing: the fault the thruster audio issue #639 guards its loops against. At most {@link #MAX_LOOPS} play at
 * once; a scrape past that is heard by its start and end cues only.
 *
 * <p>Pure and single-threaded: the platform layer turns {@link #touch}'s answer into a sound instance and each
 * {@link #advance} stop into stopping it and playing the end cue.
 */
public final class CollisionScrapeLoops {

    /** The most loops playing at once. */
    public static final int MAX_LOOPS = 2;
    /** How long a loop plays on without a new scrape event, in client ticks. */
    public static final int IDLE_TICKS = 20;
    /** The longest a loop ever plays, in client ticks. */
    public static final int MAX_TICKS = 200;

    /** Why a loop stopped. */
    public enum StopCause {
        /** No scrape event kept it alive. */
        IDLE,
        /** It reached its longest. */
        LIFETIME,
        /** Its ship left the client. */
        SHIP_GONE,
        /** The client disconnected or reset. */
        RESET
    }

    /**
     * A loop to stop.
     *
     * @param key its episode on its ship
     * @param cause why
     * @param playedTicks how long it played
     */
    public record Stop(CollisionVoiceGate.Key key, StopCause cause, long playedTicks) {
    }

    /**
     * A loop playing.
     *
     * @param started the tick it started
     * @param touched the tick it was last kept alive
     * @param pitch its pitch
     * @param volume its volume
     */
    public record Loop(long started, long touched, float pitch, float volume) {
    }

    /** What {@link #touch} decided. */
    public enum Touch {
        /** A new loop starts. */
        STARTED,
        /** A loop already playing was kept alive. */
        KEPT,
        /** Every loop is taken: none plays for this scrape. */
        FULL
    }

    private final Map<CollisionVoiceGate.Key, Loop> loops = new LinkedHashMap<>();
    private long started;
    private long refused;
    private final long[] stops = new long[StopCause.values().length];

    /**
     * A scrape event arrived.
     *
     * @param key its episode on its ship
     * @param now the client tick
     * @param pitch the loop's pitch
     * @param volume the loop's volume
     * @return whether a loop started, was kept alive, or could not play
     */
    public Touch touch(CollisionVoiceGate.Key key, long now, float pitch, float volume) {
        Objects.requireNonNull(key, "key");
        Loop loop = loops.get(key);
        if (loop != null) {
            loops.put(key, new Loop(loop.started(), now, pitch, Math.max(loop.volume(), volume)));
            return Touch.KEPT;
        }
        if (loops.size() >= MAX_LOOPS) {
            refused++;
            return Touch.FULL;
        }
        loops.put(key, new Loop(now, now, pitch, volume));
        started++;
        return Touch.STARTED;
    }

    /**
     * One client tick: the loops that must stop now, idle or at their longest.
     *
     * @param now the client tick
     * @return the loops to stop; each is forgotten
     */
    public List<Stop> advance(long now) {
        List<Stop> out = new ArrayList<>();
        for (Iterator<Map.Entry<CollisionVoiceGate.Key, Loop>> it = loops.entrySet().iterator(); it.hasNext();) {
            Map.Entry<CollisionVoiceGate.Key, Loop> entry = it.next();
            Loop loop = entry.getValue();
            StopCause cause = now < loop.started() ? StopCause.RESET
                    : now - loop.started() >= MAX_TICKS ? StopCause.LIFETIME
                    : now - loop.touched() >= IDLE_TICKS ? StopCause.IDLE : null;
            if (cause != null) {
                it.remove();
                stops[cause.ordinal()]++;
                out.add(new Stop(entry.getKey(), cause, Math.max(0, now - loop.started())));
            }
        }
        return out;
    }

    /**
     * Stops every loop on one ship: it left the client.
     *
     * @param engineId the ship
     * @param now the client tick
     * @return the loops to stop
     */
    public List<Stop> shipGone(long engineId, long now) {
        List<Stop> out = new ArrayList<>();
        for (Iterator<Map.Entry<CollisionVoiceGate.Key, Loop>> it = loops.entrySet().iterator(); it.hasNext();) {
            Map.Entry<CollisionVoiceGate.Key, Loop> entry = it.next();
            if (entry.getKey().engineId() == engineId) {
                it.remove();
                stops[StopCause.SHIP_GONE.ordinal()]++;
                out.add(new Stop(entry.getKey(), StopCause.SHIP_GONE, Math.max(0, now - entry.getValue().started())));
            }
        }
        return out;
    }

    /**
     * Stops everything: a disconnect.
     *
     * @return the loops to stop
     */
    public List<Stop> reset() {
        List<Stop> out = new ArrayList<>();
        for (CollisionVoiceGate.Key key : loops.keySet()) {
            stops[StopCause.RESET.ordinal()]++;
            out.add(new Stop(key, StopCause.RESET, 0));
        }
        loops.clear();
        return out;
    }

    /** @return the loops playing, by key */
    public Map<CollisionVoiceGate.Key, Loop> playing() {
        return Map.copyOf(loops);
    }

    /** @return {@code playing= started= refused= stops={...}} */
    public String describe() {
        StringBuilder out = new StringBuilder("playing=").append(loops.size()).append(" started=").append(started)
                .append(" refused=").append(refused).append(" stops={");
        for (StopCause cause : StopCause.values()) {
            out.append(cause.ordinal() == 0 ? "" : ", ").append(cause.name().toLowerCase(java.util.Locale.ROOT))
                    .append('=').append(stops[cause.ordinal()]);
        }
        return out.append('}').toString();
    }
}
