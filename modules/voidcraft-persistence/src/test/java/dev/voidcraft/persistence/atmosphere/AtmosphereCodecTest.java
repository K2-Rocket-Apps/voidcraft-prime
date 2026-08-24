package dev.voidcraft.persistence.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.atmosphere.AtmosphereShipSnapshot;
import dev.voidcraft.model.atmosphere.CompartmentAtmosphere;
import dev.voidcraft.model.atmosphere.CompartmentGasRecord;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.zip.CRC32;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AtmosphereCodecTest {

    private static final ShipKey SHIP = new ShipKey(28L);

    @Test
    @DisplayName("breach cells round-trip, negative coordinates included")
    void roundTrip() {
        AtmosphereShipSnapshot snapshot = AtmosphereShipSnapshot.ofBreaches(
                SHIP,
                List.of(
                        new BlockCell(0, 0, 0),
                        new BlockCell(-7, 12, -300),
                        new BlockCell(Integer.MIN_VALUE, Integer.MAX_VALUE, 5)));
        AtmosphereCodec codec = new AtmosphereCodec();

        AtmosphereShipSnapshot decoded = codec.decode(codec.encode(snapshot));

        assertEquals(snapshot, decoded);
    }

    @Test
    @DisplayName("an empty snapshot round-trips as empty")
    void emptyRoundTrip() {
        AtmosphereCodec codec = new AtmosphereCodec();
        AtmosphereShipSnapshot decoded =
                codec.decode(codec.encode(AtmosphereShipSnapshot.empty(SHIP)));
        assertTrue(decoded.isEmpty());
        assertEquals(SHIP, decoded.ship());
    }

    @Test
    @DisplayName("a flipped byte is refused as corrupt rather than decoded as different cells")
    void checksumCatchesCorruption() {
        AtmosphereCodec codec = new AtmosphereCodec();
        byte[] bytes = codec.encode(
                AtmosphereShipSnapshot.ofBreaches(SHIP, List.of(new BlockCell(3, 4, 5))));
        bytes[bytes.length - 1] ^= 0x7F;

        assertThrows(CorruptAtmosphereDataException.class, () -> codec.decode(bytes));
    }

    @Test
    @DisplayName("a truncated file is refused as corrupt")
    void truncationIsCorrupt() {
        AtmosphereCodec codec = new AtmosphereCodec();
        byte[] bytes = codec.encode(
                AtmosphereShipSnapshot.ofBreaches(SHIP, List.of(new BlockCell(3, 4, 5))));
        byte[] cut = new byte[bytes.length - 4];
        System.arraycopy(bytes, 0, cut, 0, cut.length);

        assertThrows(CorruptAtmosphereDataException.class, () -> codec.decode(cut));
        assertThrows(CorruptAtmosphereDataException.class, () -> codec.decode(new byte[3]));
    }

    @Test
    @DisplayName("ADR-0034 D6: breaches and gas round-trip together at schema 2")
    void gasRoundTrips() {
        AtmosphereShipSnapshot snapshot = new AtmosphereShipSnapshot(
                SHIP,
                List.of(new BlockCell(3, 4, 5)),
                List.of(
                        new CompartmentGasRecord(
                                new BlockCell(-1, -2, -3), 8,
                                new CompartmentAtmosphere(1.25, 4.75)),
                        new CompartmentGasRecord(
                                new BlockCell(9, 9, 9), 1_000, CompartmentAtmosphere.VACUUM)));
        AtmosphereCodec codec = new AtmosphereCodec();

        assertEquals(snapshot, codec.decode(codec.encode(snapshot)));
    }

    @Test
    @DisplayName("a schema-1 file loads its breaches and no gas, which is what it actually said")
    void schemaOneMigratesToNoGas() {
        byte[] legacy = frame(1, body(SHIP, List.of(new BlockCell(1, 2, 3))));

        AtmosphereShipSnapshot decoded = new AtmosphereCodec().decode(legacy);

        assertEquals(List.of(new BlockCell(1, 2, 3)), decoded.breaches());
        assertTrue(decoded.gas().isEmpty(),
                "a file written before gas existed claims no gas, and must not invent any");
        assertEquals(SHIP, decoded.ship());
    }

    @Test
    @DisplayName("a schema-1 file re-saves at the current schema rather than staying behind")
    void schemaOneUpgradesOnSave() {
        AtmosphereCodec codec = new AtmosphereCodec();
        AtmosphereShipSnapshot migrated = codec.decode(
                frame(1, body(SHIP, List.of(new BlockCell(1, 2, 3)))));

        AtmosphereShipSnapshot reloaded = codec.decode(codec.encode(migrated));

        assertEquals(migrated, reloaded);
    }

    @Test
    @DisplayName("an implausible gas record count is refused before it allocates")
    void implausibleGasCountIsRefused() {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(body)) {
            out.write(body(SHIP, List.of()));
            out.writeInt(AtmosphereCodec.MAX_COMPARTMENTS + 1);
        } catch (IOException impossible) {
            throw new AssertionError(impossible);
        }
        byte[] framed = frame(AtmosphereCodec.CURRENT_VERSION, body.toByteArray());

        assertThrows(
                CorruptAtmosphereDataException.class, () -> new AtmosphereCodec().decode(framed));
    }

    @Test
    @DisplayName("NaN, infinite, negative, and zero-volume gas records are refused as corrupt")
    void malformedGasValuesAreRefused() {
        AtmosphereCodec codec = new AtmosphereCodec();
        for (byte[] malformed : List.of(
                bodyRawGas(SHIP, 8, Double.NaN, 1.0),
                bodyRawGas(SHIP, 8, Double.POSITIVE_INFINITY, 1.0),
                bodyRawGas(SHIP, 8, -1.0, 1.0),
                bodyRawGas(SHIP, 8, 1.0, -1.0),
                bodyRawGas(SHIP, 0, 1.0, 1.0),
                bodyRawGas(SHIP, -4, 1.0, 1.0))) {
            byte[] framed = frame(AtmosphereCodec.CURRENT_VERSION, malformed);
            assertThrows(
                    CorruptAtmosphereDataException.class,
                    () -> codec.decode(framed),
                    "a gas record no in-memory value could hold must not decode");
        }
    }

    @Test
    @DisplayName("a snapshot with more compartments than the schema reads is refused on the way out")
    void oversizedGasIsRefusedOnEncode() {
        List<CompartmentGasRecord> tooMany = new java.util.ArrayList<>();
        for (int i = 0; i <= AtmosphereCodec.MAX_COMPARTMENTS; i++) {
            tooMany.add(new CompartmentGasRecord(
                    new BlockCell(i, 0, 0), 1, CompartmentAtmosphere.VACUUM));
        }
        AtmosphereShipSnapshot snapshot =
                new AtmosphereShipSnapshot(SHIP, List.of(), tooMany);

        assertThrows(
                IllegalArgumentException.class, () -> new AtmosphereCodec().encode(snapshot),
                "writing a file this same build would then refuse to read is the worse failure");
    }

    @Test
    @DisplayName("a schema this build does not know is named, not guessed at")
    void unknownSchemaIsRefusedByName() {
        byte[] framed = frame(AtmosphereCodec.CURRENT_VERSION + 1, body(SHIP, List.of()));
        UnsupportedAtmosphereSchemaException refused = assertThrows(
                UnsupportedAtmosphereSchemaException.class,
                () -> new AtmosphereCodec().decode(framed));
        assertTrue(refused.getMessage().contains(
                String.valueOf(AtmosphereCodec.CURRENT_VERSION + 1)));

        byte[] older = frame(0, body(SHIP, List.of()));
        assertThrows(
                UnsupportedAtmosphereSchemaException.class,
                () -> new AtmosphereCodec().decode(older));
    }

    @Test
    @DisplayName("an implausible cell count is refused before it allocates")
    void implausibleCountIsRefused() {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(body)) {
            out.writeLong(SHIP.value());
            out.writeInt(AtmosphereCodec.MAX_CELLS + 1);
        } catch (IOException impossible) {
            throw new AssertionError(impossible);
        }
        byte[] framed = frame(AtmosphereCodec.CURRENT_VERSION, body.toByteArray());

        assertThrows(
                CorruptAtmosphereDataException.class, () -> new AtmosphereCodec().decode(framed));
    }

    @Test
    @DisplayName("trailing bytes are refused rather than ignored")
    void trailingBytesAreRefused() {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(body)) {
            out.writeLong(SHIP.value());
            out.writeInt(0);
            out.writeInt(0xDEAD);
        } catch (IOException impossible) {
            throw new AssertionError(impossible);
        }
        byte[] framed = frame(AtmosphereCodec.CURRENT_VERSION, body.toByteArray());

        assertThrows(
                CorruptAtmosphereDataException.class, () -> new AtmosphereCodec().decode(framed));
    }

    private static byte[] body(ShipKey ship, List<BlockCell> cells) {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(body)) {
            out.writeLong(ship.value());
            out.writeInt(cells.size());
            for (BlockCell cell : cells) {
                out.writeInt(cell.x());
                out.writeInt(cell.y());
                out.writeInt(cell.z());
            }
        } catch (IOException impossible) {
            throw new AssertionError(impossible);
        }
        return body.toByteArray();
    }

    /** A schema-2 body with hand-written raw gas fields, for the values a record would refuse. */
    private static byte[] bodyRawGas(ShipKey ship, int volume, double oxygen, double inert) {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(body)) {
            out.write(body(ship, List.of()));
            out.writeInt(1);
            out.writeInt(1);
            out.writeInt(2);
            out.writeInt(3);
            out.writeInt(volume);
            out.writeDouble(oxygen);
            out.writeDouble(inert);
        } catch (IOException impossible) {
            throw new AssertionError(impossible);
        }
        return body.toByteArray();
    }

    private static byte[] frame(int version, byte[] body) {
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(payload)) {
            out.writeInt(version);
            out.write(body);
        } catch (IOException impossible) {
            throw new AssertionError(impossible);
        }
        byte[] bytes = payload.toByteArray();
        CRC32 checksum = new CRC32();
        checksum.update(bytes);
        ByteArrayOutputStream framed = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(framed)) {
            out.writeLong(checksum.getValue());
            out.write(bytes);
        } catch (IOException impossible) {
            throw new AssertionError(impossible);
        }
        return framed.toByteArray();
    }
}
