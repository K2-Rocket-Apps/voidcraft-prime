package dev.voidcraft.application.computer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.computer.ComputerStatus;
import dev.voidcraft.model.ship.ShipKey;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Which computer a caller is talking to (ADR-0140 D4): a number from the ship, never her name or her key. */
class LumenCallerTest {

    @Test
    @DisplayName("a ship's computer number is positive, the same every time, and different for every ship")
    void computerNumbers() {
        Set<Long> seen = new HashSet<>();
        for (long key = 1; key <= 20_000; key++) {
            long number = LumenCaller.computerIdOf(new ShipKey(key));
            assertTrue(number > 0, "positive for ship " + key);
            assertEquals(number, LumenCaller.computerIdOf(new ShipKey(key)), "stable for ship " + key);
            assertTrue(seen.add(number), "distinct for ship " + key);
            assertTrue(number != key, "never the ship's own key");
        }
    }

    @Test
    @DisplayName("a caller names a computer exactly when they are aboard a ship")
    void aboardIffNamed() {
        ActorKey ana = new ActorKey(1);
        assertEquals(0L, LumenCaller.notAboard(ana, "Ana").computerId());
        ShipKey ship = new ShipKey(9);
        assertEquals(LumenCaller.computerIdOf(ship), new LumenCaller(ana, "Ana", Optional.of(ship),
                ComputerStatus.NO_CORE, Optional.empty()).computerId());
        assertThrows(IllegalArgumentException.class, () -> new LumenCaller(ana, "Ana", Optional.empty(),
                ComputerStatus.NO_CORE, Optional.empty(), Optional.empty(), Set.of(), Map.of(), 5L, "", ""));
        assertThrows(IllegalArgumentException.class, () -> new LumenCaller(ana, "Ana", Optional.of(ship),
                ComputerStatus.NO_CORE, Optional.empty(), Optional.empty(), Set.of(), Map.of(), 0L, "", ""));
    }
}
