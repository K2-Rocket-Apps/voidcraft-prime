package dev.voidcraft.domain.match;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Issue #314: the match's one assignment of ships to sides and crew to ships. */
class MatchSideRegistryTest {

    private static final SideId A = new SideId("A");
    private static final SideId B = new SideId("B");
    private static final ShipKey A1 = new ShipKey(1);
    private static final ShipKey A2 = new ShipKey(2);
    private static final ShipKey B1 = new ShipKey(3);
    private static final ShipKey OUTSIDER = new ShipKey(4);
    private static final ActorKey ALICE = new ActorKey(10);

    @Test
    void sidesBelongToShipsAndCrewInheritTheirShipsSide() {
        MatchSideRegistry sides = new MatchSideRegistry();
        sides.assignShip(A1, A);
        sides.assignShip(A2, A);
        sides.assignShip(B1, B);
        assertTrue(sides.sameSide(A1, A2));
        assertTrue(sides.sameSide(A2, A1));
        assertFalse(sides.sameSide(A1, B1));
        assertFalse(sides.sameSide(A1, OUTSIDER), "a ship no match owns is on no side");
        assertFalse(sides.sameSide(OUTSIDER, OUTSIDER));
        sides.assignCrew(ALICE, A2);
        assertEquals(Optional.of(A), sides.sideOfCrew(ALICE));
        assertTrue(sides.admits(A2, ALICE));
        assertFalse(sides.admits(A1, ALICE), "crew membership is per ship, not per side");
        assertFalse(sides.admits(B1, ALICE));
        assertTrue(sides.admits(OUTSIDER, ALICE), "outside a match there is no crew list to check");
        sides.assignCrew(ALICE, A1);
        assertEquals(Optional.of(A1), sides.crewShipOf(ALICE), "assigning again moves them");
        assertEquals(1, sides.crew());
    }

    @Test
    void aShipKeepsHerSideAndOnlyAMatchShipHasCrew() {
        MatchSideRegistry sides = new MatchSideRegistry();
        sides.assignShip(A1, A);
        sides.assignShip(A1, A);
        assertThrows(IllegalStateException.class, () -> sides.assignShip(A1, B));
        assertThrows(IllegalStateException.class, () -> sides.assignCrew(ALICE, OUTSIDER));
        assertFalse(sides.dismissCrew(ALICE));
        sides.assignCrew(ALICE, A1);
        assertTrue(sides.dismissCrew(ALICE));
        assertTrue(sides.crewShipOf(ALICE).isEmpty());
    }

    @Test
    void theResetForgetsEverythingAndTheBoundsHold() {
        MatchSideRegistry sides = new MatchSideRegistry();
        for (int i = 0; i < MatchSideRegistry.MAX_SHIPS; i++) {
            sides.assignShip(new ShipKey(100 + i), i % 2 == 0 ? A : B);
        }
        assertThrows(IllegalStateException.class, () -> sides.assignShip(new ShipKey(999), A));
        for (int i = 0; i < MatchSideRegistry.MAX_CREW; i++) {
            sides.assignCrew(new ActorKey(1000 + i), new ShipKey(100));
        }
        assertThrows(IllegalStateException.class, () -> sides.assignCrew(new ActorKey(5000), new ShipKey(100)));
        assertEquals(MatchSideRegistry.MAX_SHIPS, sides.clear());
        assertEquals(0, sides.ships());
        assertEquals(0, sides.crew());
        assertFalse(sides.owns(new ShipKey(100)));
        assertTrue(MatchSides.NONE.admits(A1, ALICE));
        assertFalse(MatchSides.NONE.sameSide(A1, A1));
    }
}
