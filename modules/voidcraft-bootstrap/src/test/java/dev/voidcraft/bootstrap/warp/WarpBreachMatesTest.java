package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import org.junit.jupiter.api.Test;

/** ADR-0187: a break-in is told to every other ship already in the bubble, as a mate. */
class WarpBreachMatesTest {

    private static final ShipKey HOST = new ShipKey(1);
    private static final ShipKey CHASER = new ShipKey(2);
    private static final ShipKey WING = new ShipKey(3);
    private static final ShipKey EARLIER = new ShipKey(4);

    @Test
    void everyOtherShipInTheBubbleIsAMate() {
        assertEquals(List.of(WING, EARLIER), WarpRuntime.breachMates(List.of(HOST, WING, CHASER, EARLIER), HOST,
                CHASER));
    }

    @Test
    void aHostAloneHasNoMates() {
        assertEquals(List.of(), WarpRuntime.breachMates(List.of(), HOST, CHASER));
        assertEquals(List.of(), WarpRuntime.breachMates(List.of(HOST), HOST, CHASER));
    }
}
