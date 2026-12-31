package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipKey;
import org.junit.jupiter.api.Test;

/**
 * ADR-0194: {@code /voidcraftdev warp <ship> trip <percent>} shortens one ship's next trips for looking only, the
 * {@code galaxy-crossing} scenario's 40 light years in about a minute. Her charge and her transit are scaled as the
 * drive reckons them; nothing of it is saved, so a restart flies her at the real length again, but a transit already
 * begun keeps the length her record was given when she engaged.
 */
class WarpTripScaleTest {

    private static final ShipKey SHIP = new ShipKey(7);
    private static final ShipKey OTHER = new ShipKey(8);

    private final WarpTripScale trips = new WarpTripScale();

    @Test
    void aShipIsFlownInFullUntilHerTripIsShortened() {
        assertEquals(100, trips.percent(SHIP));
        assertEquals(12_000, trips.transit(SHIP, 12_000));
        assertEquals(5_040, trips.charge(SHIP, 5_040));
    }

    @Test
    void aShortenedTripScalesHerChargeAndHerTransitAndNoOneElses() {
        trips.set(SHIP, 10);
        assertEquals(10, trips.percent(SHIP));
        assertEquals(1_200, trips.transit(SHIP, 12_000));
        assertEquals(505, trips.charge(SHIP, 5_041), "rounded up, never to less than the scale gives");
        assertEquals(1, trips.transit(SHIP, 5), "a trip is never shortened to nothing");
        assertEquals(0, trips.charge(SHIP, 0), "no leg is still no charge");
        assertEquals(0, trips.transit(SHIP, 0));
        assertEquals(12_000, trips.transit(OTHER, 12_000));
        assertEquals(Long.MAX_VALUE / 200, trips.transit(SHIP, Long.MAX_VALUE / 20), "no overflow");
    }

    @Test
    void aHundredPercentIsTheRealLengthAgain() {
        trips.set(SHIP, 10);
        String answer = trips.set(SHIP, 100);
        assertEquals(100, trips.percent(SHIP));
        assertEquals(12_000, trips.transit(SHIP, 12_000));
        assertTrue(answer.contains("real length"), answer);
    }

    @Test
    void theAnswerSaysItIsForLookingOnlyAndNotSaved() {
        String answer = trips.set(SHIP, 10);
        assertTrue(answer.contains("10%") && answer.contains("not saved"), answer);
    }

    @Test
    void aShipGoneIsForgotten() {
        trips.set(SHIP, 25);
        trips.forget(SHIP);
        assertEquals(100, trips.percent(SHIP));
    }

    @Test
    void aPercentOutsideOneToAHundredIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> trips.set(SHIP, 0));
        assertThrows(IllegalArgumentException.class, () -> trips.set(SHIP, 101));
        assertThrows(IllegalArgumentException.class, () -> trips.set(SHIP, -5));
        assertEquals(100, trips.percent(SHIP));
    }
}
