package dev.voidcraft.replication.alert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.alert.ShipAlertProjection;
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
import dev.voidcraft.model.station.CommandDomain;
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
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #161: who is owed a ship's alerts, and under which scope, read from the server's own table. */
class ShipAlertEntitlementsTest {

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
    @DisplayName("a seat carries exactly its role's domains; a player standing aboard gets the HUD scope")
    void seatedAndAboard() {
        seat(11L, StationRoles.ENGINEERING, new BlockCell(1, 1, 1));
        seat(12L, StationRoles.CAPTAIN, new BlockCell(2, 1, 1));

        List<ShipAlertProjector.Observer> observers = frame(Map.of(13L, ship, 11L, ship)).get(ship);

        assertEquals(3, observers.size(), "the seated engineer standing aboard is counted once");
        ShipAlertProjector.Observer engineer = find(observers, 11L);
        assertEquals(Set.of(CommandDomain.POWER, CommandDomain.VIEWSCREEN), engineer.granted(),
                "Engineering's own domain, and the main viewer's that every bridge role holds (ADR-0078)");
        assertEquals(ShipAlertProjection.Scope.STATION, engineer.scope());
        assertEquals(ShipAlertProjection.Scope.OVERVIEW, find(observers, 12L).scope());
        ShipAlertProjector.Observer walker = find(observers, 13L);
        assertEquals(ShipAlertProjection.Scope.HUD, walker.scope());
        assertTrue(walker.granted().isEmpty());
    }

    @Test
    @DisplayName("a player aboard another ship, or offline, is owed nothing")
    void onlyThisShipsOnlineCrew() {
        seat(11L, StationRoles.HELM, new BlockCell(1, 1, 1));
        Map<Long, ShipKey> aboard = Map.of(20L, new ShipKey(99L), 21L, ship);

        Map<ShipKey, List<ShipAlertProjector.Observer>> nobodyOnline =
                ShipAlertEntitlements.frame(protocol, List.of(ship), aboard, actor -> false);
        assertTrue(nobodyOnline.get(ship).isEmpty());

        List<ShipAlertProjector.Observer> online = frame(aboard).get(ship);
        assertEquals(List.of(11L, 21L), online.stream().map(ShipAlertProjector.Observer::id).toList());
    }

    @Test
    @DisplayName("a closed session falls back to the HUD scope while the player is still aboard")
    void closedSessionIsNotASeat() {
        seat(11L, StationRoles.TACTICAL, new BlockCell(1, 1, 1));
        protocol.disconnect(new ActorKey(11L), tick());

        List<ShipAlertProjector.Observer> observers = frame(Map.of(11L, ship)).get(ship);

        assertEquals(1, observers.size());
        assertEquals(ShipAlertProjection.Scope.HUD, observers.get(0).scope());
    }

    @Test
    @DisplayName("an actor holding two seats is one observer granted both seats' domains")
    void twoSeatsAreTheUnion() {
        StationDescriptor helm = registry.bind(ship, StationRoles.HELM, new BlockCell(1, 1, 1),
                ControlSharing.EXCLUSIVE, tick());
        StationDescriptor engineering = registry.bind(ship, StationRoles.ENGINEERING, new BlockCell(2, 1, 1),
                ControlSharing.EXCLUSIVE, tick());
        protocol.openSession(new SessionKey(nextSession++, 1L), new ActorKey(11L), active, helm.id(),
                StationAccessMode.PHYSICAL, tick()).orElseThrow();
        protocol.openSession(new SessionKey(nextSession++, 1L), new ActorKey(11L), active, engineering.id(),
                StationAccessMode.PHYSICAL, tick()).orElseThrow();

        List<ShipAlertProjector.Observer> observers = frame(Map.of()).get(ship);

        assertEquals(1, observers.size());
        assertEquals(Set.of(CommandDomain.FLIGHT, CommandDomain.NAVIGATION, CommandDomain.POWER,
                CommandDomain.VIEWSCREEN), observers.get(0).granted());
    }

    private Map<ShipKey, List<ShipAlertProjector.Observer>> frame(Map<Long, ShipKey> aboard) {
        return ShipAlertEntitlements.frame(protocol, List.of(ship), aboard, actor -> true);
    }

    private static ShipAlertProjector.Observer find(List<ShipAlertProjector.Observer> observers, long id) {
        return observers.stream().filter(observer -> observer.id() == id).findFirst().orElseThrow();
    }

    private void seat(long actor, StationRole role, BlockCell cell) {
        StationDescriptor station = registry.bind(ship, role, cell, ControlSharing.EXCLUSIVE, tick());
        protocol.openSession(
                new SessionKey(nextSession++, 1L),
                new ActorKey(actor),
                active,
                station.id(),
                StationAccessMode.PHYSICAL,
                tick()).orElseThrow();
    }

    private TickStamp tick() {
        return new TickStamp(tickCounter++);
    }
}
