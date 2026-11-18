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
 * random, a given block every few seconds. A sighting therefore stands for {@link #EXPIRY_TICKS}; a machine that
 * is broken or left behind stops being sighted and is forgotten. Nothing here scans a ship.
 *
 * @param <K> what identifies a placed block
 */
public final class AmbientSources<K> {

    /** How long one sighting stands, in client ticks: several times the gap between display ticks nearby. */
    public static final int EXPIRY_TICKS = 300;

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
        if (before.band() == 0 && clamped > 0) {
            return Optional.of(Transition.STARTED);
        }
        if (before.band() > 0 && clamped == 0) {
            return Optional.of(Transition.STOPPED);
        }
        return Optional.empty();
    }

    /**
     * The machines still standing as of a tick; expired ones are forgotten.
     *
     * @param tick the client tick
     * @return the live sightings, oldest first
     */
    public Map<K, Seen> standing(long tick) {
        seen.values().removeIf(entry -> tick - entry.seenTick() > EXPIRY_TICKS || tick < entry.seenTick());
        return Map.copyOf(seen);
    }

    /** Forgets everything, for a disconnect or a level change. */
    public void clear() {
        seen.clear();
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
