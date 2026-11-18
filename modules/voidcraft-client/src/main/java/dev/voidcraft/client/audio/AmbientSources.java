package dev.voidcraft.client.audio;

import dev.voidcraft.model.audio.AmbientKind;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Remembers which machines the client has lately been shown, so each can hum where it stands.
 *
 * <p>The client is told about a machine by the game's own display tick, which visits blocks near the viewer at
 * random: a given block every few seconds when it is close and the hull is small, far less often otherwise. A
 * sighting therefore stands for {@link #EXPIRY_TICKS}; a machine that stops being sighted is forgotten. Nothing here
 * scans a ship.
 *
 * @param <K> what identifies a placed block
 */
public final class AmbientSources<K> {

    /**
     * How long one sighting stands, in client ticks. Inside a large hull, or beyond 16 blocks, the display tick
     * can take twenty seconds to come back to a block, so a sighting stands for a minute. It costs nothing to keep
     * one: a machine is only ever offered as a sound while the viewer is in its range and the block is still that
     * machine.
     */
    public static final int EXPIRY_TICKS = 1200;

    /** The least time between two start or stop sounds from one reactor, so a band on its edge cannot chatter. */
    public static final int TRANSITION_GAP_TICKS = 200;

    /** The most machines remembered; past it the oldest sighting is dropped. */
    public static final int MAX_SOURCES = 96;

    /** What a reactor core's heat band did between two sightings. */
    public enum Transition {
        /** It warmed from cold. */
        STARTED,
        /** It went cold. */
        STOPPED
    }

    /**
     * One remembered machine.
     *
     * @param kind what it is
     * @param band its heat band when last seen, 0 to 3; 0 for a machine with no band
     * @param seenTick when it was last seen
     */
    public record Seen(AmbientKind kind, int band, long seenTick) {
    }

    private final Map<K, Long> lastTransition = new java.util.HashMap<>();

    private final Map<K, Seen> seen = new LinkedHashMap<>();

    /**
     * Records a sighting.
     *
     * @param key the block
     * @param kind what it is
     * @param band its heat band, 0 to 3
     * @param tick the client tick
     * @return what a reactor's band did since its last sighting, if it crossed cold
     */
    public Optional<Transition> sighted(K key, AmbientKind kind, int band, long tick) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(kind, "kind");
        int clamped = Math.max(0, Math.min(3, band));
        Seen before = seen.remove(key);
        seen.put(key, new Seen(kind, clamped, tick));
        if (seen.size() > MAX_SOURCES) {
            Iterator<K> oldest = seen.keySet().iterator();
            oldest.next();
            oldest.remove();
        }
        if (kind != AmbientKind.REACTOR || before == null || before.kind() != kind) {
            return Optional.empty();
        }
        boolean crossed = (before.band() == 0) != (clamped == 0);
        Long last = lastTransition.get(key);
        if (!crossed || last != null && tick - last < TRANSITION_GAP_TICKS && tick >= last) {
            return Optional.empty();
        }
        lastTransition.put(key, tick);
        return Optional.of(clamped > 0 ? Transition.STARTED : Transition.STOPPED);
    }

    /**
     * The machines still standing as of a tick; expired ones are forgotten.
     *
     * @param tick the client tick
     * @return the live sightings, oldest first
     */
    public Map<K, Seen> standing(long tick) {
        seen.values().removeIf(entry -> tick - entry.seenTick() > EXPIRY_TICKS || tick < entry.seenTick());
        lastTransition.keySet().retainAll(seen.keySet());
        return Map.copyOf(seen);
    }

    /** Forgets everything, for a disconnect or a level change. */
    public void clear() {
        seen.clear();
        lastTransition.clear();
    }

    /**
     * How loud a machine's loop wants to be: a reactor rises with its heat band, the rest are steady.
     *
     * @param sighting the machine
     * @return a level in {@code (0, 1]}
     */
    public static double level(Seen sighting) {
        return switch (sighting.kind()) {
            case REACTOR -> 0.55 + 0.15 * sighting.band();
            case MACHINERY -> 0.6;
            case VENT -> 0.5;
            case CONSOLE -> 0.35;
        };
    }

    /**
     * The pitch of a machine's loop: a hotter reactor runs a little higher.
     *
     * @param sighting the machine
     * @return a pitch near 1
     */
    public static float pitch(Seen sighting) {
        return sighting.kind() == AmbientKind.REACTOR ? 0.94f + 0.04f * sighting.band() : 1.0f;
    }
}
