package dev.voidcraft.domain.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.SpaceFaultCode;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Sector residency, the dormancy clock, and the capacity rule.
 *
 * <p>The property that matters is the one in the class comment of {@link SectorActivity}: the
 * server never keeps more than its budget of sectors loaded, and it never lies about a hull's
 * location in order to stay inside that budget.
 */
class SectorActivityTest {

    private static final SectorLayout LAYOUT = SectorLayout.standard();
    private static final ShipKey SHIP = new ShipKey(1);
    private static final ShipKey OTHER = new ShipKey(2);
    private static final ActorKey PILOT = new ActorKey(11);
    private static final SectorIndex ORIGIN = SectorIndex.ORIGIN;
    private static final SectorIndex NEXT = new SectorIndex(1, 0, 0);
    private static final WorldPoint IN_ORIGIN = new WorldPoint(1_000, 64, 1_000);
    private static final WorldPoint IN_NEXT = new WorldPoint(1_000_000, 64, 0);

    private SectorActivity activity;

    @BeforeEach
    void setUp() {
        activity = new SectorActivity(LAYOUT, SectorPolicy.standard());
    }

    @Nested
    @DisplayName("residency")
    class Residency {

        @Test
        @DisplayName("a hull is recorded in the sector containing it, and the sector goes active")
        void placement() {
            assertEquals(ORIGIN, activity.placeShip(SHIP, IN_ORIGIN, new TickStamp(1))
                    .orElseThrow());
            assertEquals(Optional.of(ORIGIN), activity.sectorOf(SHIP));
            assertTrue(activity.isActive(ORIGIN));
            assertEquals(List.of(SHIP), List.copyOf(activity.shipsIn(ORIGIN)));
        }

        @Test
        @DisplayName("a hull that drifts across a boundary leaves the old sector for the new one")
        void drift() {
            activity.placeShip(SHIP, IN_ORIGIN, new TickStamp(1));
            assertEquals(NEXT, activity.placeShip(SHIP, IN_NEXT, new TickStamp(2)).orElseThrow());
            assertEquals(0, activity.shipCount(ORIGIN));
            assertEquals(1, activity.shipCount(NEXT));
        }

        @Test
        @DisplayName("a position outside the envelope is refused and changes nothing")
        void outsideEnvelope() {
            activity.placeShip(SHIP, IN_ORIGIN, new TickStamp(1));
            assertEquals(SpaceFaultCode.OUTSIDE_ENVELOPE,
                    activity.placeShip(SHIP, new WorldPoint(20_000_000, 64, 0), new TickStamp(2))
                            .fault().orElseThrow().code());
            assertEquals(Optional.of(ORIGIN), activity.sectorOf(SHIP));
        }

        @Test
        @DisplayName("removing a hull forgets it")
        void removal() {
            activity.placeShip(SHIP, IN_ORIGIN, new TickStamp(1));
            activity.removeShip(SHIP, new TickStamp(2));
            assertEquals(Optional.empty(), activity.sectorOf(SHIP));
            assertEquals(0, activity.shipCount(ORIGIN));
        }

        @Test
        @DisplayName("observers keep a sector active on their own")
        void observers() {
            assertEquals(ORIGIN,
                    activity.placeObserver(PILOT, IN_ORIGIN, new TickStamp(1)).orElseThrow());
            assertEquals(Optional.of(ORIGIN), activity.sectorOfObserver(PILOT));
            assertTrue(activity.isActive(ORIGIN));
            assertEquals(0, activity.shipCount(ORIGIN));
        }
    }

    @Nested
    @DisplayName("dormancy")
    class Dormancy {

        @Test
        @DisplayName("an emptied sector stays active through its grace and then goes dormant")
        void graceThenDormant() {
            activity.placeShip(SHIP, IN_ORIGIN, new TickStamp(1));
            activity.tick(new TickStamp(1));
            activity.removeShip(SHIP, new TickStamp(10));
            assertTrue(activity.isActive(ORIGIN));
            assertTrue(activity.tick(new TickStamp(209)).deactivated().isEmpty());
            assertTrue(activity.isActive(ORIGIN), "still inside the 200-tick grace");
            SectorTickResult result = activity.tick(new TickStamp(210));
            assertEquals(List.of(ORIGIN), result.deactivated());
            assertEquals(0, result.activeSectors());
            assertFalse(activity.isActive(ORIGIN));
        }

        @Test
        @DisplayName("returning inside the grace cancels the dormancy clock")
        void returningCancelsDormancy() {
            activity.placeShip(SHIP, IN_ORIGIN, new TickStamp(1));
            activity.removeShip(SHIP, new TickStamp(10));
            activity.placeShip(SHIP, IN_ORIGIN, new TickStamp(50));
            assertTrue(activity.tick(new TickStamp(400)).deactivated().isEmpty());
            assertTrue(activity.isActive(ORIGIN));
        }

