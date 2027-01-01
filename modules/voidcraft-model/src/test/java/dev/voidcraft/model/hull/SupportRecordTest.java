package dev.voidcraft.model.hull;

import static dev.voidcraft.model.hull.SupportRecord.Down;
import static dev.voidcraft.model.hull.SupportRecord.Hold;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import org.junit.jupiter.api.Test;

class SupportRecordTest {

    private static final ShipId SHIP = new ShipId(-1, 17);
    private static final ModelPoint SAFE = ShipBand.PIVOT;
    private static final SupportRecord.Deck DECK = new SupportRecord.Deck(SHIP, 7,
            SAFE.plus(new ModelVector(0, 1, 0)), ModelVector.ZERO, SAFE);

    @Test
    void theSameFeetOnARebuiltOrDifferentDeckDoNotMatch() {
        var held = new SupportRecord(DECK, 270, -12, Down.DECK, Hold.GRAVITY, 200, 1);
        assertEquals(SupportRecord.Kind.SHIP, held.kind());
        assertTrue(held.aboard(SHIP, 7));
        assertFalse(held.aboard(new ShipId(0, 17), 7));
        assertFalse(held.aboard(SHIP, 8));
        assertEquals(SAFE, DECK.lastSafe());
        assertEquals(SAFE.y() + 1, DECK.feet().y());
    }

    @Test
    void aWorldPositionDoesNotAcquireAShipEvenWhenInsideTheBand() {
        WorldPoint at = new WorldPoint(SAFE.x(), SAFE.y(), SAFE.z());
        var world = new SupportRecord.World(at, WorldVector.ZERO, at);
        var floating = new SupportRecord(world, 0, 90, Down.NONE, Hold.COASTING, 0, 0);
        assertEquals(SupportRecord.Kind.WORLD, floating.kind());
        assertFalse(floating.aboard(SHIP, 0));
        assertThrows(IllegalArgumentException.class,
                () -> new SupportRecord(world, 0, 0, Down.DECK, Hold.GRAVITY, 1, 0));
    }

    @Test
    void badAnglesAndNegativeClocksCannotEnterSavedState() {
        assertThrows(IllegalArgumentException.class,
                () -> new SupportRecord(DECK, Float.NaN, 0, Down.DECK, Hold.STANDING, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> new SupportRecord(DECK, 0, Float.POSITIVE_INFINITY, Down.DECK, Hold.SEAT, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> new SupportRecord(DECK, 0, 0, Down.WORLD, Hold.INSIDE, -1, 0));
        assertThrows(IllegalArgumentException.class,
                () -> new SupportRecord(DECK, 0, 0, Down.NONE, Hold.COASTING, 0, -1));
        assertThrows(IllegalArgumentException.class,
                () -> new SupportRecord.Deck(SHIP, -1, SAFE, ModelVector.ZERO, SAFE));
    }
}
