package dev.voidcraft.model.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import org.junit.jupiter.api.Test;

/**
 * The room a hull needs to come about in place: the 2026-12-30 Cosco ran her 523 m hull through the corvette 58 m off
 * her beam on her warp swing, and was knocked to 40 m/s with nobody at her Helm.
 */
class WarpTurnRoomTest {

    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");

    /** The Cosco: 523 m by 266 m, centred at the origin, 60 m tall. */
    private static WarpTurnRoom cosco() {
        return WarpTurnRoom.of(new WorldAabb(SPACE, new WorldPoint(-261.5, 0, -133), new WorldPoint(261.5, 60, 133)));
    }

    private static WorldAabb box(double x, double y, double z, double half) {
        return new WorldAabb(SPACE, new WorldPoint(x - half, y - half, z - half), new WorldPoint(x + half, y + half,
                z + half));
    }

    @Test
    void herCircleReachesHerFarthestCorner() {
        assertEquals(Math.hypot(261.5, 133), cosco().radius(), 1e-9);
    }

    @Test
    void theCorvetteOffHerBeamIsInHerCircle() {
        // Corvette 5 of the fleet scenario: 58 m off her starboard beam, so 191 m from her centre.
        assertTrue(cosco().crowdedBy(box(0, 30, 133 + 58, 10)));
    }

    @Test
    void aShipFarAwayIsNot() {
        assertFalse(cosco().crowdedBy(box(0, 30, 400, 10)));
    }

    @Test
    void aShipInTheCornerOfTheBoxButOutsideTheCircleIsNot() {
        // 290 m out along both axes: inside the query box, but 410 m from her centre.
        assertFalse(cosco().crowdedBy(box(290, 30, 290, 5)));
    }

    @Test
    void aShipAboveOrBelowHerIsNot() {
        assertFalse(cosco().crowdedBy(box(0, 200, 0, 10)));
        assertFalse(cosco().crowdedBy(box(0, -100, 0, 10)));
    }

    @Test
    void aShipInAnotherDimensionIsNot() {
        WorldAabb elsewhere = new WorldAabb(new DimensionKey("minecraft", "overworld"), new WorldPoint(-5, 25, -5),
                new WorldPoint(5, 35, 5));
        assertFalse(cosco().crowdedBy(elsewhere));
    }

    @Test
    void herCircleIsAskedForInTilesTheLocatorTakes() {
        // The Valkyrien Skies locator refuses a box with an edge over 256 m; her circle's box is 594 m across, and
        // the first headless run with the check in asked for it whole, was refused, and swung her anyway.
        WarpTurnRoom room = cosco();
        java.util.List<WorldAabb> tiles = room.queries(256);
        assertEquals(9, tiles.size());
        double area = 0;
        for (WorldAabb tile : tiles) {
            assertTrue(tile.max().x() - tile.min().x() <= 256 && tile.max().y() - tile.min().y() <= 256
                    && tile.max().z() - tile.min().z() <= 256, tile.toString());
            area += (tile.max().x() - tile.min().x()) * (tile.max().z() - tile.min().z());
        }
        WorldAabb whole = room.query();
        assertEquals((whole.max().x() - whole.min().x()) * (whole.max().z() - whole.min().z()), area, 1e-6);
        assertTrue(tiles.stream().anyMatch(t -> t.min().x() == whole.min().x() && t.min().z() == whole.min().z()));
        assertTrue(tiles.stream().anyMatch(t -> t.max().x() == whole.max().x() && t.max().z() == whole.max().z()));
    }

    @Test
    void aTallHullIsTiledUpwardToo() {
        WarpTurnRoom tall = new WarpTurnRoom(SPACE, new WorldPoint(0, 0, 0), 10, -300, 300);
        assertEquals(3, tall.queries(256).size());
    }

    @Test
    void theQueryBoxHoldsTheWholeCircle() {
        WorldAabb query = cosco().query();
        double r = cosco().radius();
        assertEquals(-r, query.min().x(), 1e-9);
        assertEquals(r, query.max().z(), 1e-9);
        assertEquals(0, query.min().y(), 1e-9);
        assertEquals(60, query.max().y(), 1e-9);
    }
}