        @Test
        @DisplayName("a reservation alone keeps a sector out of dormancy")
        void reservationHoldsTheSector() {
            assertTrue(activity.reserve(NEXT).isAvailable());
            assertTrue(activity.isActive(NEXT));
            assertTrue(activity.tick(new TickStamp(1_000)).deactivated().isEmpty());
            activity.releaseReservation(NEXT, new TickStamp(1_000));
            assertEquals(List.of(NEXT), activity.tick(new TickStamp(1_200)).deactivated());
        }

        @Test
        @DisplayName("activations are reported once, on the tick after they happen")
        void activationsAreReportedOnce() {
            activity.placeShip(SHIP, IN_ORIGIN, new TickStamp(1));
            assertEquals(List.of(ORIGIN), activity.tick(new TickStamp(1)).activated());
            assertTrue(activity.tick(new TickStamp(2)).activated().isEmpty());
        }
    }

    @Nested
    @DisplayName("capacity")
    class Capacity {

        @Test
        @DisplayName("reservations are refused once a sector is at its hull budget")
        void perSectorCap() {
            SectorActivity tight =
                    new SectorActivity(LAYOUT, new SectorPolicy(1, 8, 10L));
            tight.placeShip(SHIP, IN_NEXT, new TickStamp(1));
            assertEquals(SpaceFaultCode.SECTOR_AT_CAPACITY,
                    tight.reserve(NEXT).fault().orElseThrow().code());
        }

        @Test
        @DisplayName("a reservation counts towards the budget before the hull arrives")
        void reservationsCount() {
            SectorActivity tight =
                    new SectorActivity(LAYOUT, new SectorPolicy(1, 8, 10L));
            assertTrue(tight.reserve(NEXT).isAvailable());
            assertEquals(SpaceFaultCode.SECTOR_AT_CAPACITY,
                    tight.reserve(NEXT).fault().orElseThrow().code());
        }

        @Test
        @DisplayName("the server-wide active-sector cap refuses a reservation in a new sector")
        void serverCap() {
            SectorActivity tight =
                    new SectorActivity(LAYOUT, new SectorPolicy(8, 1, 10L));
            tight.placeShip(SHIP, IN_ORIGIN, new TickStamp(1));
            assertEquals(SpaceFaultCode.SECTOR_AT_CAPACITY,
                    tight.reserve(NEXT).fault().orElseThrow().code());
            assertTrue(tight.reserve(ORIGIN).isAvailable(),
                    "an already-active sector is not a new activation");
        }

        @Test
        @DisplayName("a reservation for a sector the layout does not have is refused")
        void unknownSector() {
            assertEquals(SpaceFaultCode.OUTSIDE_ENVELOPE,
                    activity.reserve(new SectorIndex(99, 0, 0)).fault().orElseThrow().code());
        }

        @Test
        @DisplayName("releasing a reservation nobody holds is a safe no-op")
        void releaseWithoutReserve() {
            activity.releaseReservation(NEXT, new TickStamp(1));
            assertEquals(0, activity.reservationCount(NEXT));
        }

        @Test
        @DisplayName("drift over budget is accepted and then reported every tick")
        void driftOverBudgetIsVisible() {
            SectorActivity tight =
                    new SectorActivity(LAYOUT, new SectorPolicy(1, 8, 10L));
            assertTrue(tight.placeShip(SHIP, IN_NEXT, new TickStamp(1)).isAvailable());
            assertTrue(tight.placeShip(OTHER, IN_NEXT, new TickStamp(1)).isAvailable(),
                    "drift is a fact and must not be refused");
            assertEquals(List.of(NEXT), tight.tick(new TickStamp(1)).overCapacity());
            assertEquals(List.of(NEXT), tight.tick(new TickStamp(2)).overCapacity(),
                    "still over budget, still reported");
            assertFalse(tight.tick(new TickStamp(3)).isQuiet());
        }

        @Test
        @DisplayName("drift past the server-wide sector budget is reported every tick too")
        void serverBudgetOverrunIsVisible() {
            // A review pointed out that the count which actually maps to chunk tickets was the one
            // nothing reported: reserve enforced it, and reserve is only reachable from a
            // transition, which on the qualified engine can never commit.
            SectorActivity tight = new SectorActivity(LAYOUT, new SectorPolicy(8, 2, 10L));
            tight.placeShip(SHIP, IN_ORIGIN, new TickStamp(1));
            tight.placeShip(OTHER, IN_NEXT, new TickStamp(1));
            assertFalse(tight.tick(new TickStamp(1)).overSectorBudget());
            tight.placeShip(new ShipKey(3), new WorldPoint(2_000_000, 64, 0), new TickStamp(2));
            SectorTickResult over = tight.tick(new TickStamp(2));
            assertTrue(over.overSectorBudget());
            assertEquals(3, over.activeSectors());
            assertTrue(tight.tick(new TickStamp(3)).overSectorBudget(), "still over, still said");
            assertFalse(tight.tick(new TickStamp(4)).isQuiet());
        }
    }
}
