package dev.voidcraft.adapter.fabric.login;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class ExactDependencyPinsTest {
    @Test
    void exactBuildMetadataIsRequired() {
        assertDoesNotThrow(() -> ExactDependencyPins.requireExact("fabric-api", "0.92.6+1.20.1", "0.92.6+1.20.1"));
        assertThrows(IllegalStateException.class,
                () -> ExactDependencyPins.requireExact("fabric-api", "0.92.6+1.20.1", "0.92.6+1.20.2"));
        assertThrows(IllegalStateException.class,
                () -> ExactDependencyPins.requireExact("valkyrienskies", "2.4.11", "2.4.11+modified"));
    }
}
