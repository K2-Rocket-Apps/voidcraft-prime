package dev.voidcraft.model.hull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipKey;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ShipHoldsTest {

    private final ShipKey ship = new ShipKey(5);
    private final ShipHolds holds = new ShipHolds();

    @Test
    void eachOwnerCanOnlyLetGoOfItsOwnHold() {
        for (HoldOwner first : HoldOwner.values()) {
            for (HoldOwner other : HoldOwner.values()) {
                if (other == first) {
                    continue;
                }
                assertTrue(holds.set(ship, first, true));
                assertTrue(holds.set(ship, other, true));
                assertTrue(holds.set(ship, first, false));
                assertTrue(holds.set(ship, first, false));
                assertEquals(Set.of(other), holds.owners(ship));
                assertFalse(holds.set(ship, other, false));
                assertTrue(holds.ships().isEmpty());
            }
        }
    }

    @Test
    void aDrydockTakesOverFromTheBuilderBeforeTheBuilderLetsGo() {
        assertTrue(holds.set(ship, HoldOwner.BUILD, true));
        assertTrue(holds.set(ship, HoldOwner.DRYDOCK, true));
        assertTrue(holds.set(ship, HoldOwner.BUILD, false));
        var clamped = holds.owners(ship);
        assertTrue(holds.set(ship, HoldOwner.CREW, true));
        assertTrue(holds.set(ship, HoldOwner.DRYDOCK, false));
        assertEquals(Set.of(HoldOwner.DRYDOCK), clamped);
        assertFalse(holds.set(ship, HoldOwner.CREW, false));
    }

    @Test
    void repeatedTravelRequestsCountOnceAndRetirementClearsOnlyThatShip() {
        var neighbour = new ShipKey(6);
        holds.set(neighbour, HoldOwner.MATCH, true);
        holds.set(ship, HoldOwner.TRAVEL, true);
        holds.set(ship, HoldOwner.TRAVEL, true);
        assertFalse(holds.set(ship, HoldOwner.TRAVEL, false));
        holds.set(ship, HoldOwner.DEVELOPER, true);
        holds.remove(ship);
        assertEquals(Set.of(neighbour), holds.ships());
        assertTrue(new ShipHolds().ships().isEmpty());
    }
}
