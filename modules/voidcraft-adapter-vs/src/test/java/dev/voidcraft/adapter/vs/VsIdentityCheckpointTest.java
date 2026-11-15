package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.planet.PlanetTransferPorts.Progress;
import dev.voidcraft.model.planet.PlanetTransfer.Bytes;
import dev.voidcraft.model.planet.PlanetTransfer.Checkpoint;
import dev.voidcraft.model.planet.PlanetTransfer.Fault;
import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.persistence.identity.PlanetIdentityPersistence;
import dev.voidcraft.persistence.identity.ShipIdentityCodec;
import dev.voidcraft.persistence.identity.ShipIdentityRecord;
import dev.voidcraft.persistence.identity.ShipIdentitySnapshot;
import dev.voidcraft.persistence.identity.ShipIdentityStore;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.zip.CRC32;
import org.junit.jupiter.api.Test;

class VsIdentityCheckpointTest {
    private static final Id ID = new Id(new UUID(39, 6), 1);
    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");

    @Test
    void captureRequiresThisOperationsActualLifecycleFenceBeforeQueuingAnything() {
        var rig = new Rig();
        assertEquals(Progress.REFUSED, rig.capture(Optional.empty()).progress());
        assertTrue(rig.jobs.isEmpty());
        rig.fence();
        assertEquals(Progress.REFUSED,
                rig.port.capture(new Id(ID.journal(), 2), rig.record.handle(), Optional.empty()).progress());
        assertTrue(rig.jobs.isEmpty());
    }

    @Test
    void immutableCaptureWaitsForBothWriterStepsAndNeverRecapturesOnPolling() {
        var rig = new Rig();
        rig.fence();
        assertEquals(Progress.PENDING, rig.capture(Optional.empty()).progress());
        assertEquals(Progress.PENDING, rig.capture(Optional.empty()).progress());
        assertEquals(1, rig.jobs.size());
        rig.jobs.remove().run();
        assertEquals(Progress.PENDING, rig.capture(Optional.empty()).progress());
        rig.jobs.remove().run();
        var ready = rig.capture(Optional.empty());
        assertEquals(Progress.READY, ready.progress());
        Checkpoint checkpoint = ready.checkpoint().orElseThrow();
        assertEquals("identity", checkpoint.participant());
        assertEquals("vs-2.4.11/700", checkpoint.provenance());
        assertEquals(rig.record.handle().epoch().value(), checkpoint.generation());
        var snapshot = new ShipIdentityCodec().decode(checkpoint.payload().copy());
        assertEquals(List.of(new ShipIdentityRecord(rig.record.key(), 700, SPACE)), snapshot.ships());
        assertEquals(40, snapshot.nextKeyValue());
        rig.nextKey = 70;
        assertEquals(checkpoint, rig.capture(Optional.empty()).checkpoint().orElseThrow());
        assertEquals(checkpoint, rig.capture(Optional.of(checkpoint)).checkpoint().orElseThrow());
        assertTrue(rig.jobs.isEmpty());
    }

    @Test
    void recoveryRetainsOriginalPayloadAndGenerationInsteadOfInventingANewCheckpoint() {
        var rig = new Rig();
        var original = new ShipIdentitySnapshot(List.of(new ShipIdentityRecord(rig.record.key(), 700, SPACE)), 40, 0);
        var retained = new Checkpoint("identity", 3, "vs-2.4.11/700",
                new Bytes(new ShipIdentityCodec().encode(original)));
        rig.record.fenceTransfer(ID, rig.record.handle(), new ShipEpoch(9), new TickStamp(3));
        rig.nextKey = 70;
        assertEquals(Progress.PENDING, rig.capture(Optional.of(retained)).progress());
        rig.jobs.remove().run();
        rig.capture(Optional.of(retained));
        rig.jobs.remove().run();
        assertEquals(retained, rig.capture(Optional.of(retained)).checkpoint().orElseThrow());
        assertEquals(70, rig.stored.nextKeyValue()); // Retained payload must not rewind the live identity mint floor.
        var conflicting = new Checkpoint("identity", 3, "vs-2.4.11/999", retained.payload());
        assertEquals(Fault.CONFLICT, rig.capture(Optional.of(conflicting)).fault());
        assertEquals(retained, rig.capture(Optional.of(retained)).checkpoint().orElseThrow());
    }

