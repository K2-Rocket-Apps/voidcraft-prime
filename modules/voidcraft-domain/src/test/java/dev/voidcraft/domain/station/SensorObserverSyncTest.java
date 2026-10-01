package dev.voidcraft.domain.station;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.ObserverDirectory;
import dev.voidcraft.domain.sensor.SensorObserverSync;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.KnowledgeBudget;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.SharePolicy;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationPolicy;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #35: knowledge belongs to a seat, and the seat set is the session set.
 */
class SensorObserverSyncTest {

    private static final ShipKey SHIP = new ShipKey(41L);
    private static final ShipHandle HANDLE = new ShipHandle(SHIP, ShipEpoch.INITIAL);
    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    private static final TickStamp TICK = new TickStamp(100L);

    private static final BlockCell SCIENCE_CELL = new BlockCell(0, 0, 0);
    private static final BlockCell TACTICAL_CELL = new BlockCell(2, 0, 0);

    private StationRegistry stations;
    private StationTestSupport.MovableCrew crew;
    private StationProtocol protocol;
    private KnowledgeLedger ledger;
    private SensorObserverSync sync;
    private List<ObserverId> retired;
    private StationDescriptor scienceStation;
    private StationDescriptor tacticalStation;

    @BeforeEach
    void setUp() {
        stations = new StationRegistry();
        crew = new StationTestSupport.MovableCrew();
        protocol = new StationProtocol(
                stations, StationPolicy.standard(), StationPermissions.standard(), crew);
        protocol.observe(HANDLE);
        scienceStation = stations.bind(
                SHIP, StationRoles.SCIENCE, SCIENCE_CELL, ControlSharing.SHARED, TICK);
        tacticalStation = stations.bind(
                SHIP, StationRoles.TACTICAL, TACTICAL_CELL, ControlSharing.SHARED, TICK);
        ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, DecayPolicy.DEFAULT);
        retired = new ArrayList<>();
        sync = new SensorObserverSync(
                ledger, protocol, new SingleShipDirectory(), SharePolicy.CREW);
        sync.addRetirementHook(retired::add);
    }

    private void seat(long session, long actor, StationDescriptor station) {
        crew.place(new ActorKey(actor),
                station.id().equals(scienceStation.id()) ? SCIENCE_CELL : TACTICAL_CELL);
        protocol.openSession(
                new SessionKey(session, 1L), new ActorKey(actor), HANDLE, station.id(),
                StationAccessMode.PHYSICAL, TICK).orElseThrow();
    }

    @Test
    @DisplayName("sitting down makes a crew member an observer with an empty contact set")
    void seatingRegistersAnObserver() {
        seat(1L, 7L, scienceStation);
        assertEquals(1, sync.sync(TICK));
        ObserverContext context =
                ledger.knowledgeOf(new ObserverId(1L)).orElseThrow().context();
        assertEquals(new ActorKey(7L), context.actor());
        assertEquals(StationRoles.SCIENCE, context.role());
        assertTrue(context.grants().contains(dev.voidcraft.model.station.CommandDomain.SENSORS));
    }

    @Test
    @DisplayName("task #53: a server seat in a player's name is an observer, and says it is a server seat")
    void serverSeatsAreObserversWithNoScreen() {
        seat(1L, 7L, tacticalStation);
        // ENGAGE ALL's Tactical seat, beside the player and in their name.
        protocol.openSession(new SessionKey(2L, 1L), new ActorKey(7L), HANDLE, tacticalStation.id(),
                StationAccessMode.SERVER, TICK).orElseThrow();
        assertEquals(2, sync.sync(TICK));
        assertTrue(ledger.knowledgeOf(new ObserverId(2L)).isPresent(), "its crew decides from what it knows");
        assertTrue(sync.serverSeat(new ObserverId(2L)));
        assertFalse(sync.serverSeat(new ObserverId(1L)), "the player's own seat has a screen");
        assertFalse(sync.serverSeat(new ObserverId(3L)), "nor is a seat nobody holds a server seat");
    }

    @Test
    @DisplayName("a second sync with nothing changed changes nothing")
    void syncIsIdempotent() {
        seat(1L, 7L, scienceStation);
        assertEquals(1, sync.sync(TICK));
        assertEquals(0, sync.sync(new TickStamp(101L)));
    }

    @Test
    @DisplayName("standing up retires the observer and clears everything keyed by it")
    void closingASessionRetiresTheObserver() {
        seat(1L, 7L, scienceStation);
        sync.sync(TICK);
        protocol.closeSession(new SessionKey(1L, 1L), new TickStamp(101L));
        assertEquals(1, sync.sync(new TickStamp(101L)));
        assertTrue(ledger.knowledgeOf(new ObserverId(1L)).isEmpty());
        assertEquals(List.of(new ObserverId(1L)), retired);
    }

    @Test
    @DisplayName("moving to another console is a new seat, not the same knowledge somewhere else")
    void reseatingIsANewObserver() {
        seat(1L, 7L, scienceStation);
        sync.sync(TICK);
        protocol.closeSession(new SessionKey(1L, 1L), new TickStamp(101L));
        seat(2L, 7L, tacticalStation);
        sync.sync(new TickStamp(102L));
        assertTrue(ledger.knowledgeOf(new ObserverId(1L)).isEmpty(),
                "the Science seat's knowledge must not survive standing up");
        assertEquals(StationRoles.TACTICAL,
                ledger.knowledgeOf(new ObserverId(2L)).orElseThrow().context().role());
    }

    @Test
    @DisplayName("two crew at two consoles are two observers")
    void eachSeatIsItsOwnObserver() {
        seat(1L, 7L, scienceStation);
        seat(2L, 8L, tacticalStation);
        assertEquals(2, sync.sync(TICK));
        assertEquals(2, sync.size());
        assertEquals(2, ledger.all().size());
    }

    /**
     * The defect this covers: the command path used to resolve an observer by actor and ship, and
     * nothing stops one player holding two open sessions at two consoles within proximity. A
     * Tactical command from a player also seated at Science therefore resolved to whichever seat
     * the ledger iterated first — evaluated against the wrong seat's knowledge and entitlement, and
     * filing its designation under an observer that standing up from Tactical would never retire.
     */
    @Test
    @DisplayName("one player at two consoles is two seats, and a command resolves to the right one")
    void aCommandResolvesToTheSeatItCameFrom() {
        seat(1L, 7L, scienceStation);
        seat(2L, 7L, tacticalStation);
        sync.sync(TICK);
        ObserverDirectory directory = ObserverDirectory.ofLedger(ledger);

        StationSession atScience = protocol.session(new SessionKey(1L, 1L)).orElseThrow();
        StationSession atTactical = protocol.session(new SessionKey(2L, 1L)).orElseThrow();
        assertEquals(StationRoles.SCIENCE,
                directory.observerFor(atScience).orElseThrow().role());
        assertEquals(StationRoles.TACTICAL,
                directory.observerFor(atTactical).orElseThrow().role());
        assertEquals(new ObserverId(2L), directory.observerFor(atTactical).orElseThrow().id());
    }

    @Test
    @DisplayName("a session whose seat the ledger does not know resolves to no observer")
    void anUnregisteredSeatResolvesToNothing() {
        seat(1L, 7L, scienceStation);
        StationSession session = protocol.session(new SessionKey(1L, 1L)).orElseThrow();
        assertTrue(ObserverDirectory.ofLedger(ledger).observerFor(session).isEmpty(),
                "nothing is registered until the sync runs");
    }

    @Test
    @DisplayName("an observer nobody is seated as never exists in the first place")
    void anEmptyBridgeRegistersNobody() {
        assertEquals(0, sync.sync(TICK));
        assertTrue(ledger.all().isEmpty());
        assertFalse(retired.contains(new ObserverId(1L)));
    }

    /** The one active ship this suite works with, behind the same port production uses. */
    private static final class SingleShipDirectory
            implements dev.voidcraft.domain.ship.ShipDirectory {

        @Override
        public dev.voidcraft.model.fault.ShipResult<ShipHandle> resolve(ShipKey ship) {
            return dev.voidcraft.model.fault.ShipResult.of(HANDLE);
        }

        @Override
        public dev.voidcraft.model.fault.ShipResult<
                dev.voidcraft.model.ship.ShipLifecycleState> stateOf(ShipKey ship) {
            return dev.voidcraft.model.fault.ShipResult.of(
                    dev.voidcraft.model.ship.ShipLifecycleState.ACTIVE);
        }

        @Override
        public java.util.Set<ShipHandle> activeShips() {
            return java.util.Set.of(HANDLE);
        }
    }
}
