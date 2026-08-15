package dev.voidcraft.persistence.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.power.ReactorPersistState;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.power.ReactorState;
import dev.voidcraft.model.ship.ShipKey;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Issue #17: reactor stocks, breaker stress, and unprotected counters round-trip through the
 * {@code VCRT} frame; corrupt, truncated, foreign, and newer bytes are refused with the file
 * left in place.
 */
class ReactorPersistenceTest {

    private static final ShipKey SHIP = new ShipKey(42L);

    private final ReactorFrameCodec codec = new ReactorFrameCodec();

    @TempDir
    Path directory;

    @Test
    @DisplayName("a hot, tripped, scrammed ship round-trips exactly")
    void roundTripPreservesEveryStock() {
        ReactorPersistState state = hotState();
        FileReactorStore store = new FileReactorStore(directory, codec);
        store.save(state);
        assertEquals(state, store.load(SHIP).orElseThrow());
        assertEquals(1, store.loadAll().size());
        store.delete(SHIP);
        assertTrue(store.load(SHIP).isEmpty());
    }

    @Test
    @DisplayName("a corrupt checksum is refused and the file is left in place")
    void corruptChecksumIsRefused() throws IOException {
        FileReactorStore store = new FileReactorStore(directory, codec);
        store.save(hotState());
        Path file = directory.resolve("ship-" + SHIP.value() + ".dat");
        byte[] bytes = Files.readAllBytes(file);
        bytes[bytes.length - 1] ^= 0x2A;
        Files.write(file, bytes);

        assertThrows(CorruptPowerDataException.class, store::loadAll);
        assertTrue(Files.exists(file), "a refused file must be left in place");
    }

    @Test
    @DisplayName("truncated bytes are refused")
    void truncatedBytesAreRefused() {
        byte[] encoded = codec.encode(hotState());
        assertThrows(CorruptPowerDataException.class,
                () -> codec.decode(Arrays.copyOf(encoded, encoded.length - 3)));
        assertThrows(CorruptPowerDataException.class,
                () -> codec.decode(new byte[4]));
    }

    @Test
    @DisplayName("a newer frame schema is refused as unsupported, not corrupt")
    void newerSchemaIsRefused() {
        byte[] encoded = codec.encode(hotState());
        byte[] payload = Arrays.copyOfRange(encoded, Long.BYTES, encoded.length);
        payload[3] = 99;
        java.util.zip.CRC32 checksum = new java.util.zip.CRC32();
        checksum.update(payload);
        byte[] reframed = new byte[encoded.length];
        java.nio.ByteBuffer.wrap(reframed).putLong(checksum.getValue()).put(payload);

        assertThrows(UnsupportedPowerSchemaException.class, () -> codec.decode(reframed));
    }

    @Test
    @DisplayName("foreign magic inside a valid frame is refused as corrupt")
    void foreignMagicIsRefused() {
        byte[] body = "NOPE-not-reactor-data".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        java.io.DataOutputStream data = new java.io.DataOutputStream(out);
        try {
            java.io.ByteArrayOutputStream payloadOut = new java.io.ByteArrayOutputStream();
            java.io.DataOutputStream payload = new java.io.DataOutputStream(payloadOut);
            payload.writeInt(1);
            payload.write(body);
            java.util.zip.CRC32 checksum = new java.util.zip.CRC32();
            checksum.update(payloadOut.toByteArray());
            data.writeLong(checksum.getValue());
            data.write(payloadOut.toByteArray());
        } catch (IOException impossible) {
            throw new AssertionError(impossible);
        }
        assertThrows(CorruptPowerDataException.class, () -> codec.decode(out.toByteArray()));
    }

    private static ReactorPersistState hotState() {
        return new ReactorPersistState(
                SHIP,
                Map.of(
                        new PowerNodeId(1L), new ReactorState(
                                ReactorMode.SCRAMMED, 0, ReactorState.TARGET_AUTO,
                                870, 340, 700, 6, 0),
                        new PowerNodeId(2L), new ReactorState(
                                ReactorMode.RESTARTING, 0, 128, 12, 990, 0, 0, 37)),
                Map.of(new PowerNodeId(9L), 833),
                Map.of(4L, 2));
    }
}
