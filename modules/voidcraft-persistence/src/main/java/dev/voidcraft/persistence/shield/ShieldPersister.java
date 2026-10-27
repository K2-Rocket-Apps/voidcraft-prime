package dev.voidcraft.persistence.shield;

import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.ship.ShipKey;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Writes only dirty shield banks and rehydrates a {@link ShieldSystem} from the store.
 *
 * <p>A failed {@link #loadAll} uninstalls any banks already restored so the live set is never
 * left half-full.
 */
public final class ShieldPersister {

    private static final int TICK_ENTRY_BUDGET = 64;
    private final ShieldStore store;
    private final Map<ShipKey, Retry> retries = new HashMap<>();
    private long calls;
    private int cursor;

    /** A recoverable store failure, reported on the game thread with its next retry delay. */
    public record Failure(ShipKey ship, String operation, UncheckedIOException cause, int retryAfterCalls) {
    }

    private record Retry(boolean delete, long due, int delay) {
    }

    /**
     * @param store the durable store
     */
    public ShieldPersister(ShieldStore store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    /**
     * Persists currently dirty banks and acknowledges the snapshots that were written.
     *
     * @param system the live banks
     */
    public void saveDirty(ShieldSystem system) {
        List<UncheckedIOException> failures = new ArrayList<>();
        save(system, failure -> failures.add(failure.cause()), true);
        if (!failures.isEmpty()) {
            UncheckedIOException first = failures.get(0);
            for (int i = 1; i < failures.size(); i++) {
                first.addSuppressed(failures.get(i));
            }
            throw first;
        }
    }

    /**
     * Tick entry point: reports I/O failures and retains their dirty/retired keys. Each failed ship
     * is attempted once per due call, after 20, 40, 80, 160, 320, then at most every 600 calls
     * (30 seconds at 20 TPS). No sleep or immediate retry loop runs on the server thread. Other
     * ships continue saving. A round-robin budget examines at most 64 pending entries per call,
     * including cooling-down keys, so a directory-wide denial cannot create an unbounded retry
     * burst or starve the tail. Programming/schema errors still propagate.
     *
     * @param system the live banks, owned by the calling game thread
     * @param onFailure mandatory diagnostic sink, invoked once per failed attempt
     */
    public void saveDirty(ShieldSystem system, Consumer<Failure> onFailure) {
        save(system, onFailure, false);
    }

    /** Attempts every pending bank/retirement once at shutdown, bypassing tick retry delays. */
    public void flush(ShieldSystem system, Consumer<Failure> onFailure) {
        save(system, onFailure, true);
    }

    private void save(ShieldSystem system, Consumer<Failure> onFailure, boolean force) {
        Objects.requireNonNull(system, "system");
        Objects.requireNonNull(onFailure, "onFailure");
        calls++;
        List<ShieldBankSnapshot> dirty = system.snapshotDirty();
        List<ShipKey> retired = List.copyOf(system.retired());
        int total = dirty.size() + retired.size();
        if (total == 0) {
            cursor = 0;
            return;
        }
        int start = force ? 0 : cursor % total;
        int visited = force ? total : Math.min(total, TICK_ENTRY_BUDGET);
        for (int step = 0; step < visited; step++) {
            int index = (start + step) % total;
            boolean delete = index >= dirty.size();
            ShieldBankSnapshot snapshot = delete ? null : dirty.get(index);
            ShipKey ship = delete ? retired.get(index - dirty.size()) : snapshot.ship();
            if (!force && waiting(ship, delete)) {
                continue;
            }
            try {
                if (delete) {
                    store.delete(ship);
                    system.acknowledgeRetirement(Set.of(ship));
                } else {
                    store.save(snapshot);
                    system.acknowledge(List.of(snapshot));
                }
                retries.remove(ship);
            } catch (UncheckedIOException failed) {
                report(ship, delete, failed, onFailure);
            }
        }
        cursor = (start + visited) % total;
    }

    private boolean waiting(ShipKey ship, boolean delete) {
        Retry retry = retries.get(ship);
        return retry != null && retry.delete() == delete && calls < retry.due();
    }

    private void report(ShipKey ship, boolean delete, UncheckedIOException failed, Consumer<Failure> onFailure) {
        Retry previous = retries.get(ship);
        int delay = previous == null || previous.delete() != delete ? 20 : Math.min(600, previous.delay() * 2);
        retries.put(ship, new Retry(delete, calls + delay, delay));
        onFailure.accept(new Failure(ship, delete ? "delete" : "save", failed, delay));
    }

    /**
     * Loads every persisted bank into an empty system.
     *
     * @param system the system to fill
     * @return how many banks were restored
     */
    public int loadAll(ShieldSystem system) {
        Objects.requireNonNull(system, "system");
        List<ShieldBankSnapshot> snapshots = store.loadAll();
        List<ShieldBankSnapshot> restored = new ArrayList<>();
        try {
            for (ShieldBankSnapshot snapshot : snapshots) {
                system.install(snapshot);
                restored.add(snapshot);
            }
        } catch (RuntimeException failed) {
            for (ShieldBankSnapshot snapshot : restored) {
                system.uninstall(snapshot.ship());
            }
            throw failed;
        }
        system.acknowledge(snapshots);
        return snapshots.size();
    }
}
