package dev.voidcraft.persistence.power;

import dev.voidcraft.domain.power.ReactorPersistState;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Writes only dirty reactor state and stages persisted snapshots into a
 * {@link ReactorThermalSystem}.
 *
 * <p>Reactor stocks, breaker stress, and unprotected counters are the durable truth; views and
 * trip queues rebuild in P5. A failed {@link #loadAll} unstages any snapshots already staged so
 * the system is never left half-restored.
 *
 * <p>A save or delete that fails with an {@link UncheckedIOException} (on Windows, a replace the
 * file system refuses because something else holds the file) keeps that ship's state dirty and is
 * tried again later, with the same back-off and per-call budget as {@code ShieldPersister}; it does
 * not end the server tick.
 */
@CalledOn(ThreadRole.GAME)
public final class ReactorPersister {

    private static final int TICK_ENTRY_BUDGET = 64;

    private final ReactorStore store;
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
    public ReactorPersister(ReactorStore store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    /**
     * Persists dirty reactor state, throwing the first I/O failure (with the rest suppressed) after
     * every pending entry was attempted once. Entries that failed stay dirty.
     *
     * @param system the live reactor system
     */
    public void saveDirty(ReactorThermalSystem system) {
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
     * Tick entry point: persists dirty reactor state and acknowledges what was written. A ship whose
     * save or delete fails is reported and retried after 20, 40, 80, 160, 320, then at most every
     * 600 calls; other ships keep saving, and at most 64 pending entries are examined per call. No
     * sleep or immediate retry runs on the server thread. Programming and schema errors still
     * propagate.
     *
     * @param system the live reactor system
     * @param onFailure invoked once per failed attempt
     */
    @CalledIn(TickPhase.P10_PERSIST_AND_PUBLISH)
    public void saveDirty(ReactorThermalSystem system, Consumer<Failure> onFailure) {
        save(system, onFailure, false);
    }

    /** Attempts every pending save and retirement once at shutdown, ignoring retry delays. */
    public void flush(ReactorThermalSystem system, Consumer<Failure> onFailure) {
        save(system, onFailure, true);
    }

    private void save(ReactorThermalSystem system, Consumer<Failure> onFailure, boolean force) {
        Objects.requireNonNull(system, "system");
        Objects.requireNonNull(onFailure, "onFailure");
        calls++;
        List<ReactorPersistState> dirty = system.snapshotDirty();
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
            ReactorPersistState state = delete ? null : dirty.get(index);
            ShipKey ship = delete ? retired.get(index - dirty.size()) : state.ship();
            if (!force && waiting(ship, delete)) {
                continue;
            }
            try {
                if (delete) {
                    store.delete(ship);
                    system.acknowledgeRetirement(Set.of(ship));
                } else {
                    store.save(state);
                    system.acknowledge(List.of(state));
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
     * Stages every persisted snapshot for adoption when its ship is admitted.
     *
     * @param system the system to stage into
     * @return how many snapshots were staged
     */
    public int loadAll(ReactorThermalSystem system) {
        Objects.requireNonNull(system, "system");
        List<ReactorPersistState> states = store.loadAll();
        List<ReactorPersistState> staged = new ArrayList<>();
        try {
            for (ReactorPersistState state : states) {
                system.install(state);
                staged.add(state);
            }
        } catch (RuntimeException failed) {
            for (ReactorPersistState state : staged) {
                system.uninstall(state.ship());
            }
            throw failed;
        }
        return states.size();
    }
}
