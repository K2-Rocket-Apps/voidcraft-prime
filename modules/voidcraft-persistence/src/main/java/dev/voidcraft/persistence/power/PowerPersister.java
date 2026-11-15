package dev.voidcraft.persistence.power;

import dev.voidcraft.domain.power.PowerGraphPersistState;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.planet.PlanetTransfer.Checkpoint;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.persistence.planet.PlanetCheckpointFence;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Writes only dirty power graphs and stages persisted graphs into a {@link PowerNetworkSystem}.
 *
 * <p>Configuration — nodes, edges, mints — is the durable truth; derived networks are rebuilt on
 * adoption, per ADR-0012 D7. A failed {@link #loadAll} unstages any graphs already staged so the
 * system is never left half-restored.
 */
@CalledOn(ThreadRole.GAME)
public final class PowerPersister {

    /** How often, in {@link #saveDirty} calls, one ship's graph is captured at most when off the thread. */
    public static final int DEFAULT_CAPTURE_INTERVAL = 20;

    private final PowerStore store;
    /** The writer, or null when every save is made on the calling thread. */
    private final ExecutorService writer;
    private final PlanetCheckpointFence transferFence;
    private final int captureInterval;
    private final ConcurrentLinkedQueue<Written> written = new ConcurrentLinkedQueue<>();
    private final Set<ShipKey> inFlight = new HashSet<>();
    private final Set<ShipKey> deleting = new HashSet<>();
    private final Map<ShipKey, Long> capturedAt = new HashMap<>();
    private long calls;

    /** One write or delete the writer finished, handed back to the game thread. */
    private record Written(ShipKey ship, Optional<PowerGraphPersistState> saved, RuntimeException failure) {
    }

    /**
     * A persister that saves on the calling thread: every dirty graph, every call.
     *
     * @param store the durable store
     */
    public PowerPersister(PowerStore store) {
        this.store = Objects.requireNonNull(store, "store");
        this.writer = null;
        this.transferFence = new PlanetCheckpointFence(Runnable::run);
        this.captureInterval = 1;
    }

    private PowerPersister(PowerStore store, int captureInterval) {
        this.store = Objects.requireNonNull(store, "store");
        if (captureInterval < 1) {
            throw new IllegalArgumentException("capture interval must be positive, got " + captureInterval);
        }
        this.captureInterval = captureInterval;
        this.writer = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "voidcraft-power-writer");
            thread.setDaemon(true);
            return thread;
        });
        this.transferFence = new PlanetCheckpointFence(writer);
    }

    /**
     * A persister that captures on the game thread and encodes and writes on its own thread
     * (ADR-0003 D7). Encoding a graph rebuilds it from its snapshot, which for a capital hull's
     * 34,000-node grid took the server thread tens of milliseconds on every tick her grid changed
     * (ADR-0089). A ship is captured at most once in {@code captureInterval} calls and never while its
     * last capture is still being written, and is acknowledged only once the write has finished, so
     * a graph that changes again meanwhile stays dirty. Writes and deletes are made in order on one
     * thread, so a retired ship's delete always follows its last write. {@link #flush} saves
     * everything still dirty before the server stops.
     *
     * @param store the durable store
     * @param captureInterval the fewest calls between two captures of one ship
     * @return the persister
     */
    public static PowerPersister offThread(PowerStore store, int captureInterval) {
        return new PowerPersister(store, captureInterval);
    }

    /** Blocks new ordinary captures/deletes; completes asynchronously after older writes on this same writer. */
    public CompletionStage<Void> fenceForTransfer(Id request, ShipKey ship) {
        return transferFence.hold(request, ship);
    }

    /** One immutable checkpoint on the existing writer. Its retained journal payload supplies durable provenance. */
    public CompletionStage<Void> writeTransferCheckpoint(Id request, PowerGraphPersistState captured) {
        Objects.requireNonNull(captured, "captured");
        return transferFence.write(request, captured.ship(), () -> store.save(captured));
    }

    /** Flattens owned pages and encodes on the existing FIFO writer, never by reading the live graph there. */
    public CompletionStage<Checkpoint> retainTransferCheckpoint(
            Id request, PowerCheckpointCodec.Graph captured, long generation, PowerCheckpointCodec codec) {
        var retained = new AtomicReference<Checkpoint>();
        return transferFence.write(request, captured.ship(), () -> {
            var state = preserveMints(captured.flatten(), captured.nodeMint(), captured.edgeMint());
            var checkpoint = codec.graph(state, generation);
            store.save(state);
            retained.set(checkpoint);
        }).thenApply(ignored -> retained.get());
    }

    /** Keeps original payload provenance while raising only the stored mint floor to avoid identity reuse. */
    public CompletionStage<Checkpoint> restoreTransferCheckpoint(Id request, ShipKey ship, Checkpoint checkpoint,
            long minimumNodeMint, long minimumEdgeMint, PowerCheckpointCodec codec) {
        return transferFence.write(request, ship, () -> {
            var state = codec.graph(checkpoint, ship);
            store.save(preserveMints(state, minimumNodeMint, minimumEdgeMint));
        }).thenApply(ignored -> checkpoint);
    }

    private PowerGraphPersistState preserveMints(PowerGraphPersistState state, long nodeFloor, long edgeFloor) {
        if (nodeFloor < 1 || edgeFloor < 1) { throw new IllegalArgumentException("invalid checkpoint mint floor"); }
        var previous = store.loadForTransfer(state.ship());
        if (previous.filter(value -> !value.ship().equals(state.ship())).isPresent()) {
            throw new IllegalArgumentException("power file belongs to another ship");
        }
        return new PowerGraphPersistState(state.ship(), state.snapshot(),
                Math.max(Math.max(state.nodeMint(), nodeFloor),
                        previous.map(PowerGraphPersistState::nodeMint).orElse(1L)),
                Math.max(Math.max(state.edgeMint(), edgeFloor),
                        previous.map(PowerGraphPersistState::edgeMint).orElse(1L)));
    }

    /** Release follows the coordinator's independently resolved ownership and durable receipt. */
    public void releaseTransferFence(Id request, ShipKey ship) { transferFence.release(request, ship); }

    /**
     * Persists currently dirty graphs and acknowledges the captures that were written. Off the
     * thread, this acknowledges what the writer finished since the last call and hands it what is due.
     *
     * @param system the live graphs
     * @throws RuntimeException the store's failure, on the game thread, as a synchronous save would
     */
    @CalledIn(TickPhase.P10_PERSIST_AND_PUBLISH)
    public void saveDirty(PowerNetworkSystem system) {
        Objects.requireNonNull(system, "system");
        if (writer != null) {
            saveOffThread(system);
            return;
        }
        saveNow(system);
    }

    /**
     * Waits for every write in flight, then saves every graph still dirty and deletes every retired
     * ship's file on the calling thread. For the server stopping; the writer is shut down after.
     *
     * @param system the live graphs
     */
    public void flush(PowerNetworkSystem system) {
        Objects.requireNonNull(system, "system");
        if (writer != null) {
            awaitWriter();
            // A write that failed left its ship dirty, and saveNow below retries it on this thread,
            // where a second failure is thrown to the caller.
            acknowledgeWritten(system);
            writer.shutdown();
            inFlight.clear();
            deleting.clear();
        }
        saveNow(system);
    }

    /** Returns once the writer has finished everything handed to it so far; at once when saving on this thread. */
    void awaitWriter() {
        if (writer == null) {
            return;
        }
        try {
            writer.submit(() -> { }).get();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException impossible) {
            throw new IllegalStateException(impossible.getCause());
        }
    }

    private void saveOffThread(PowerNetworkSystem system) {
        calls++;
        RuntimeException failure = acknowledgeWritten(system);
        for (ShipKey ship : system.persistDirtyShips()) {
            if (!transferFence.allows(ship) || inFlight.contains(ship) || deleting.contains(ship)
                    || calls - capturedAt.getOrDefault(ship, Long.MIN_VALUE / 2) < captureInterval) {
                continue;
            }
            Optional<PowerGraphPersistState> state = system.snapshotForPersist(ship);
            if (state.isEmpty()) {
                continue;
            }
            capturedAt.put(ship, calls);
            inFlight.add(ship);
            PowerGraphPersistState captured = state.orElseThrow();
            writer.execute(() -> {
                try {
                    store.save(captured);
                    written.add(new Written(ship, Optional.of(captured), null));
                } catch (RuntimeException failed) {
                    written.add(new Written(ship, Optional.of(captured), failed));
                }
            });
        }
        for (ShipKey ship : system.retired()) {
            if (!transferFence.allows(ship)) { continue; }
            if (!deleting.add(ship)) {
                continue;
            }
            writer.execute(() -> {
                try {
                    store.delete(ship);
                    written.add(new Written(ship, Optional.empty(), null));
                } catch (RuntimeException failed) {
                    written.add(new Written(ship, Optional.empty(), failed));
                }
            });
        }
        if (failure != null) {
            throw failure;
        }
    }

    /** Acknowledges what the writer finished; returns the first failure, after acknowledging the rest. */
    private RuntimeException acknowledgeWritten(PowerNetworkSystem system) {
        RuntimeException first = null;
        Written done;
        while ((done = written.poll()) != null) {
            if (done.saved().isPresent()) {
                inFlight.remove(done.ship());
                if (done.failure() == null) {
                    system.acknowledge(List.of(done.saved().orElseThrow()));
                }
            } else {
                deleting.remove(done.ship());
                if (done.failure() == null) {
                    system.acknowledgeRetirement(Set.of(done.ship()));
                    capturedAt.remove(done.ship());
                }
            }
            if (done.failure() != null && first == null) {
                first = done.failure();
            }
        }
        return first;
    }

    private void saveNow(PowerNetworkSystem system) {
        List<PowerGraphPersistState> dirty = system.snapshotDirtyGraphs(transferFence::allows);
        for (PowerGraphPersistState state : dirty) {
            store.save(state);
        }
        if (!dirty.isEmpty()) {
            system.acknowledge(dirty);
        }
        Set<ShipKey> retired = new HashSet<>(system.retired());
        retired.removeIf(ship -> !transferFence.allows(ship));
        for (ShipKey ship : retired) {
            store.delete(ship);
        }
        if (!retired.isEmpty()) {
            system.acknowledgeRetirement(retired);
        }
    }

    /**
     * Stages every persisted graph for adoption when its ship is admitted.
     *
     * @param system the system to stage into
     * @return how many graphs were staged
     */
    public int loadAll(PowerNetworkSystem system) {
        Objects.requireNonNull(system, "system");
        List<PowerGraphPersistState> states = store.loadAll();
        List<PowerGraphPersistState> staged = new ArrayList<>();
        try {
            for (PowerGraphPersistState state : states) {
                system.install(state);
                staged.add(state);
            }
        } catch (RuntimeException failed) {
            for (PowerGraphPersistState state : staged) {
                system.uninstall(state.ship());
            }
            throw failed;
        }
        return states.size();
    }
}
