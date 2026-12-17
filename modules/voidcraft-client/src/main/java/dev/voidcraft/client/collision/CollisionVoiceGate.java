package dev.voidcraft.client.collision;

import dev.voidcraft.model.collision.CollisionCue;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Issue #684 (E2): one voice per event cluster, and a ceiling on how many clusters sound in one tick, so a 100-contact
 * burst is heard as one crash rather than a wall of samples and never exhausts the sound engine's channels.
 *
 * <p>A cluster is one episode on one ship and layer. Its first event sounds. Another event in that cluster within {@link
 * #CLUSTER_TICKS} sounds only if it is harder than everything the cluster has sounded so far (an escalation, which the
 * listener should hear), and every scrape event of a cluster keeps its loop alive without sounding again. Past the
 * per-tick ceiling an event is dropped, not queued: a late crash sound is a lie about when it happened. Every drop is
 * counted for the client's diagnostics. {@code CueRateLimiter} still applies its per-cue budget after this.
 *
 * <p>Single-threaded: the client thread owns it, and time is the client's own tick counter.
 */
public final class CollisionVoiceGate {

    /** How long a cluster stays one voice, in client ticks. */
    public static final int CLUSTER_TICKS = 8;
    /** The most clusters admitted to sound in one tick. */
    public static final int MAX_PER_TICK = 4;
    /** The most clusters remembered; the oldest is forgotten past it. */
    public static final int MAX_CLUSTERS = 64;

    /** What the gate decided for one event. */
    public enum Decision {
        /** Sound it. */
        SOUND,
        /** It belongs to a cluster already sounding: say nothing new (a scrape's loop is still kept alive). */
        CLUSTERED,
        /** Past this tick's ceiling: dropped. */
        DROPPED
    }

    /** Field and hull share one tick budget but a strong field cannot mask the ensuing hull break. */
    public record Key(long engineId, long generation, long ordinal, boolean field) {
        public Key(long engineId, long generation, long ordinal) {
            this(engineId, generation, ordinal, false);
        }
    }

    private record Cluster(long opened, CollisionCue.Band loudest) {
    }

    private final Map<Key, Cluster> clusters = new HashMap<>();
    private long tick = Long.MIN_VALUE;
    private int admittedThisTick;
    private long sounded;
    private long clustered;
    private long dropped;

    /**
     * @param key the event's episode on its ship
     * @param band how hard it was
     * @param now the client tick
     * @return what to do with it
     */
    public Decision offer(Key key, CollisionCue.Band band, long now) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(band, "band");
        if (now != tick) {
            if (now < tick) {
                clusters.clear();
            }
            tick = now;
            admittedThisTick = 0;
            expire(now);
        }
        Cluster cluster = clusters.get(key);
        if (cluster != null && now - cluster.opened() < CLUSTER_TICKS && band.compareTo(cluster.loudest()) <= 0) {
            clustered++;
            return Decision.CLUSTERED;
        }
        // Leave the final slot for a heavy or severe impact, even across batches in the same tick.
        int limit = band.compareTo(CollisionCue.Band.HEAVY) < 0 ? MAX_PER_TICK - 1 : MAX_PER_TICK;
        if (admittedThisTick >= limit) {
            dropped++;
            return Decision.DROPPED;
        }
        admittedThisTick++;
        sounded++;
        if (clusters.size() >= MAX_CLUSTERS && !clusters.containsKey(key)) {
            Key oldest = null;
            long opened = Long.MAX_VALUE;
            for (Map.Entry<Key, Cluster> entry : clusters.entrySet()) {
                if (entry.getValue().opened() < opened) {
                    opened = entry.getValue().opened();
                    oldest = entry.getKey();
                }
            }
            clusters.remove(oldest);
        }
        clusters.put(key, new Cluster(cluster != null && now - cluster.opened() < CLUSTER_TICKS ? cluster.opened()
                : now, cluster == null || band.compareTo(cluster.loudest()) > 0 ? band : cluster.loudest()));
        return Decision.SOUND;
    }

    private void expire(long now) {
        for (Iterator<Cluster> it = clusters.values().iterator(); it.hasNext();) {
            if (now - it.next().opened() >= CLUSTER_TICKS) {
                it.remove();
            }
        }
    }

    /** Forgets everything: a new connection. */
    public void reset() {
        clusters.clear();
        tick = Long.MIN_VALUE;
        admittedThisTick = 0;
    }

    /** @return {@code sounded= clustered= dropped=} */
    public String describe() {
        return "sounded=" + sounded + " clustered=" + clustered + " dropped=" + dropped;
    }

    /** @return how many events have sounded */
    public long sounded() {
        return sounded;
    }

    /** @return how many events joined a cluster already sounding */
    public long clustered() {
        return clustered;
    }

    /** @return how many events were dropped at the per-tick ceiling */
    public long dropped() {
        return dropped;
    }

    /** @return the clusters remembered */
    public List<Key> clusters() {
        return new ArrayList<>(clusters.keySet());
    }
}
