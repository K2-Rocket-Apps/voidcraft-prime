package dev.voidcraft.bootstrap.match;

import dev.voidcraft.application.scenario.ScenarioStage;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.persistence.io.FileReplace;
import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;

/**
 * What a match holds of the world, written down the moment it takes it (Issue #315, ADR-0124 D5): the engine id of
 * every ship its staging assembled, the Voidcraft key each became, and every chunk it forced. Vanilla saves forced
 * chunks in the world and Valkyrien Skies saves ships, but the staging run's own record of them is in memory, so a
 * server killed mid-match would leave them with nothing to say they were a match's. The crash sweep reads this on the
 * next boot and removes exactly what it lists.
 *
 * <p>Every change is written through at once, atomically (a temporary file moved over the old one), on the server
 * thread: a few writes a match, at its staging and its reset. The ledger is emptied when a reset has given everything
 * back, so a ledger found at boot is always a match that did not finish its reset.
 */
public final class MatchArenaLedger {

    /** Where a ledger is kept. */
    public interface Store {
        /** @return what was last saved, or empty when nothing was */
        Optional<Snapshot> load();

        /**
         * Replaces what is saved.
         *
         * @param snapshot the ledger now
         */
        void save(Snapshot snapshot);

        /** Forgets what is saved: the match it named gave everything back. */
        void clear();
    }

    /**
     * The ledger at one moment.
     *
     * @param match the match that holds the world, or 0 for none
     * @param ships engine id to the ship's match name
     * @param keys the Voidcraft keys the match's ships were given
     * @param chunks every chunk the match forced, by dimension, packed as {@code ForcedChunks} packs them
     * @param purges the shipyard claims of deleted match ships whose saved chunks are still to be deleted (ADR-0124 D7)
     */
    public record Snapshot(int match, Map<Long, String> ships, Set<ShipKey> keys, Map<DimensionKey, Set<Long>> chunks,
            Set<ScenarioStage.ShipyardClaim> purges) {
        public Snapshot {
            purges = Set.copyOf(purges);
            ships = Map.copyOf(ships);
            keys = Set.copyOf(keys);
            Map<DimensionKey, Set<Long>> copy = new LinkedHashMap<>();
            chunks.forEach((dimension, packed) -> {
                if (!packed.isEmpty()) {
                    copy.put(dimension, Set.copyOf(packed));
                }
            });
            chunks = Map.copyOf(copy);
        }

        /** @return whether it holds nothing */
        public boolean empty() {
            return ships.isEmpty() && keys.isEmpty() && chunks.isEmpty() && purges.isEmpty();
        }

        /** @return how many chunks it lists */
        public int chunkCount() {
            return chunks.values().stream().mapToInt(Set::size).sum();
        }
    }

    private final Store store;
    private final Optional<Snapshot> left;
    private int match;
    private final Map<Long, String> ships = new LinkedHashMap<>();
    private final Set<ShipKey> keys = new LinkedHashSet<>();
    private final Map<DimensionKey, Set<Long>> chunks = new LinkedHashMap<>();
    private final Set<ScenarioStage.ShipyardClaim> purges = new LinkedHashSet<>();

    /**
     * @param store where it is kept
     */
    public MatchArenaLedger(Store store) {
        this.store = Objects.requireNonNull(store, "store");
        // What the last server left is held in memory too, so a match started before the crash sweep has removed all
        // of it writes it back with its own rather than over it.
        this.left = store.load().filter(snapshot -> !snapshot.empty());
        left.ifPresent(found -> {
            ships.putAll(found.ships());
            keys.addAll(found.keys());
            found.chunks().forEach((dimension, packed) -> chunks.put(dimension, new LinkedHashSet<>(packed)));
            purges.addAll(found.purges());
        });
    }

    /** @return what the store held when this server started, before this ledger wrote anything */
    public Optional<Snapshot> left() {
        return left;
    }

    /**
     * Forgets what the last server left once the crash sweep has removed it, keeping anything it could not.
     *
     * @param engineIds the engine ships still there
     */
    public void swept(java.util.Collection<Long> engineIds) {
        Map<Long, String> still = new LinkedHashMap<>();
        for (long id : engineIds) {
            String name = ships.get(id);
            still.put(id, name == null ? "left by an earlier server" : name);
        }
        ships.clear();
        ships.putAll(still);
        keys.clear();
        chunks.clear();
        persist();
    }

