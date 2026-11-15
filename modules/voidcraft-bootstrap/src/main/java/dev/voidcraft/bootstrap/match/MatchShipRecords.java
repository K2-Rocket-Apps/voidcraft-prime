package dev.voidcraft.bootstrap.match;

import dev.voidcraft.model.ship.ShipKey;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The durable per-ship records Voidcraft keeps for a ship, read and removed by key (Issue #315, ADR-0124 D6): every
 * per-ship store writes one {@code ship-<key>.dat} under its own directory of {@code <world>/voidcraft/}, and prunes
 * it when the ship is retired. A ship the match deleted is retired at once ({@code VsShipAdapter.retireDeleted}), so
 * after a reset this finds none of hers; after a crash, when nothing retired her, the crash sweep removes what this
 * finds for each key the {@link MatchArenaLedger} lists that no live ship holds.
 */
public interface MatchShipRecords {

    /**
     * @param ship a ship's key
     * @return every durable record naming her, as a path relative to Voidcraft's world directory
     */
    List<String> recordsOf(ShipKey ship);

    /**
     * Removes every durable record naming a ship.
     *
     * @param ship a ship's key
     * @return how many were removed
     */
    int delete(ShipKey ship);

    /**
     * Removes the durable records of every ship a dead server's match left in its ledger, before any per-ship store
     * has loaded them (ADR-0124 D5): removed after a store loaded them, a store would keep them in memory and write
     * them back. A key the ledger lists names a ship the match built and the crash sweep is about to delete; if the
     * engine re-mints that key for another ship after the crash (ADR-0111 fact 5), the records found under it were the
     * match ship's and are wrong for her too.
     *
     * @param store the ledger's store, read and left as it is
     * @param records the per-ship records
     * @return how many record files were removed
     */
    public static int pruneLeftBy(MatchArenaLedger.Store store, MatchShipRecords records) {
        int removed = 0;
        java.util.Optional<MatchArenaLedger.Snapshot> left = store.load();
        if (left.isPresent()) {
            for (ShipKey key : left.orElseThrow().keys()) {
                removed += records.delete(key);
            }
        }
        return removed;
    }

    /** For a runtime with no durable stores: nothing to find or remove. */
    MatchShipRecords NONE = new MatchShipRecords() {
        @Override
        public List<String> recordsOf(ShipKey ship) {
            return List.of();
        }

        @Override
        public int delete(ShipKey ship) {
            return 0;
        }
    };

    /**
     * The production records: {@code <root>/<store>/ship-<key>.dat} and its {@code .tmp}, for each named store.
     *
     * @param root {@code <world>/voidcraft}
     * @param stores the per-ship store directories under it
     * @return the records
     */
    static MatchShipRecords files(Path root, List<String> stores) {
        Objects.requireNonNull(root, "root");
        List<String> dirs = List.copyOf(stores);
        return new MatchShipRecords() {
            private List<Path> paths(ShipKey ship) {
                List<Path> paths = new ArrayList<>();
                for (String store : dirs) {
                    Path dir = root.resolve(store);
                    paths.add(dir.resolve("ship-" + ship.value() + ".dat"));
                    paths.add(dir.resolve("ship-" + ship.value() + ".dat.tmp"));
                }
                return paths;
            }

            @Override
            public List<String> recordsOf(ShipKey ship) {
                List<String> found = new ArrayList<>();
                for (Path path : paths(ship)) {
                    if (Files.exists(path)) {
                        found.add(root.relativize(path).toString());
                    }
                }
                return found;
            }

            @Override
            public int delete(ShipKey ship) {
                int removed = 0;
                for (Path path : paths(ship)) {
                    try {
                        if (Files.deleteIfExists(path)) {
                            removed++;
                        }
                    } catch (IOException failed) {
                        throw new UncheckedIOException("could not remove " + path, failed);
                    }
                }
                return removed;
            }
        };
    }
}
