package dev.voidcraft.replication.station;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
import dev.voidcraft.replication.alert.ShipAlertEntitlements;
import dev.voidcraft.replication.alert.ShipAlertProjector;
import dev.voidcraft.replication.atmosphere.DecompressionEntitlements;
import dev.voidcraft.replication.tactical.FireResultCoordinator;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Task #53 (ADR-0096 D3): a server seat has no body and no screen, so no per-seat channel delivers to a player
 * from one, even when it sits in that player's name. ENGAGE ALL seats its crew at the console the player
 * ordered it from and at the Helm, in the player's name; delivered by actor as every seat is, its seats'
 * answers reached the player's console beside their own, and the console flickered between them.
 */
class ServerSeatDeliveryTest {

    private static final long PLAYER = 11L;

    private StationRegistry registry;
    private StationProtocol protocol;
    private ShipKey ship;
    private ShipHandle active;
    private long tickCounter = 1L;
    private long nextSession = 1L;
    private SessionKey playerSeat;

    @BeforeEach
    void setUp() {
        registry = new StationRegistry();
        protocol = new StationProtocol(registry, StationPolicy.standard(), StationPermissions.standard(),
                (ShipProximityPort) query -> ShipResult.of(ProximityVerdict.WITHIN));
        ship = new ShipKey(7L);
        ShipHandle untracked = new ShipHandle(ship, ShipEpoch.INITIAL);
        ShipHandle discovered = new ShipHandle(ship, untracked.epoch().next());
        active = new ShipHandle(ship, discovered.epoch().next());
        protocol.onLifecycleTransition(new ShipLifecycleTransition(discovered, active, ShipLifecycleState.DISCOVERED,
                ShipLifecycleState.ACTIVE, LifecycleReason.INDEX_BUILD_PUBLISHED, tick()));
        protocol.observe(active);
        // The player at Tactical, and ENGAGE ALL's two seats in their name: Tactical beside them, and the Helm.
        StationDescriptor tactical = bind(StationRoles.TACTICAL, new BlockCell(1, 1, 1));
        StationDescriptor helm = bind(StationRoles.HELM, new BlockCell(2, 1, 1));
        playerSeat = open(tactical, StationAccessMode.PHYSICAL);
        open(tactical, StationAccessMode.SERVER);
        open(helm, StationAccessMode.SERVER);
    }

    @Test
    @DisplayName("the firing line is answered to the player's own seat only")
    void fireResultsGoToThePlayersOwnSeat() {
        List<FireResultCoordinator.Seat> seats = FireResultCoordinator.seatsOf(protocol, ship, id -> true);

        assertEquals(List.of(new FireResultCoordinator.Seat(PLAYER, playerSeat)), seats,
                "ENGAGE ALL's Tactical seat fires in their name, and its answers replaced theirs");
    }

    @Test
    @DisplayName("ship alerts are what the player's own seat grants, not the union with the server's")
    void alertsAreThePlayersOwnSeats() {
        Map<ShipKey, List<ShipAlertProjector.Observer>> frame =
                ShipAlertEntitlements.frame(protocol, List.of(ship), Map.of(), id -> true);

        List<ShipAlertProjector.Observer> observers = frame.get(ship);
        assertEquals(1, observers.size(), observers.toString());
        assertTrue(observers.get(0).seated());
        assertFalse(observers.get(0).granted().contains(CommandDomain.FLIGHT),
                "the Helm a server seat holds in their name is not theirs to be shown");
    }

    @Test
    @DisplayName("a server seat is never a decompression observer")
    void decompressionSkipsServerSeats() {
        StationDescriptor damageControl = bind(StationRoles.DAMAGE_CONTROL, new BlockCell(3, 1, 1));
        open(damageControl, StationAccessMode.SERVER);

        assertTrue(DecompressionEntitlements.observersOf(protocol, ship, id -> true).isEmpty());
    }

    @Test
    @DisplayName("a session says whether the server holds it")
    void sessionsSayWhetherTheServerHoldsThem() {
        assertFalse(protocol.session(playerSeat).orElseThrow().serverSeat());
        assertEquals(2, protocol.sessionsOf(ship).stream().filter(session -> session.serverSeat()).count());
    }

    private StationDescriptor bind(StationRole role, BlockCell cell) {
        return registry.bind(ship, role, cell, ControlSharing.EXCLUSIVE, tick());
    }

    private SessionKey open(StationDescriptor station, StationAccessMode access) {
        SessionKey key = new SessionKey(nextSession++, 1L);
        protocol.openSession(key, new ActorKey(PLAYER), active, station.id(), access, tick()).orElseThrow();
        return key;
    }

    private TickStamp tick() {
        return new TickStamp(tickCounter++);
    }
}
