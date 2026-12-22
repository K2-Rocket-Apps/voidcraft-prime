package dev.voidcraft.model.environment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EnvironmentHullStrikeTest {

    @Test
    @DisplayName("a damage-band strike is an environmental ray through the anchor, and the kinds stay paired")
    void rayThroughTheAnchor() {
        ShipHandle ship = new ShipHandle(new ShipKey(4), new ShipEpoch(1));
        ShipFrame frame = new ShipFrame(
                new DimensionKey("voidcraft", "space"),
                ModelPoint.ORIGIN,
                new WorldPoint(100.0, 64.0, -20.0),
                Rotation.IDENTITY,
                1.0);
        DamageRequest request = EnvironmentHullStrike.request(ship, 3L, frame, 30, 9L);
        assertEquals(DamageKind.ENVIRONMENT, request.kind());
        assertEquals(DamageIngress.ENVIRONMENT, request.ingress());
        assertEquals(30, request.energy());
        assertEquals(EnvironmentHullStrike.TRAVEL_CELLS, request.maxTravelCells());
        assertEquals(0, request.blastRadiusCells());
        assertEquals(100.0 - EnvironmentHullStrike.OFFSET_METRES, request.impact().x(), 0.0);
        DamageRequest sunward = EnvironmentHullStrike.request(ship, 3L, frame, 30, 10L,
                Optional.of(new dev.voidcraft.model.space.WorldVector(0.0, 0.0, 1.0)));
        assertEquals(-20.0 + EnvironmentHullStrike.OFFSET_METRES, sunward.impact().z(), 0.0);
        assertEquals(-1.0, sunward.incoming().orElseThrow().z(), 0.0);
        assertTrue(request.incoming().orElseThrow().x() > 0.0);
        assertThrows(IllegalArgumentException.class, () -> new DamageRequest(
                ship, 3L, WorldPoint.ORIGIN, WorldPoint.ORIGIN, Optional.empty(), 30, 10,
                DamageKind.ENVIRONMENT, DamageIngress.PRIMARY, 0, 8, "voidcraft:environment", 1L,
                Optional.empty(), Optional.empty()));
        assertThrows(IllegalArgumentException.class, () -> new DamageRequest(
                ship, 3L, WorldPoint.ORIGIN, WorldPoint.ORIGIN, Optional.empty(), 30, 10,
                DamageKind.RAY, DamageIngress.ENVIRONMENT, 0, 8, "voidcraft:environment", 1L,
                Optional.empty(), Optional.empty()));
    }
}
