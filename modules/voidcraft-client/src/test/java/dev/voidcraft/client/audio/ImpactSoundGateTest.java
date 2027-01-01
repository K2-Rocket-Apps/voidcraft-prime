package dev.voidcraft.client.audio;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** A hull impact does not sound again where a punch-through has just gone off on the same ship. */
class ImpactSoundGateTest {

    @Test
    @DisplayName("a hull impact beside a punch-through of the same ship, a tick or two later, is not sounded again")
    void besideAPunchThroughIsQuiet() {
        ImpactSoundGate gate = new ImpactSoundGate();
        gate.punched(9L, 7.5, 8.5, 7.5, 100L);

        assertTrue(gate.heardNear(9L, 7.5, 8.5, 7.5, 100L), "the same point, the same tick");
        assertTrue(gate.heardNear(9L, 10.5, 8.5, 9.5, 102L), "within six blocks and two ticks");
    }

    @Test
    @DisplayName("another ship, a far cell, a later tick or a cleared gate still sound")
    void elsewhereStillSounds() {
        ImpactSoundGate gate = new ImpactSoundGate();
        gate.punched(9L, 7.5, 8.5, 7.5, 100L);

        assertFalse(gate.heardNear(8L, 7.5, 8.5, 7.5, 100L), "another ship");
        assertFalse(gate.heardNear(9L, 7.5, 8.5, 20.5, 100L), "thirteen blocks off");
        assertFalse(gate.heardNear(9L, 7.5, 8.5, 7.5, 103L), "three ticks later");
        gate.clear();
        assertFalse(gate.heardNear(9L, 7.5, 8.5, 7.5, 100L), "after a reconnect");
    }

    @Test
    @DisplayName("only the last eight are remembered")
    void bounded() {
        ImpactSoundGate gate = new ImpactSoundGate();
        for (int i = 0; i < 9; i++) {
            gate.punched(9L, 100.0 * i, 0, 0, 100L);
        }
        assertFalse(gate.heardNear(9L, 0, 0, 0, 100L), "the first has been forgotten");
        assertTrue(gate.heardNear(9L, 800, 0, 0, 100L), "the last is held");
    }
}
