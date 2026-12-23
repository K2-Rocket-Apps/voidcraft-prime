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
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EnvironmentHullStrikeTest {

    private static final ShipHandle SHIP = new ShipHandle(new ShipKey(4), new ShipEpoch(1));
    private static final ShipFrame FRAME = new ShipFrame(
            new DimensionKey("voidcraft", "space"),
            ModelPoint.ORIGIN,
            new WorldPoint(100.0, 64.0, -20.0),
            Rotation.IDENTITY,
            1.0);

    @Test
    @DisplayName("issue #1055: a hull strike is a ray from the source's side onto one hull cell, carrying its energy")
    void rayOntoAHullCell() {
        DamageRequest request = EnvironmentHullStrike.ray(SHIP, 3L, FRAME, new BlockCell(2, 1, 3),
                new ModelVector(2.0, 0.0, 0.0), 6, 41, 9L);
        assertEquals(DamageKind.ENVIRONMENT, request.kind());
        assertEquals(DamageIngress.ENVIRONMENT, request.ingress());
        assertEquals(41, request.energy());
        assertEquals(0, request.blastRadiusCells());
        // The ray starts six and a half cells out on +X from the cell's centre and walks back along -X.
        assertEquals(100.0 + 2.5 + 6.5, request.impact().x(), 1e-9);
        assertEquals(64.0 + 1.5, request.impact().y(), 1e-9);
        assertEquals(-1.0, request.incoming().orElseThrow().x(), 1e-9);
        assertEquals(7 + EnvironmentHullStrike.BURN_DEPTH_CELLS, request.maxTravelCells());
        DamageRequest diagonal = EnvironmentHullStrike.ray(SHIP, 3L, FRAME, new BlockCell(2, 1, 3),
                new ModelVector(1.0, 0.0, 1.0), 44, 41, 10L);
        int needed = (int) Math.ceil(44.5 * Math.sqrt(2.0)) + EnvironmentHullStrike.BURN_DEPTH_CELLS;
        assertTrue(diagonal.maxTravelCells() >= needed,
                "a diagonal walk is long enough to reach its cell: " + diagonal.maxTravelCells());
        assertTrue(request.maxTravelCells() <= EnvironmentHullStrike.MAX_TRAVEL_CELLS);
        assertThrows(IllegalArgumentException.class, () -> EnvironmentHullStrike.ray(SHIP, 3L, FRAME,
                new BlockCell(0, 0, 0), ModelVector.ZERO, 6, 41, 10L));
    }

    @Test
    @DisplayName("a room strike is a point strike on one cell of equipment, and the kinds stay paired")
    void roomStrikeIsAPoint() {
        DamageRequest request = EnvironmentHullStrike.room(SHIP, 3L, FRAME, new BlockCell(-1, 0, 4), 12, 11L);
        assertEquals(DamageKind.ENVIRONMENT, request.kind());
        assertTrue(request.incoming().isEmpty());
        assertEquals(1, request.maxTravelCells());
        assertEquals(EnvironmentHullStrike.ROOM_CAUSE, request.causeRef());
        assertEquals(new WorldPoint(99.5, 64.5, -15.5), request.impact());
        assertThrows(IllegalArgumentException.class, () -> new DamageRequest(
                SHIP, 3L, WorldPoint.ORIGIN, WorldPoint.ORIGIN, Optional.empty(), 30, 10,
                DamageKind.ENVIRONMENT, DamageIngress.PRIMARY, 0, 8, "voidcraft:environment", 1L,
                Optional.empty(), Optional.empty()));
        assertThrows(IllegalArgumentException.class, () -> new DamageRequest(
                SHIP, 3L, WorldPoint.ORIGIN, WorldPoint.ORIGIN, Optional.empty(), 30, 10,
                DamageKind.RAY, DamageIngress.ENVIRONMENT, 0, 8, "voidcraft:environment", 1L,
                Optional.empty(), Optional.empty()));
    }
}