    /**
     * Records a deleted match ship's shipyard claim, whose saved chunks are to be deleted once none is loaded. Kept
     * across a clean reset and a restart until {@link #purged} crosses it off.
     *
     * @param claim her claim
     */
    public void purge(ScenarioStage.ShipyardClaim claim) {
        if (purges.add(Objects.requireNonNull(claim, "claim"))) {
            write();
        }
    }

    /**
     * Crosses off a claim whose saved chunks are gone.
     *
     * @param claim the claim
     */
    public void purged(ScenarioStage.ShipyardClaim claim) {
        if (purges.remove(claim)) {
            persist();
        }
    }

    /** @return the claims still to purge */
    public List<ScenarioStage.ShipyardClaim> pendingPurges() {
        return List.copyOf(purges);
    }

    /** @return whether a claim is still to purge: one field read while none is */
    public boolean purging() {
        return !purges.isEmpty();
    }

    /** Writes the ledger, or removes its file once it holds nothing at all. */
    private void persist() {
        if (match == 0 && ships.isEmpty() && keys.isEmpty() && chunks.isEmpty() && purges.isEmpty()) {
            store.clear();
        } else {
            write();
        }
    }

    /**
     * Starts recording a match. Whatever an earlier match's reset could not give back stays listed, so the next
     * reset tries it again and a crash still finds it.
     *
     * @param number the match's number
     */
    public void begin(int number) {
        match = number;
        write();
    }

    /**
     * Records an engine ship the match assembled.
     *
     * @param engineId its engine id
     * @param name what the match is building her as
     */
    public void ship(long engineId, String name) {
        if (!Objects.equals(ships.put(engineId, name), name)) {
            write();
        }
    }

    /**
     * Forgets an engine ship the match deleted.
     *
     * @param engineId its engine id
     */
    public void shipGone(long engineId) {
        if (ships.remove(engineId) != null) {
            write();
        }
    }

    /**
     * Records the key a match ship was given.
     *
     * @param key her key
     */
    public void key(ShipKey key) {
        if (keys.add(Objects.requireNonNull(key, "key"))) {
            write();
        }
    }

    /**
     * Records chunks the match forced.
     *
     * @param dimension their dimension
     * @param packed the chunks
     */
    public void forced(DimensionKey dimension, List<Long> packed) {
        if (!packed.isEmpty() && chunks.computeIfAbsent(dimension, ignored -> new LinkedHashSet<>()).addAll(packed)) {
            write();
        }
    }

    /**
     * Forgets chunks the match released.
     *
     * @param dimension their dimension
     * @param packed the chunks
     */
    public void released(DimensionKey dimension, List<Long> packed) {
        Set<Long> held = chunks.get(dimension);
        if (held != null && held.removeAll(packed)) {
            if (held.isEmpty()) {
                chunks.remove(dimension);
            }
            write();
        }
    }

    /**
     * Empties the ledger of a match: it gave everything back, or the crash sweep removed what it listed. Shipyards
     * still to purge stay until they are purged.
     */
    public void clear() {
        match = 0;
        ships.clear();
        keys.clear();
        chunks.clear();
        persist();
    }

    /** @return the ledger now */
    public Snapshot snapshot() {
        Map<DimensionKey, Set<Long>> copy = new LinkedHashMap<>();
        chunks.forEach((dimension, packed) -> copy.put(dimension, new LinkedHashSet<>(packed)));
        return new Snapshot(match, ships, keys, copy, purges);
    }

    private void write() {
        store.save(snapshot());
    }

    // ------------------------------------------------------------------ stores

    /** A ledger kept in memory: tests, and a "crash" that keeps the store and builds a new runtime over it. */
    public static final class InMemory implements Store {
        private Snapshot saved;

        @Override
        public Optional<Snapshot> load() {
            return Optional.ofNullable(saved);
        }

        @Override
        public void save(Snapshot snapshot) {
            saved = Objects.requireNonNull(snapshot, "snapshot");
        }

        @Override
        public void clear() {
            saved = null;
        }
    }

    /**
     * A ledger kept in {@code <world>/voidcraft/match/arena-ledger.properties}. An unreadable file is set aside as
     * {@code .unreadable} and read as empty, so a damaged ledger never stops a server starting; the sweep's slug and
     * tag passes still run.
     */
    public static final class FileStore implements Store {
        private final Path file;

        /**
         * @param file the ledger's file
         */
        public FileStore(Path file) {
            this.file = Objects.requireNonNull(file, "file");
        }

