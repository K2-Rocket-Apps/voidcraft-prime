package dev.voidcraft.adapter.fabric.client.space;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** When space's fog is put past everything, and what keeps it. */
class SpaceFogTest {

    @Test
    void spaceAndTheWarpCameraClearIt() {
        assertTrue(SpaceFog.clears(true, false, false, false, false));
        assertTrue(SpaceFog.clears(false, true, false, false, false));
        assertTrue(SpaceFog.clears(true, true, false, false, false));
    }

    @Test
    void elsewhereItStays() {
        assertFalse(SpaceFog.clears(false, false, false, false, false));
    }

    @Test
    void whatAPlayerIsMeantNotToSeeThroughStays() {
        for (boolean space : new boolean[] {true, false}) {
            for (boolean camera : new boolean[] {true, false}) {
                assertFalse(SpaceFog.clears(space, camera, true, false, false), "thick fog");
                assertFalse(SpaceFog.clears(space, camera, false, true, false), "blind");
                assertFalse(SpaceFog.clears(space, camera, false, false, true), "in a fluid");
            }
        }
    }
}
