package dev.voidcraft.bootstrap.farhull;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipKey;
import java.util.Optional;
import org.junit.jupiter.api.Test;

final class DormantShapeIdentityTest {
    @Test
    void reusingThePermanentNumberDoesNotGiveANewShipThePreviousHullsMesh() {
        var stored = Optional.of(new ShipKey(2));
        assertFalse(FarHullRuntime.matchesStoredShip(stored, new ShipKey(3)));
        assertTrue(FarHullRuntime.matchesStoredShip(stored, new ShipKey(2)));
    }
}
