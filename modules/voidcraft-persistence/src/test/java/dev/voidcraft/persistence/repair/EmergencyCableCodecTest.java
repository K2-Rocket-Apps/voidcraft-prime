package dev.voidcraft.persistence.repair;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.repair.EmergencyCablePersistEntry;
import dev.voidcraft.model.repair.EmergencyCableShipSnapshot;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import org.junit.jupiter.api.Test;

class EmergencyCableCodecTest {

    @Test
    void roundTripPreservesEachPhysicalCellAndRemainingLifetime() {
        EmergencyCableShipSnapshot snapshot = new EmergencyCableShipSnapshot(
                new ShipKey(41L),
                List.of(
                        new EmergencyCablePersistEntry(new BlockCell(-4, 7, 9), 19L),
                        new EmergencyCablePersistEntry(new BlockCell(20, 1, -8), 1_200L)));
        EmergencyCableCodec codec = new EmergencyCableCodec();

        assertEquals(snapshot, codec.decode(codec.encode(snapshot)));
    }

    @Test
    void checksumMismatchRefusesTheWholeCableSnapshot() {
        EmergencyCableCodec codec = new EmergencyCableCodec();
        byte[] bytes = codec.encode(new EmergencyCableShipSnapshot(
                new ShipKey(42L), List.of(new EmergencyCablePersistEntry(new BlockCell(0, 0, 0), 3L))));
        bytes[bytes.length - 1] ^= 0x01;

        assertThrows(CorruptEmergencyCableDataException.class, () -> codec.decode(bytes));
    }
}
