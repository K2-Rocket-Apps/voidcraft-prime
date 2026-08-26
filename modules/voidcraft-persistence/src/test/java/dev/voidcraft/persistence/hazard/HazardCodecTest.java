package dev.voidcraft.persistence.hazard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.hazard.HazardKind;
import dev.voidcraft.model.hazard.HazardShipSnapshot;
import dev.voidcraft.model.hazard.HazardState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.time.TickStamp;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class HazardCodecTest {

    @Test
    @DisplayName("hazard bytes round-trip the local cell, cause, severity, and tick")
    void roundTrip() {
        HazardShipSnapshot snapshot = new HazardShipSnapshot(
                new ShipKey(81L),
                java.util.List.of(new HazardState(
                        HazardKind.FIRE,
                        new BlockCell(-4, 12, 33),
                        0.75,
                        "damage:impact:81",
                        new TickStamp(492L))));

        assertEquals(snapshot, new HazardCodec().decode(new HazardCodec().encode(snapshot)));
    }

    @Test
    @DisplayName("a checksum failure is refused rather than producing guessed fire state")
    void checksumFailureIsRefused() {
        HazardCodec codec = new HazardCodec();
        byte[] bytes = codec.encode(new HazardShipSnapshot(
                new ShipKey(82L),
                java.util.List.of(new HazardState(
                        HazardKind.FIRE,
                        new BlockCell(0, 0, 0),
                        0.5,
                        "damage:82",
                        new TickStamp(1L)))));
        bytes[bytes.length - 1] ^= 1;

        assertThrows(CorruptHazardDataException.class, () -> codec.decode(bytes));
    }
}
