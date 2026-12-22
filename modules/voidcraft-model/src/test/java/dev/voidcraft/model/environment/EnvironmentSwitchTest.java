package dev.voidcraft.model.environment;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EnvironmentSwitchTest {

    @Test
    @DisplayName("off and false kill the engine, and an unset property does not")
    void killSwitch() {
        assertFalse(EnvironmentSwitch.killed(null));
        assertFalse(EnvironmentSwitch.killed("on"));
        assertTrue(EnvironmentSwitch.killed("off"));
        assertTrue(EnvironmentSwitch.killed("FALSE"));
    }
}
