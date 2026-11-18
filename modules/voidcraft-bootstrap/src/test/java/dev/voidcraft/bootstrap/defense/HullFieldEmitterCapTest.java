package dev.voidcraft.bootstrap.defense;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.contract.hullfield.HullFieldStateProjection;
import dev.voidcraft.domain.hullfield.HullFieldSystem;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #600: every emitter the server gives coverage to reaches the clients. The state used to carry 32, and a Bastion
 * already fits 24, so the emitters her crew added after the 32nd protected her hull while no client drew them.
 */
class HullFieldEmitterCapTest {

    @Test
    @DisplayName("the state carries as many emitters as the server coordinates coverage over")
    void stateCarriesEveryCoveringEmitter() {
        assertEquals(HullFieldSystem.MAX_COVERING_EMITTERS, HullFieldStateProjection.MAX_EMITTERS);
    }
}
