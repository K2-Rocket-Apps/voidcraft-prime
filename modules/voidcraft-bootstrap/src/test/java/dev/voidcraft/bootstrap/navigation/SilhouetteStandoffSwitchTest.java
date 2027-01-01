package dev.voidcraft.bootstrap.navigation;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import org.junit.jupiter.api.Test;

/** ADR-0095 Amendment 1's switch: on unless an operator turns it off. */
class SilhouetteStandoffSwitchTest {

    @Test
    void itIsOnUnlessTurnedOff() {
        assertTrue(SilhouetteStandoffSwitch.enabled(Optional.empty()));
        assertTrue(SilhouetteStandoffSwitch.enabled(Optional.of("on")));
        assertTrue(SilhouetteStandoffSwitch.enabled(Optional.of("anything else")));
        assertFalse(SilhouetteStandoffSwitch.enabled(Optional.of("off")));
        assertFalse(SilhouetteStandoffSwitch.enabled(Optional.of(" FALSE ")));
    }
}
