package dev.voidcraft.adapter.fabric.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.sensor.SensorMode;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0192: Tactical's three fire-control mode keys, pinned to their ids, each naming one mode. */
class TacticalFireControlButtonsTest {

    @Test
    @DisplayName("52, 53 and 54 are PASSIVE, ACTIVE and FOCUSED, and nothing else is a fire-control key")
    void eachKeyNamesOneMode() {
        assertEquals(52, TacticalFireControlButtons.PASSIVE);
        assertEquals(53, TacticalFireControlButtons.ACTIVE);
        assertEquals(54, TacticalFireControlButtons.FOCUSED);
        assertEquals(55, TacticalFireControlButtons.SCAN_TARGET);
        assertEquals(Optional.of(SensorMode.PASSIVE), TacticalFireControlButtons.modeOf(52));
        assertEquals(Optional.of(SensorMode.ACTIVE), TacticalFireControlButtons.modeOf(53));
        assertEquals(Optional.of(SensorMode.FOCUSED), TacticalFireControlButtons.modeOf(54));
        for (int id : new int[] {51, 55, 40, 41, 42, 0, -1}) {
            assertTrue(TacticalFireControlButtons.modeOf(id).isEmpty(), id + " is no fire-control key");
        }
    }

    @Test
    @DisplayName("each mode's key is the key that mode's press sends")
    void keyOfInvertsModeOf() {
        for (SensorMode mode : SensorMode.values()) {
            assertEquals(Optional.of(mode), TacticalFireControlButtons.modeOf(TacticalFireControlButtons.keyOf(mode)));
        }
    }
}
