package dev.voidcraft.adapter.vs;

import dev.voidcraft.domain.planet.PlanetTransferPorts.Progress;
import dev.voidcraft.domain.ship.ShipCheckpointPort;
import dev.voidcraft.model.planet.PlanetTransfer.Bytes;
import dev.voidcraft.model.planet.PlanetTransfer.Checkpoint;
import dev.voidcraft.model.planet.PlanetTransfer.Fault;
import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.persistence.identity.PlanetIdentityPersistence;
import dev.voidcraft.persistence.identity.ShipIdentityCodec;
import dev.voidcraft.persistence.identity.ShipIdentityRecord;
import dev.voidcraft.persistence.identity.ShipIdentitySnapshot;
import dev.voidcraft.persistence.identity.UnsupportedSchemaVersionException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.LongSupplier;

/** One captured identity and two ordered writer jobs. No live record is read from the writer thread. */
final class VsIdentityCheckpoint implements ShipCheckpointPort {
    private static final int MAX_IDENTITY_BYTES = 4096;
    private static final int SINGLE_IDENTITY_HEADER_BYTES = 52;
    private final Thread owner = Thread.currentThread();
    private final Function<ShipKey, VsShipRecord> records;
    private final LongSupplier nextKey;
    private final PlanetIdentityPersistence persistence;
    private final ShipIdentityCodec codec = new ShipIdentityCodec();
    private Pending pending;

    VsIdentityCheckpoint(Function<ShipKey, VsShipRecord> records, LongSupplier nextKey,
            PlanetIdentityPersistence persistence) {
        this.records = Objects.requireNonNull(records, "records");
        this.nextKey = Objects.requireNonNull(nextKey, "nextKey");
        this.persistence = Objects.requireNonNull(persistence, "persistence");
    }

    @Override public Capture capture(Id id, ShipHandle fenced, Optional<Checkpoint> retained) {
        requireOwner();
        Objects.requireNonNull(retained, "retained");
        VsShipRecord record = records.apply(fenced.ship());
        if (record == null || !record.ownsTransfer(id, fenced)) { return refused(id, fenced, Fault.CONFLICT); }
        if (retained.filter(value -> value.payload().size() > MAX_IDENTITY_BYTES).isPresent()
                || (long) record.dimension().namespace().length() + record.dimension().path().length()
                        > MAX_IDENTITY_BYTES - SINGLE_IDENTITY_HEADER_BYTES) {
            return refused(id, fenced, Fault.CAPACITY);
        }
        if (pending == null) {
            try {
                byte[] bytes = retained.map(value -> value.payload().copy()).orElse(null);
                if (bytes != null && (bytes.length < SINGLE_IDENTITY_HEADER_BYTES
                        || ByteBuffer.wrap(bytes).getInt(28) != 1)) {
                    return refused(id, fenced, Fault.CONFLICT);
                }
                var scoped = bytes != null ? codec.decode(bytes)
                        : new ShipIdentitySnapshot(List.of(new ShipIdentityRecord(record.key(), record.engineId(),
                                record.dimension())), nextKey.getAsLong(), 0);
                if (bytes != null && !Arrays.equals(bytes, codec.encode(scoped))) {
                    return refused(id, fenced, Fault.CONFLICT);
                }
                Checkpoint checkpoint = retained.orElseGet(() -> new Checkpoint("identity", fenced.epoch().value(),
                        "vs-2.4.11/" + record.engineId(), new Bytes(codec.encode(scoped))));
                if (checkpoint.payload().size() > MAX_IDENTITY_BYTES) { return refused(id, fenced, Fault.CAPACITY); }
                if (!valid(record, checkpoint, scoped)) { return refused(id, fenced, Fault.CONFLICT); }
                // Retain the journal payload exactly, while preserving identities minted since that payload existed.
                var writerScope = new ShipIdentitySnapshot(scoped.ships(),
                        Math.max(scoped.nextKeyValue(), nextKey.getAsLong()), scoped.admissionCursor());
                var barrier = persistence.fenceForTransfer(id, writerScope).toCompletableFuture();
                pending = new Pending(id, fenced, checkpoint, barrier);
            } catch (RuntimeException invalid) {
                return refused(id, fenced, Fault.CONFLICT);
            }
        }
        if (!pending.id.equals(id) || !pending.handle.equals(fenced)
                || retained.isPresent() && !retained.orElseThrow().equals(pending.checkpoint)) {
            return refused(id, fenced, Fault.CONFLICT);
        }
        if (pending.failed || pending.barrier.isCompletedExceptionally()) {
            return refused(id, fenced, Fault.UNREADABLE);
        }
        if (!pending.barrier.isDone()) { return waiting(id, fenced); }
        if (pending.write == null) {
            try { pending.write = persistence.writeTransferCheckpoint(id, fenced.ship()).toCompletableFuture(); }
            catch (RuntimeException failed) {
                pending.failed = true;
                return refused(id, fenced, Fault.UNREADABLE);
            }
        }
        if (pending.write.isCompletedExceptionally()) { return refused(id, fenced, Fault.UNREADABLE); }
        if (!pending.write.isDone()) { return waiting(id, fenced); }
        return new Capture(id, fenced, Progress.READY, Optional.of(pending.checkpoint), Fault.NONE);
    }

