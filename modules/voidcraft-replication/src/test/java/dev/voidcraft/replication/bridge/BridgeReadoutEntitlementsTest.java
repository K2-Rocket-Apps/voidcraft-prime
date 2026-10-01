package dev.voidcraft.replication.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.domain.ship.ProximityVerdict;
import dev.voidcraft.domain.ship.ShipProximityPort;
import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.domain.station.StationRegistry;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationPolicy;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #110: which seat is owed a bridge readout, and with which domains filled in.
 *
 * <p>The rule is asserted directly rather than only through a publish loop, for the reason
 * {@code DecompressionEntitlements} states about itself: a disclosure rule reachable only through a
 * live server is a disclosure rule nothing tests.
 */
class BridgeReadoutEntitlementsTest {

    private StationRegistry registry;
    private StationProtocol protocol;
    private ShipKey ship;
    private ShipHandle active;
    private long tickCounter = 1L;
    private long nextSession = 1L;

    @BeforeEach
    void setUp() {
        registry = new StationRegistry();
        protocol = new StationProtocol(
                registry,
                StationPolicy.standard(),
                StationPermissions.standard(),
                (ShipProximityPort) query -> ShipResult.of(ProximityVerdict.WITHIN));
        ship = new ShipKey(7L);
        ShipHandle untracked = new ShipHandle(ship, ShipEpoch.INITIAL);
        ShipHandle discovered = new ShipHandle(ship, untracked.epoch().next());
        active = new ShipHandle(ship, discovered.epoch().next());
        protocol.onLifecycleTransition(new ShipLifecycleTransition(
                discovered, active, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED, tick()));
        protocol.observe(active);
    }

    @Test
    @DisplayName("each seat carries exactly the domains the server's own table grants its role")
    void domainsComeFromTheServerTable() {
        seat(11L, StationRoles.HELM, new BlockCell(1, 1, 1));
        seat(12L, StationRoles.ENGINEERING, new BlockCell(2, 1, 1));
        seat(13L, StationRoles.DAMAGE_CONTROL, new BlockCell(3, 1, 1));

        BridgeReadoutCoordinator.Observer pilot = observer(11L).orElseThrow();
        assertTrue(pilot.flightPermitted());
        assertFalse(pilot.powerPermitted());
        assertFalse(pilot.damageControlPermitted());

        BridgeReadoutCoordinator.Observer engineer = observer(12L).orElseThrow();
        assertFalse(engineer.flightPermitted());
        assertTrue(engineer.powerPermitted());
        assertFalse(engineer.damageControlPermitted(),
                "the standard table grants Engineering the POWER domain only");

        BridgeReadoutCoordinator.Observer chief = observer(13L).orElseThrow();
        assertTrue(chief.damageControlPermitted());
        assertFalse(chief.powerPermitted());
    }

    @Test
    @DisplayName("a seat is shown its own station's control state, not another seat's")
    void eachObserverCarriesItsOwnStation() {
        StationDescriptor helm = bind(StationRoles.HELM, new BlockCell(1, 1, 1));
        StationDescriptor engineering = bind(StationRoles.ENGINEERING, new BlockCell(2, 1, 1));
        open(11L, helm);
        open(12L, engineering);

        assertEquals(helm.id(), observer(11L).orElseThrow().station());
        assertEquals(engineering.id(), observer(12L).orElseThrow().station());
    }

    @Test
    @DisplayName("an offline actor's session is not an entitlement")
    void offlineSeatsAreExcluded() {
        seat(11L, StationRoles.HELM, new BlockCell(1, 1, 1));

        List<BridgeReadoutCoordinator.Observer> nobodyOnline =
                BridgeReadoutEntitlements.observersOf(protocol, ship, actor -> false);

        assertTrue(nobodyOnline.isEmpty(),
                "a session outlives the connection that opened it, and a readout must not");
    }

    @Test
    @DisplayName("a closed session is not an entitlement either")
    void closedSessionsAreExcluded() {
        seat(11L, StationRoles.HELM, new BlockCell(1, 1, 1));
        assertTrue(observer(11L).isPresent());

        protocol.disconnect(new ActorKey(11L), tick());

        assertTrue(observer(11L).isEmpty());
    }

    @Test
    @DisplayName("a seated crew member is crew, whatever domains their role is granted")
    void everySeatIsCrew() {
        seat(11L, StationRoles.SCIENCE, new BlockCell(1, 1, 1));

        BridgeReadoutCoordinator.Observer scientist = observer(11L).orElseThrow();
        assertEquals(ObserverRelation.OWNER, scientist.relation());
        assertFalse(scientist.flightPermitted());
        assertFalse(scientist.powerPermitted());
        assertFalse(scientist.damageControlPermitted(),
                "Science is granted SENSORS, so it receives the ambient level and roster and no more");
    }

    @Test
    @DisplayName("task #53: a server seat in a player's name is not a second observer for that player")
    void serverSeatsAreNotObservers() {
        // ENGAGE ALL seats its crew at the console the player sits at, in the player's name.
        StationDescriptor tactical = bind(StationRoles.TACTICAL, new BlockCell(1, 1, 1));
        StationDescriptor helm = bind(StationRoles.HELM, new BlockCell(2, 1, 1));
        open(11L, tactical);
        open(11L, tactical, StationAccessMode.SERVER);
        open(11L, helm, StationAccessMode.SERVER);

        List<BridgeReadoutCoordinator.Observer> observers =
                BridgeReadoutEntitlements.observersOf(protocol, ship, id -> true);

        assertEquals(1, observers.size(), "the player's own seat, and not the two the server holds: " + observers);
        assertEquals(tactical.id(), observers.get(0).station());
        assertFalse(observers.get(0).flightPermitted(), "and not the Helm domain a server seat in their name holds");
    }

    private Optional<BridgeReadoutCoordinator.Observer> observer(long actor) {
        return BridgeReadoutEntitlements.observersOf(protocol, ship, id -> true).stream()
                .filter(candidate -> candidate.id() == actor)
                .findFirst();
    }

    private void seat(long actor, StationRole role, BlockCell cell) {
        open(actor, bind(role, cell));
    }

    private StationDescriptor bind(StationRole role, BlockCell cell) {
        return registry.bind(ship, role, cell, ControlSharing.EXCLUSIVE, tick());
    }

    private void open(long actor, StationDescriptor station) {
        open(actor, station, StationAccessMode.PHYSICAL);
    }

    private void open(long actor, StationDescriptor station, StationAccessMode access) {
        protocol.openSession(
                new SessionKey(nextSession++, 1L),
                new ActorKey(actor),
                active,
                station.id(),
                access,
                tick()).orElseThrow();
    }

    private TickStamp tick() {
        return new TickStamp(tickCounter++);
    }
}