        @Override
        public Optional<Snapshot> load() {
            if (!Files.isRegularFile(file)) {
                return Optional.empty();
            }
            Properties properties = new Properties();
            try (Reader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                properties.load(in);
                return Optional.of(decode(properties));
            } catch (IOException | RuntimeException unreadable) {
                try {
                    FileReplace.move(file, file.resolveSibling(file.getFileName() + ".unreadable"),
                            StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException ignored) {
                    // Reading it as empty is still right; the file stays where it is.
                }
                return Optional.empty();
            }
        }

        @Override
        public void save(Snapshot snapshot) {
            Properties properties = encode(snapshot);
            try {
                Files.createDirectories(file.getParent());
                Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
                try (Writer out = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
                    properties.store(out, "Voidcraft match arena ledger (Issue #315); the crash sweep reads it");
                }
                try {
                    FileReplace.move(temporary, file, StandardCopyOption.REPLACE_EXISTING,
                            StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException notAtomic) {
                    FileReplace.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (IOException failed) {
                throw new UncheckedIOException("could not write the match arena ledger " + file, failed);
            }
        }

        @Override
        public void clear() {
            try {
                Files.deleteIfExists(file);
            } catch (IOException failed) {
                throw new UncheckedIOException("could not remove the match arena ledger " + file, failed);
            }
        }
    }

    static Properties encode(Snapshot snapshot) {
        Properties properties = new Properties();
        properties.setProperty("schema", "1");
        properties.setProperty("match", Integer.toString(snapshot.match()));
        snapshot.ships().forEach((id, name) -> properties.setProperty("ship." + id, name));
        List<String> keys = new ArrayList<>();
        snapshot.keys().forEach(key -> keys.add(Long.toString(key.value())));
        properties.setProperty("keys", String.join(",", keys));
        snapshot.chunks().forEach((dimension, packed) -> {
            List<String> each = new ArrayList<>();
            packed.forEach(chunk -> each.add(Long.toString(chunk)));
            properties.setProperty("chunks." + dimension.namespace() + ":" + dimension.path(), String.join(",", each));
        });
        int n = 0;
        for (ScenarioStage.ShipyardClaim claim : snapshot.purges()) {
            properties.setProperty("purge." + n++, claim.dimension().namespace() + ":" + claim.dimension().path() + ","
                    + claim.minChunkX() + "," + claim.minChunkZ() + "," + claim.maxChunkX() + "," + claim.maxChunkZ());
        }
        return properties;
    }

    static Snapshot decode(Properties properties) {
        if (!"1".equals(properties.getProperty("schema"))) {
            throw new IllegalArgumentException("unknown ledger schema " + properties.getProperty("schema"));
        }
        int match = Integer.parseInt(properties.getProperty("match", "0"));
        Map<Long, String> ships = new TreeMap<>();
        Set<ShipKey> keys = new LinkedHashSet<>();
        Map<DimensionKey, Set<Long>> chunks = new LinkedHashMap<>();
        Set<ScenarioStage.ShipyardClaim> purges = new LinkedHashSet<>();
        for (String name : properties.stringPropertyNames()) {
            String value = properties.getProperty(name);
            if (name.startsWith("ship.")) {
                ships.put(Long.parseLong(name.substring("ship.".length())), value);
            } else if (name.startsWith("chunks.")) {
                String[] id = name.substring("chunks.".length()).split(":", 2);
                Set<Long> packed = new LinkedHashSet<>();
                for (String chunk : value.split(",")) {
                    if (!chunk.isBlank()) {
                        packed.add(Long.parseLong(chunk.trim()));
                    }
                }
                chunks.put(new DimensionKey(id[0], id[1]), packed);
            } else if (name.startsWith("purge.")) {
                String[] part = value.split(",");
                String[] id = part[0].split(":", 2);
                purges.add(new ScenarioStage.ShipyardClaim(new DimensionKey(id[0], id[1]), Integer.parseInt(part[1]),
                        Integer.parseInt(part[2]), Integer.parseInt(part[3]), Integer.parseInt(part[4])));
            } else if (name.equals("keys")) {
                for (String key : value.split(",")) {
                    if (!key.isBlank()) {
                        keys.add(new ShipKey(Long.parseLong(key.trim())));
                    }
                }
            }
        }
        return new Snapshot(match, ships, keys, chunks, purges);
    }
}
