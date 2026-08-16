package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipHandle;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue: developer command suite — ship resolution goes through the real {@code ShipDirectory}
 * and reports its exact refusal reason; it never fabricates a handle.
 */
class DevShipsTest {

    private final DevCommandFixtureHarness harness = new DevCommandFixtureHarness();

    @Test
    @DisplayName("resolve returns the live handle for an active ship id")
    void resolveReturnsTheLiveHandle() {
        ShipHandle resolved = DevShips.resolve(harness.context(), harness.ship().value());
        assertEquals(harness.handle(), resolved);
    }

    @Test
    @DisplayName("resolving an unknown ship id is refused with a clear message")
    void resolveUnknownShipIsRefused() {
        DevCommandException refusal = assertThrows(
                DevCommandException.class, () -> DevShips.resolve(harness.context(), 999_999L));
        assertTrue(refusal.getMessage().contains("999999") || refusal.getMessage().contains("SHIP_UNKNOWN"));
    }

    @Test
    @DisplayName("a non-positive ship id is refused before any lookup")
    void nonPositiveShipIdRefused() {
        assertThrows(DevCommandException.class, () -> DevShips.resolve(harness.context(), 0L));
        assertThrows(DevCommandException.class, () -> DevShips.resolve(harness.context(), -1L));
    }
}
