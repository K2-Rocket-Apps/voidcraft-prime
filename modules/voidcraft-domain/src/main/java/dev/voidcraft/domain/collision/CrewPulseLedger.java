package dev.voidcraft.domain.collision;

import dev.voidcraft.model.collision.EpisodeId;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.UUID;

/**
 * Issue #681 (D5): each crew member feels each pulse of each episode at most once. Bounded: the oldest keys go first,
 * and a key that old belongs to an episode long settled.
 *
 * <p>Server thread only. Not persisted: a pulse lasts a fraction of a second, and a restart cannot replay one.
 */
public final class CrewPulseLedger {

    /** The most keys kept. */
    public static final int MAX_KEYS = 4096;

    private record Key(EpisodeId episode, long pulse, UUID crew) {
    }

    private final LinkedHashSet<Key> applied = new LinkedHashSet<>();

    /**
     * Claims one crew member's share of one pulse.
     *
     * @param episode the episode
     * @param pulse the pulse ordinal
     * @param crew the crew member
     * @return true the first time, false ever after
     */
    public boolean claim(EpisodeId episode, long pulse, UUID crew) {
        Key key = new Key(Objects.requireNonNull(episode, "episode"), pulse, Objects.requireNonNull(crew, "crew"));
        if (!applied.add(key)) {
            return false;
        }
        Iterator<Key> oldest = applied.iterator();
        while (applied.size() > MAX_KEYS) {
            oldest.next();
            oldest.remove();
        }
        return true;
    }

    /** @return the keys held */
    public int size() {
        return applied.size();
    }
}
