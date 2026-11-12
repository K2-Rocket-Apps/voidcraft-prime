package dev.voidcraft.client.transporter;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Which ship models the transporter keeps (ADR-0152 Amendment 6, plan section 6.9): at most {@value #MAX_SHIPS}, the
 * least recently drawn going first, and never more than {@link #MAX_BYTES} of GPU memory between them. A pinned ship
 * (the console's own) is evicted only when it is the only one left over the cap.
 *
 * @param <K> how a ship is named
 */
public final class HologramCachePolicy<K> {

    /** The most ships kept. */
    public static final int MAX_SHIPS = 4;
    /** The most GPU memory their meshes may hold, bytes. */
    public static final long MAX_BYTES = 96L << 20;

    private final int maxShips;
    private final long maxBytes;
    private final LinkedHashMap<K, Long> kept = new LinkedHashMap<>(8, 0.75f, true);

    /** The plan's caps. */
    public HologramCachePolicy() {
        this(MAX_SHIPS, MAX_BYTES);
    }

    /**
     * @param maxShips the most ships kept
     * @param maxBytes the most bytes between them
     */
    public HologramCachePolicy(int maxShips, long maxBytes) {
        if (maxShips < 1 || maxBytes < 1) {
            throw new IllegalArgumentException("a cache keeps at least one ship and one byte");
        }
        this.maxShips = maxShips;
        this.maxBytes = maxBytes;
    }

    /**
     * Records a ship drawn this frame and the bytes its mesh holds.
     *
     * @param ship the ship
     * @param bytes its mesh's bytes now
     * @param pinned ships to keep while any other can go
     * @return the ships to release, least recent first
     */
    public List<K> touch(K ship, long bytes, Set<K> pinned) {
        Objects.requireNonNull(ship, "ship");
        kept.put(ship, Math.max(0L, bytes));
        List<K> evicted = new ArrayList<>();
        while (kept.size() > maxShips || total() > maxBytes) {
            K victim = victim(ship, pinned);
            if (victim == null) {
                break;
            }
            kept.remove(victim);
            evicted.add(victim);
        }
        return evicted;
    }

    /** @param ship a ship released for its own reasons */
    public void forget(K ship) {
        kept.remove(ship);
    }

    /** @return every ship kept, least recent first */
    public List<K> kept() {
        return List.copyOf(kept.keySet());
    }

    /** @return the bytes kept */
    public long total() {
        long sum = 0;
        for (long bytes : kept.values()) {
            sum += bytes;
        }
        return sum;
    }

    /** Forgets everything: a disconnect or a level change. */
    public void clear() {
        kept.clear();
    }

    private K victim(K current, Set<K> pinned) {
        K pinnedVictim = null;
        Iterator<Map.Entry<K, Long>> each = kept.entrySet().iterator();
        while (each.hasNext()) {
            K candidate = each.next().getKey();
            if (candidate.equals(current)) {
                continue;
            }
            if (!pinned.contains(candidate)) {
                return candidate;
            }
            if (pinnedVictim == null) {
                pinnedVictim = candidate;
            }
        }
        return pinnedVictim;
    }
}