    @Override public boolean releaseReady(Id id, ShipHandle fenced) {
        requireOwner();
        if (pending == null) { return true; }
        VsShipRecord record = records.apply(fenced.ship());
        return pending.id.equals(id) && pending.handle.equals(fenced) && record != null && !record.transferOwned()
                && pending.barrier.future.isDone() && (pending.write == null || pending.write.future.isDone());
    }

    @Override public void release(Id id, ShipHandle fenced) {
        requireOwner();
        if (pending == null) { return; }
        if (!releaseReady(id, fenced)) {
            throw new IllegalStateException("identity checkpoint release requires resolved lifecycle ownership");
        }
        persistence.releaseTransferFence(id, fenced.ship());
        pending = null;
    }

    @Override public Fault validateRetained(Checkpoint checkpoint, ShipHandle scope, String adapterBinding) {
        Objects.requireNonNull(checkpoint, "checkpoint"); Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(adapterBinding, "adapterBinding");
        if (checkpoint.payload().size() > MAX_IDENTITY_BYTES) { return Fault.CAPACITY; }
        if (scope.ship().reserved() || !checkpoint.participant().equals("identity") || checkpoint.generation() <= 0
                || checkpoint.generation() > scope.epoch().value() || !checkpoint.provenance().equals(adapterBinding)) {
            return Fault.CONFLICT;
        }
        byte[] bytes = checkpoint.payload().copy();
        if (bytes.length < SINGLE_IDENTITY_HEADER_BYTES || ByteBuffer.wrap(bytes).getInt(28) != 1) {
            return Fault.CONFLICT;
        }
        try {
            // This codec is stateless; only the supplied immutable scope and owned bytes are read on the worker.
            var scoped = codec.decode(bytes);
            var identity = scoped.ships().get(0);
            return identity.key().equals(scope.ship()) && adapterBinding.equals("vs-2.4.11/" + identity.engineId())
                    && Arrays.equals(bytes, codec.encode(scoped)) ? Fault.NONE : Fault.CONFLICT;
        } catch (UnsupportedSchemaVersionException newer) {
            return Fault.UNSUPPORTED_SCHEMA;
        } catch (RuntimeException malformed) {
            return Fault.CONFLICT;
        }
    }

    private static boolean valid(VsShipRecord record, Checkpoint checkpoint, ShipIdentitySnapshot scoped) {
        return checkpoint.participant().equals("identity") && checkpoint.generation() > 0
                && checkpoint.generation() <= record.handle().epoch().value()
                && checkpoint.provenance().equals("vs-2.4.11/" + record.engineId()) && scoped.ships().size() == 1
                && scoped.ships().get(0).key().equals(record.key())
                && scoped.ships().get(0).engineId() == record.engineId();
    }

    private static Capture refused(Id id, ShipHandle handle, Fault fault) {
        return new Capture(id, handle, Progress.REFUSED, Optional.empty(), fault);
    }

    private static Capture waiting(Id id, ShipHandle handle) {
        return new Capture(id, handle, Progress.PENDING, Optional.empty(), Fault.NONE);
    }

    private void requireOwner() {
        if (Thread.currentThread() != owner) {
            throw new IllegalStateException("identity capture requires game thread");
        }
    }

    private static final class Pending {
        final Id id;
        final ShipHandle handle;
        final Checkpoint checkpoint;
        final CompletableFuture<Void> barrier;
        CompletableFuture<Void> write;
        boolean failed;
        Pending(Id id, ShipHandle handle, Checkpoint checkpoint, CompletableFuture<Void> barrier) {
            this.id = id; this.handle = handle; this.checkpoint = checkpoint; this.barrier = barrier;
        }
    }
}