    @Test
    void failedWriteDoesNotAuthorizeReleaseOrReturnAUsableCheckpoint() {
        var rig = new Rig();
        rig.fence();
        rig.capture(Optional.empty());
        rig.jobs.remove().run();
        rig.fail = true;
        rig.capture(Optional.empty());
        rig.jobs.remove().run();
        var result = rig.capture(Optional.empty());
        assertEquals(Progress.REFUSED, result.progress());
        assertTrue(result.checkpoint().isEmpty());
        var fenced = rig.record.handle();
        assertThrows(IllegalStateException.class, () -> rig.port.release(ID, fenced));
        rig.record.resumeTransfer(ID, fenced, SPACE, true, new TickStamp(4));
        rig.port.release(ID, fenced);
        assertTrue(rig.jobs.isEmpty());
    }

    @Test
    void retainedIdentityMustHaveExactBytesRatherThanAnIgnoredChecksumValidSuffix() {
        var rig = new Rig();
        rig.fence();
        byte[] clean = new ShipIdentityCodec().encode(new ShipIdentitySnapshot(
                List.of(new ShipIdentityRecord(rig.record.key(), 700, SPACE)), 40, 0));
        byte[] suffixed = Arrays.copyOf(clean, clean.length + 1);
        suffixed[suffixed.length - 1] = 7;
        checksum(suffixed);
        var retained = new Checkpoint("identity", 2, "vs-2.4.11/700", new Bytes(suffixed));
        assertEquals(Fault.CONFLICT, rig.capture(Optional.of(retained)).fault());
        assertTrue(rig.jobs.isEmpty(), "malformed retained identity never owns a writer");
        assertEquals(ShipIdentitySnapshot.EMPTY, rig.stored);
    }

    @Test
    void oversizedRetainedIdentityIsRefusedBeforeDecodingOrClaimingTheWriter() {
        var rig = new Rig();
        rig.fence();
        byte[] clean = new ShipIdentityCodec().encode(new ShipIdentitySnapshot(
                List.of(new ShipIdentityRecord(rig.record.key(), 700, SPACE)), 40, 0));
        byte[] oversized = Arrays.copyOf(clean, 4097);
        checksum(oversized);
        var retained = new Checkpoint("identity", 2, "vs-2.4.11/700", new Bytes(oversized));
        assertEquals(Fault.CAPACITY, rig.capture(Optional.of(retained)).fault());
        assertTrue(rig.jobs.isEmpty());
    }

    @Test
    void overlongLiveDimensionIsRefusedBeforeTheUtfEncoderCanThrowAnError() {
        var rig = new Rig(new DimensionKey("voidcraft", "a".repeat(100_000)));
        rig.fence();
        assertEquals(Fault.CAPACITY, rig.capture(Optional.empty()).fault());
        assertTrue(rig.jobs.isEmpty());
    }

    private static void checksum(byte[] bytes) {
        var crc = new CRC32();
        crc.update(bytes, 8, bytes.length - 8);
        ByteBuffer.wrap(bytes).putLong(crc.getValue());
    }

    private static final class Rig implements ShipIdentityStore {
        final ArrayDeque<Runnable> jobs = new ArrayDeque<>();
        final VsShipRecord record;
        final PlanetIdentityPersistence persistence = new PlanetIdentityPersistence(this, jobs::add);
        final VsIdentityCheckpoint port;
        long nextKey = 40;
        boolean fail;
        ShipIdentitySnapshot stored = ShipIdentitySnapshot.EMPTY;

        Rig() { this(SPACE); }
        Rig(DimensionKey dimension) {
            record = new VsShipRecord(new ShipKey(39), 700, dimension, 8, new TickStamp(0));
            port = new VsIdentityCheckpoint(
                    key -> record.key().equals(key) ? record : null, () -> this.nextKey, persistence);
            record.transitionTo(ShipLifecycleState.DISCOVERED,
                    LifecycleReason.APPEARED_IN_LOADED_SET, new TickStamp(1));
        }
        void fence() { record.fenceTransfer(ID, record.handle(), ShipEpoch.INITIAL, new TickStamp(2)); }
        dev.voidcraft.domain.ship.ShipCheckpointPort.Capture capture(Optional<Checkpoint> retained) {
            return port.capture(ID, record.handle(), retained);
        }
        @Override public ShipIdentitySnapshot load() { return stored; }
        @Override public void save(ShipIdentitySnapshot state) {
            if (fail) { throw new IllegalStateException("disk unavailable"); }
            stored = state;
        }
    }
}
