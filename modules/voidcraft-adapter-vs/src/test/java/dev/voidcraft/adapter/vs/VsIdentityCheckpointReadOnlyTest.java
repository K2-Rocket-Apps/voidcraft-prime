package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.domain.ship.ShipCheckpointPort;
import dev.voidcraft.model.planet.PlanetTransfer.Bytes;
import dev.voidcraft.model.planet.PlanetTransfer.Checkpoint;
import dev.voidcraft.model.planet.PlanetTransfer.Fault;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.persistence.identity.PlanetIdentityPersistence;
import dev.voidcraft.persistence.identity.ShipIdentityCodec;
import dev.voidcraft.persistence.identity.ShipIdentityRecord;
import dev.voidcraft.persistence.identity.ShipIdentitySnapshot;
import dev.voidcraft.persistence.identity.ShipIdentityStore;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.zip.CRC32;
import org.junit.jupiter.api.Test;

class VsIdentityCheckpointReadOnlyTest {
    private static final ShipHandle HANDLE = new ShipHandle(new ShipKey(39), new ShipEpoch(3));
    private static final String BINDING = "vs-2.4.11/700";

    @Test
    void workerValidatesRetainedBytesWithoutOpeningStorageOrConsultingLiveIdentity() {
        ShipCheckpointPort port = isolatedPort();
        assertEquals(Fault.NONE, CompletableFuture.supplyAsync(
                () -> port.validateRetained(checkpoint(2, encoded(39, 700)), HANDLE, BINDING)).join());
    }

    @Test
    void scopeLimitsAndChecksumValidTrailingBytesAreRefusedReadOnly() {
        var port = isolatedPort();
        byte[] suffix = Arrays.copyOf(encoded(39, 700), encoded(39, 700).length + 1);
        checksum(suffix);
        for (Checkpoint invalid : List.of(checkpoint(4, encoded(39, 700)), checkpoint(2, encoded(40, 700)),
                checkpoint(2, encoded(39, 701)), checkpoint(2, suffix), checkpoint(2, new byte[] {1}),
                new Checkpoint("power", 2, BINDING, new Bytes(encoded(39, 700))),
                new Checkpoint("identity", 2, "vs-2.4.11/701", new Bytes(encoded(39, 700))))) {
            assertEquals(Fault.CONFLICT, CompletableFuture.supplyAsync(
                    () -> port.validateRetained(invalid, HANDLE, BINDING)).join());
        }
        assertEquals(Fault.CAPACITY,
                port.validateRetained(checkpoint(2, new byte[4097]), HANDLE, BINDING));
        assertEquals(Fault.CONFLICT, port.validateRetained(checkpoint(2, encoded(39, 700)), HANDLE, "unknown"));
    }

    @Test
    void unsupportedSchemaIsDistinguishedFromMalformedRetainedData() {
        var bytes = encoded(39, 700);
        ByteBuffer.wrap(bytes).putInt(8, 2); checksum(bytes);
        assertEquals(Fault.UNSUPPORTED_SCHEMA,
                isolatedPort().validateRetained(checkpoint(2, bytes), HANDLE, BINDING));
    }

    private static Checkpoint checkpoint(long generation, byte[] bytes) {
        return new Checkpoint("identity", generation, BINDING, new Bytes(bytes));
    }
    private static byte[] encoded(long key, long engineId) {
        return new ShipIdentityCodec().encode(new ShipIdentitySnapshot(List.of(
                new ShipIdentityRecord(new ShipKey(key), engineId, new DimensionKey("voidcraft", "space"))), 50, 0));
    }
    private static void checksum(byte[] bytes) {
        var crc = new CRC32(); crc.update(bytes, 8, bytes.length - 8);
        ByteBuffer.wrap(bytes).putLong(crc.getValue());
    }
    private static ShipCheckpointPort isolatedPort() {
        var store = new ShipIdentityStore() {
            public ShipIdentitySnapshot load() { throw new AssertionError("read-only validation opened storage"); }
            public void save(ShipIdentitySnapshot state) { throw new AssertionError("read-only validation wrote"); }
        };
        return new VsIdentityCheckpoint(key -> { throw new AssertionError("worker consulted live identity"); },
                () -> { throw new AssertionError("worker consulted live mint"); },
                new PlanetIdentityPersistence(store, work -> {
                    throw new AssertionError("validation queued a write");
                }));
    }
}
