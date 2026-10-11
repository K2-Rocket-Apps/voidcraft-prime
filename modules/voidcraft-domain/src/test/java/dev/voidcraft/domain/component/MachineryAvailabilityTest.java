package dev.voidcraft.domain.component;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.propulsion.ThrusterExtension;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.propulsion.ActuatorControlState;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class MachineryAvailabilityTest {

    @Test
    void idleEnabledThrusterIsAllowedButDisabledAndHeatLockedAreOffline() {
        assertTrue(allowed(ActuatorControlState.ENABLED));
        assertFalse(allowed(ActuatorControlState.DISABLED));
        assertFalse(allowed(ActuatorControlState.HEAT_LOCKED));
    }

    @Test
    void openBreakerCannotLookActiveOnAnOtherwisePoweredNetwork() {
        assertFalse(MachineryAvailability.extensionAllowed(new PowerLinkExtension(PowerTypes.BREAKER, 0, 100, false)));
        assertTrue(MachineryAvailability.extensionAllowed(new PowerLinkExtension(PowerTypes.BREAKER, 0, 100, true)));
    }

    private static boolean allowed(ActuatorControlState control) {
        Class<?> type = assertDoesNotThrow(() -> Class.forName(
                "dev.voidcraft.domain.component.MachineryAvailability"));
        ThrusterExtension extension = new ThrusterExtension(
                ThrusterTypes.MANEUVERING_THRUSTER, 1000, control, 1, 0, Optional.empty());
        return (boolean) assertDoesNotThrow(() -> type.getMethod("extensionAllowed", ComponentExtension.class)
                .invoke(null, extension));
    }
}
