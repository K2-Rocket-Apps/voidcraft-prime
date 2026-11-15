package dev.voidcraft.persistence.identity;

import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.persistence.planet.PlanetCheckpointFence;
import java.util.ArrayList;
import java.util.Objects;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;

/**
 * Transfer exclusion for the existing whole-file identity writer. Only the selected mapping is retained; ordinary
 * saves still carry other ships and current mint counters. Use the same serial executor for every save, including
 * shutdown. Checkpoint acknowledgement proves ordered writes, not directory-force durability.
 */
public final class PlanetIdentityPersistence implements ShipIdentityStore {
    private final ShipIdentityStore store;
    private final PlanetCheckpointFence fence;
    private volatile Held held;
    private volatile Throwable writeFailure;

    /** Construct on the game thread; only immutable Held and snapshot values cross to the existing writer. */
    public PlanetIdentityPersistence(ShipIdentityStore store, Executor writer) {
        this.store = Objects.requireNonNull(store, "store");
        this.fence = new PlanetCheckpointFence(writer);
    }

    @Override public ShipIdentitySnapshot load() { return store.load(); }

    /** Worker-only ordinary write path. In-flight old jobs are drained by the fence before acknowledgement. */
    @Override public void save(ShipIdentitySnapshot snapshot) {
        requireHealthy();
        try {
            Held current = held;
            store.save(current == null ? snapshot : retain(snapshot, current.scoped()));
        } catch (RuntimeException | Error failure) {
            if (held != null) { writeFailure = failure; }
            throw failure;
        }
    }

    /** Game-thread capture, exactly one mapping with its mint floor; a retry cannot change the captured value. */
    public CompletionStage<Void> fenceForTransfer(Id id, ShipIdentitySnapshot scoped) {
        Objects.requireNonNull(scoped, "scoped");
        if (scoped.ships().size() != 1) {
            throw new IllegalArgumentException("identity checkpoint must name one ship");
        }
        ShipKey ship = scoped.ships().get(0).key();
        Held current = held;
        if (current != null && (!current.id().equals(id) || !current.scoped().equals(scoped))) {
            throw new IllegalStateException("another transfer or snapshot owns the identity fence");
        }
        CompletionStage<Void> barrier = fence.hold(id, ship);
        held = new Held(id, scoped);
        return barrier;
    }

    /** Merge into the latest stored catalog on that same writer; never replay an old whole-file snapshot. */
    public CompletionStage<Void> writeTransferCheckpoint(Id id, ShipKey ship) {
        Held current = held;
        if (current == null) { throw new IllegalStateException("no retained identity checkpoint"); }
        return fence.write(id, ship, () -> {
            requireHealthy();
            try { store.save(retain(store.load(), current.scoped())); }
            catch (RuntimeException | Error failure) {
                writeFailure = failure;
                throw failure;
            }
        });
    }

    /** Explicit resolved-ownership release only, after the older writer and checkpoint job have completed. */
    public void releaseTransferFence(Id id, ShipKey ship) {
        fence.release(id, ship);
        held = null;
        writeFailure = null;
    }

    private void requireHealthy() {
        Throwable failure = writeFailure;
        if (failure != null) {
            throw new IllegalStateException("identity checkpoint failed; preserving the shared file until resolution",
                    failure);
        }
    }

    private static ShipIdentitySnapshot retain(ShipIdentitySnapshot current, ShipIdentitySnapshot scoped) {
        ShipIdentityRecord selected = scoped.ships().get(0);
        var records = new ArrayList<ShipIdentityRecord>(current.ships().size() + 1);
        boolean replaced = false;
        for (ShipIdentityRecord record : current.ships()) {
            if (record.key().equals(selected.key())) {
                if (record.engineId() != selected.engineId()) {
                    throw new IllegalStateException("held Voidcraft identity changed native binding");
                }
                records.add(selected);
                replaced = true;
            } else {
                if (record.engineId() == selected.engineId()) {
                    throw new IllegalStateException("held native identity belongs to another Voidcraft ship");
                }
                records.add(record);
            }
        }
        if (!replaced) { records.add(selected); }
        return new ShipIdentitySnapshot(records, Math.max(current.nextKeyValue(), scoped.nextKeyValue()),
                current.admissionCursor());
    }

    private record Held(Id id, ShipIdentitySnapshot scoped) { }
}
