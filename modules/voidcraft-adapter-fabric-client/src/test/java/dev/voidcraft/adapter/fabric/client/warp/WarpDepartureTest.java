package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class WarpDepartureTest {

    private final AtomicInteger forgotten = new AtomicInteger();
    private final WarpDeparture place = new WarpDeparture(forgotten::incrementAndGet);

    @Test
    void anotherJumpNearbyCannotEndTheCurrentCrewsTrip() {
        place.engaging();
        place.see(41, hull(0));
        assertEquals(false, place.mayRemember(41, 42));
        assertEquals(false, place.mayRemember(-1, -1));
        assertEquals(true, place.mayRemember(41, 41));
        assertEquals(false, place.mayStepOff(42, false));
        assertEquals(false, place.mayStepOff(41, true));
        assertEquals(true, place.mayStepOff(41, false));
    }

    @Test
    void reconnectReusingAShipIdCannotDrawTheLastWorldsDeparture() {
        place.engaging();
        place.see(11, hull(0));
        place.disconnected();
        assertNull(place.hull());
        assertEquals(-1, place.ship());
        assertEquals(1, forgotten.get());

        WarpHull here = hull(9000);
        place.engaging();
        place.see(11, here);
        assertSame(here, place.hull());
    }

    @Test
    void sameTripKeepsTheDepartureAcrossTheJumpAndForLateSightings() {
        WarpHull before = hull(0);
        place.engaging();
        place.see(11, before);
        place.see(11, hull(9000));
        assertSame(before, place.hull());
        assertEquals(11, place.ship());
        for (int tick = 1; tick < 60; tick++) {
            place.idle();
        }
        assertNull(place.hull());
        assertEquals(0, forgotten.get());
        place.idle();
        place.idle();
        assertEquals(1, forgotten.get());
    }

    private static WarpHull hull(double x) {
        return new WarpHull(new double[] {x, 70, 0}, new double[] {1, 0, 0}, new double[] {0, 1, 0},
                new double[] {0, 0, 1}, new double[] {12, 10, 40});
    }
}
