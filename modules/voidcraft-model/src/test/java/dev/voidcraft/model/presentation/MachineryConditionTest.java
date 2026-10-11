package dev.voidcraft.model.presentation;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import org.junit.jupiter.api.Test;

class MachineryConditionTest {

    @Test
    void damageTakesPrecedenceOverPowerAndOperatingState() {
        assertEquals("DAMAGED", condition(9, 10, ComponentOperatingState.OPERATIONAL, true));
        assertEquals("DAMAGED", condition(0, 10, ComponentOperatingState.DESTROYED, false));
    }

    @Test
    void healthyMachineryRequiresCommittedUsablePower() {
        assertEquals("ACTIVE", condition(10, 10, ComponentOperatingState.OPERATIONAL, true));
        assertEquals("OFFLINE", condition(10, 10, ComponentOperatingState.OPERATIONAL, false));
        assertEquals("OFFLINE", condition(10, 10, ComponentOperatingState.INOPERATIVE, true));
    }

    private static String condition(int current, int maximum, ComponentOperatingState state, boolean ready) {
        Class<?> type = assertDoesNotThrow(() -> Class.forName(
                "dev.voidcraft.model.presentation.MachineryCondition"));
        return assertDoesNotThrow(() -> type.getMethod("of", ComponentHealth.class,
                ComponentOperatingState.class, boolean.class)
                .invoke(null, new ComponentHealth(current, maximum), state, ready).toString());
    }
}
