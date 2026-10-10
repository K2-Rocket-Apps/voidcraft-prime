package dev.voidcraft.domain.content;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.Discovery;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Which player has discovered which hidden object (ADR-0109 D9), durable in {@code space-objects.dat} schema 3.
 *
 * <p>The existing knowledge ledger is scoped to station seats and ship contacts and cannot hold an object that is
 * not a ship, so this is its own. A discovery is one player's: another player's view is unaffected, which is what
 * lets two clients on one server see different skies.
 *
 * <p>It counts against the {@link RecordCap} object state and bindings share. At the cap a new pair is <b>not
 * recorded</b> ({@link Outcome#STATE_CAP}) and says so; a pair already known needs no room and nothing
 * recorded is ever dropped. A {@link #restore} keeps every record, even past the cap.
 *
 * <p>{@link #visibilityVersion} is per player and in memory only: it moves when <i>that</i> player's set grows, and
 * is what the projector adds to its coalescing key. A restore does not move it, because a restart has no sky sent
 * to be out of date.
 *
 * <p>Thread ownership: the server game thread. {@link #snapshot} is immutable and may be handed to another.
 */
public final class DiscoveryLedger {

    /** What recording a pair did. */
    public enum Outcome {
        /** The pair is new and is now recorded. */
        RECORDED,
        /** The player had already discovered it. */
        ALREADY,
        /** The pair is new but the durable cap is full, so it was not recorded. */
        STATE_CAP
    }

    private final RecordCap cap;
    /**
     * Kept in the order the file is written in (player, then key text), so a snapshot is a linear copy and not a
     * sort: it is taken on the server thread about once a second while anything changes (review I1).
     */
    private final TreeMap<ActorKey, TreeMap<CelestialKey, Discovery>> byPlayer =
            new TreeMap<>(Comparator.comparingLong(ActorKey::value));
    private final Map<ActorKey, Long> visibility = new HashMap<>();
    private int size;
    private long version;
    private List<Discovery> snapshot = List.of();
    private long snapshotVersion;

    /**
     * @param cap the durable cap this ledger counts against; the ledger registers its own size with it
     */
    public DiscoveryLedger(RecordCap cap) {
        this.cap = Objects.requireNonNull(cap, "cap");
        cap.add(() -> size);
    }

    /**
     * Record that a player discovered an object.
     *
     * @param player the player
     * @param object the object's key
     * @return what happened
     */
    public Outcome record(ActorKey player, CelestialKey object) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(object, "object");
        TreeMap<CelestialKey, Discovery> known = byPlayer.get(player);
        if (known != null && known.containsKey(object)) {
            return Outcome.ALREADY;
        }
        if (!cap.hasRoom()) {
            return Outcome.STATE_CAP;
        }
        byPlayer.computeIfAbsent(player, unused -> new TreeMap<>(CelestialKey.TEXT_ORDER))
                .put(object, new Discovery(player, object));
        visibility.merge(player, 1L, Long::sum);
        size++;
        version++;
        return Outcome.RECORDED;
    }

    /**
     * @param player a player
     * @param object an object's key
     * @return whether that player has discovered it
     */
    public boolean discovered(ActorKey player, CelestialKey object) {
        TreeMap<CelestialKey, Discovery> known = byPlayer.get(Objects.requireNonNull(player, "player"));
        return known != null && known.containsKey(Objects.requireNonNull(object, "object"));
    }

    /**
     * @param player a player
     * @return a number that moves when this player's set of discoveries grows, zero until then; one player's
     *     discovery never moves another's
     */
    public long visibilityVersion(ActorKey player) {
        return visibility.getOrDefault(Objects.requireNonNull(player, "player"), 0L);
    }

    /** @return a number that grows with every change to the records, which is how the runtime knows to write them */
    public long version() {
        return version;
    }

    /** @return how many records there are */
    public int size() {
        return size;
    }

    /**
     * Replace the ledger with what a file held, every record kept.
     *
     * @param saved the records, at most one per pair
     * @throws IllegalArgumentException when a pair appears twice
     */
    public void restore(Collection<Discovery> saved) {
        Objects.requireNonNull(saved, "saved");
        TreeMap<ActorKey, TreeMap<CelestialKey, Discovery>> restored =
                new TreeMap<>(Comparator.comparingLong(ActorKey::value));
        int count = 0;
        for (Discovery discovery : saved) {
            if (restored.computeIfAbsent(discovery.player(), unused -> new TreeMap<>(CelestialKey.TEXT_ORDER))
                    .put(discovery.object(), discovery) != null) {
                throw new IllegalArgumentException("two records for one discovery: " + discovery);
            }
            count++;
        }
        byPlayer.clear();
        byPlayer.putAll(restored);
        size = count;
        version++;
    }

    /**
     * @return an immutable copy of every record, sorted by player and then key text: what a write persists. It is a
     *     linear copy of what is already in order, taken again only when a record has changed since the last one, so
     *     the same instance comes back until then
     */
    public List<Discovery> snapshot() {
        if (snapshotVersion != version) {
            List<Discovery> all = new ArrayList<>(size);
            byPlayer.values().forEach(records -> all.addAll(records.values()));
            snapshot = List.copyOf(all);
            snapshotVersion = version;
        }
        return snapshot;
    }

    /**
     * @param player a player
     * @return what they have discovered, sorted by key
     */
    public List<CelestialKey> discoveriesOf(ActorKey player) {
        TreeMap<CelestialKey, Discovery> known = byPlayer.get(Objects.requireNonNull(player, "player"));
        return known == null ? List.of() : List.copyOf(known.keySet());
    }

    /** @return every player with a discovery and how many each has, sorted by player */
    public Map<ActorKey, Integer> countsByPlayer() {
        Map<ActorKey, Integer> counts = new TreeMap<>(Comparator.comparingLong(ActorKey::value));
        byPlayer.forEach((player, objects) -> counts.put(player, objects.size()));
        return counts;
    }
}
