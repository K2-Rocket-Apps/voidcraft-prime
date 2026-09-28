package dev.voidcraft.persistence.component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.fixture.ProbeExtension;
import dev.voidcraft.domain.component.fixture.ProbeTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ComponentCodecTest {

    private static final ShipKey SHIP = new ShipKey(1L);

    private static ComponentCodec codec() {
        return new ComponentCodec(ProbeTypes.catalog());
    }

    private static ComponentRecord probe() {
        ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog());
        return registry.register(
                SHIP,
                ProbeTypes.PROBE,
                new ComponentPlacement(new BlockCell(4, 8, 4), new ModelVector(1, 0, 0)),
                new ComponentHealth(10, 10),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new ProbeExtension(42)),
                ComponentCause.FIXTURE,
                new TickStamp(7L)).orElseThrow();
    }

    @Test
    @DisplayName("a ship snapshot with a probe and a marker round-trips through bytes exactly")
    void roundTripsPopulated() {
        ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog());
        ComponentRecord probe = probeFrom(registry);
        ComponentRecord marker = registry.register(
                SHIP,
                ProbeTypes.MARKER,
                new ComponentPlacement(new BlockCell(1, 0, 0), new ModelVector(0, 0, 1)),
                new ComponentHealth(3, 5),
                ComponentOperatingState.DEGRADED,
                Optional.empty(),
                ComponentCause.EXPLICIT_MUTATION,
                new TickStamp(3L)).orElseThrow();
        ComponentCodec codec = codec();
        ComponentShipSnapshot original = new ComponentShipSnapshot(SHIP, List.of(probe, marker));
        assertEquals(original, codec.decodeShip(codec.encodeShip(original)));
    }

    @Test
    @DisplayName("the encoded size of one probe is small and stable")
    void encodedSizeOfOneProbeIsMeasuredAndStable() {
        ComponentCodec codec = codec();
        byte[] bytes = codec.encodeShip(new ComponentShipSnapshot(SHIP, List.of(probe())));
        // 130 at version 2; version 3 (Issue #271) adds exactly one class byte per record.
        assertEquals(131, bytes.length);
    }

    @Test
    @DisplayName("150 probes stay well under the patrol compact-state budget of 96 KiB")
    void patrolComponentSetFitsCompactBudget() {
        ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog());
        for (int i = 0; i < 150; i++) {
            registry.register(
                    SHIP,
                    ProbeTypes.PROBE,
                    new ComponentPlacement(new BlockCell(i, 0, 0), new ModelVector(1, 0, 0)),
                    new ComponentHealth(10, 10),
                    ComponentOperatingState.OPERATIONAL,
                    Optional.of(new ProbeExtension(i)),
                    ComponentCause.FIXTURE,
                    new TickStamp(0L)).orElseThrow();
        }
        int size = codec().encodeShip(new ComponentShipSnapshot(SHIP, registry.recordsOf(SHIP))).length;
        // 15,924 at version 2; version 3 (Issue #271) adds one class byte to each of the 150.
        assertEquals(16_074, size);
        assertTrue(size < 96 * 1024);
    }

    @Test
    @DisplayName("a catalog snapshot is 20 bytes")
    void catalogSizeIsStable() {
        assertEquals(20, codec().encodeCatalog(new ComponentCatalogSnapshot(1L)).length);
    }

    @Test
    @DisplayName("a flipped byte fails the checksum rather than decoding wrongly")
    void corruptedByteIsRejected() {
        ComponentCodec codec = codec();
        byte[] bytes = codec.encodeShip(new ComponentShipSnapshot(SHIP, List.of(probe())));
        byte[] corrupted = Arrays.copyOf(bytes, bytes.length);
        corrupted[corrupted.length / 2] ^= 0xFF;
        assertThrows(CorruptComponentDataException.class, () -> codec.decodeShip(corrupted));
    }

    @Test
    @DisplayName("a newer schema version is refused")
    void newerSchemaIsRefused() {
        byte[] framed = ComponentCodec.frame(99, new byte[] {1, 2, 3, 4});
        assertThrows(UnsupportedComponentSchemaException.class, () -> codec().decodeShip(framed));
    }

    @Test
    @DisplayName("a synthetic older version is migrated forward and then decoded")
    void syntheticMigrationIsWalked() {
        ComponentShipSnapshot original = new ComponentShipSnapshot(SHIP, List.of(probe()));
        ComponentCodec production = codec();
        byte[] v1Body = production.encodeShipBodyV1ForTest(original);
        ComponentSchemaMigration migration = new ComponentSchemaMigration() {
            @Override
            public int fromVersion() {
                return 0;
            }

            @Override
            public byte[] migrate(byte[] body) {
                return v1Body;
            }
        };
        ComponentCodec migrating = new ComponentCodec(ProbeTypes.catalog(), List.of(migration));
        byte[] v0 = ComponentCodec.frame(0, new byte[] {0});
        ComponentShipSnapshot decoded = migrating.decodeShip(v0);
        assertEquals(original.records().get(0).key(), decoded.records().get(0).key());
        assertEquals(dev.voidcraft.model.component.ComponentOrigin.EXPLICIT,
                decoded.records().get(0).origin());
    }

    @Test
    @DisplayName("bytes for an unknown type are refused rather than stored as a blob")
    void unknownTypeIsRefused() {
        ComponentCodec emptyCatalog = new ComponentCodec(new ComponentTypeCatalog());
        byte[] bytes = codec().encodeShip(new ComponentShipSnapshot(SHIP, List.of(probe())));
        assertThrows(CorruptComponentDataException.class, () -> emptyCatalog.decodeShip(bytes));
    }

    @Test
    @DisplayName("inoperative and destroyed records round-trip, including a reserved rehydrate cause")
    void inoperativeAndDestroyedRoundTrip() {
        ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog());
        ComponentRecord inoperative = registry.register(
                SHIP,
                ProbeTypes.MARKER,
                new ComponentPlacement(new BlockCell(0, 0, 0), new ModelVector(1, 0, 0)),
                new ComponentHealth(10, 10),
                ComponentOperatingState.INOPERATIVE,
                Optional.empty(),
                ComponentCause.EXPLICIT_MUTATION,
                new TickStamp(1L)).orElseThrow();
        ComponentRecord destroyed = registry.register(
                SHIP,
                ProbeTypes.MARKER,
                new ComponentPlacement(new BlockCell(1, 0, 0), new ModelVector(0, 1, 0)),
                new ComponentHealth(0, 10),
                ComponentOperatingState.DESTROYED,
                Optional.empty(),
                ComponentCause.PERSISTENCE_REHYDRATE,
                new TickStamp(2L)).orElseThrow();
        ComponentShipSnapshot original = new ComponentShipSnapshot(SHIP, List.of(inoperative, destroyed));
        assertEquals(original, codec().decodeShip(codec().encodeShip(original)));
    }

    @Test
    @DisplayName("truncated data is rejected rather than parsed as a smaller, wrong snapshot")
    void truncatedDataIsRejected() {
        byte[] bytes = codec().encodeShip(new ComponentShipSnapshot(SHIP, List.of(probe())));
        byte[] truncated = Arrays.copyOf(bytes, bytes.length - 5);
        assertThrows(CorruptComponentDataException.class, () -> codec().decodeShip(truncated));
        assertThrows(CorruptComponentDataException.class, () -> codec().decodeShip(new byte[0]));
    }

    @Test
    @DisplayName("a component count that cannot fit is rejected before allocating")
    void implausibleComponentCountIsRejected() {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(body)) {
            out.writeLong(1L);
            out.writeInt(Integer.MAX_VALUE);
        } catch (IOException e) {
            throw new AssertionError("writing to a ByteArrayOutputStream cannot fail", e);
        }
        byte[] data = ComponentCodec.frame(ComponentCodec.CURRENT_VERSION, body.toByteArray());
        assertThrows(CorruptComponentDataException.class, () -> codec().decodeShip(data));
    }

    @Test
    @DisplayName("a zero ship key in a checksummed body is corrupt data, not an IAE")
    void zeroShipKeyIsCorrupt() {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(body)) {
            out.writeLong(0L);
            out.writeInt(0);
        } catch (IOException e) {
            throw new AssertionError("writing to a ByteArrayOutputStream cannot fail", e);
        }
        byte[] data = ComponentCodec.frame(ComponentCodec.CURRENT_VERSION, body.toByteArray());
        assertThrows(CorruptComponentDataException.class, () -> codec().decodeShip(data));
    }

    @Test
    @DisplayName("an extension length that exceeds the remaining body is rejected before allocating")
    void hostileExtensionLengthIsRejected() {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(body)) {
            out.writeLong(1L);
            out.writeInt(1);
            out.writeLong(1L);
            out.writeLong(1L);
            out.writeUTF("voidcraft");
            out.writeUTF("test/probe");
            out.writeInt(0);
            out.writeInt(0);
            out.writeInt(0);
            out.writeDouble(1.0);
            out.writeDouble(0.0);
            out.writeDouble(0.0);
            out.writeInt(10);
            out.writeInt(10);
            out.writeByte(0);
            out.writeLong(0L);
            out.writeByte(2);
            out.writeInt(1);
            out.writeInt(Integer.MAX_VALUE);
        } catch (IOException e) {
            throw new AssertionError("writing to a ByteArrayOutputStream cannot fail", e);
        }
        byte[] data = ComponentCodec.frame(ComponentCodec.CURRENT_VERSION, body.toByteArray());
        assertThrows(CorruptComponentDataException.class, () -> codec().decodeShip(data));
    }

    @Test
    @DisplayName("duplicate keys in a checksummed body are corrupt data")
    void duplicateKeysAreCorrupt() {
        ComponentRecord record = probe();
        byte[] one = codec().encodeShipBodyForTest(new ComponentShipSnapshot(SHIP, List.of(record)));
        ByteArrayOutputStream spliced = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(spliced)) {
            out.writeLong(SHIP.value());
            out.writeInt(2);
            out.write(one, Long.BYTES + Integer.BYTES, one.length - Long.BYTES - Integer.BYTES);
            out.write(one, Long.BYTES + Integer.BYTES, one.length - Long.BYTES - Integer.BYTES);
        } catch (IOException e) {
            throw new AssertionError("writing to a ByteArrayOutputStream cannot fail", e);
        }
        byte[] data = ComponentCodec.frame(ComponentCodec.CURRENT_VERSION, spliced.toByteArray());
        assertThrows(CorruptComponentDataException.class, () -> codec().decodeShip(data));
    }

    private static ComponentRecord probeFrom(ComponentRegistry registry) {
        return registry.register(
                SHIP,
                ProbeTypes.PROBE,
                new ComponentPlacement(new BlockCell(4, 8, 4), new ModelVector(1, 0, 0)),
                new ComponentHealth(10, 10),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new ProbeExtension(42)),
                ComponentCause.FIXTURE,
                new TickStamp(7L)).orElseThrow();
    }
}
