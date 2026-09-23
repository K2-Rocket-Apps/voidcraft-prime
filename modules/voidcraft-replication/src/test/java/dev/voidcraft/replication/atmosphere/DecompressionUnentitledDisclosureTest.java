package dev.voidcraft.replication.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.atmosphere.DecompressionShipProjection;
import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.domain.atmosphere.DecompressionViewSource;
import dev.voidcraft.domain.ship.ProximityVerdict;
import dev.voidcraft.domain.ship.ShipProximityPort;
import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.domain.station.StationRegistry;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.atmosphere.DecompressionDegradeReason;
import dev.voidcraft.model.atmosphere.DecompressionShipView;
import dev.voidcraft.model.atmosphere.DecompressionSource;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.atmosphere.ConnectionId;
import dev.voidcraft.model.atmosphere.ConnectionKind;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationPolicy;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #160 acceptance criterion 6: an observer this ship's hull breach is happening to, but who
 * holds no {@code CommandDomain.DAMAGE_CONTROL} seat, must never receive anything a client-side
 * {@code DecompressionClientState} would retain.
 *
 * <p>This is the same replication boundary {@code DecompressionEntitlementsTest} and {@code
 * DecompressionProjectorTest} each already exercise in isolation — {@code
 * DecompressionEntitlements.observersOf} decides who is entitled, and {@code
 * DecompressionReplicationCoordinator} is what actually decides whether a byte reaches a given
 * observer id. This test drives both together, with a fake {@link
 * DecompressionReplicationCoordinator.Sink} standing in for the network layer that would otherwise
 * feed a real {@code DecompressionClientState.accept(...)} call on the far end: proving {@code
 * Sink.send} is never invoked for an unentitled seat is, at this boundary, exactly proving that
 * seat's client-side store stays empty, because {@code DecompressionClientState} has no other
 * writer than a received packet built from a sent payload.
 */
class DecompressionUnentitledDisclosureTest {

    private static final ShipKey SHIP = new ShipKey(90L);
    private static final ShipHandle HANDLE = new ShipHandle(SHIP, ShipEpoch.INITIAL);
    private static final TickStamp TICK = new TickStamp(1L);
    private static final ConnectionId CONNECTION = new ConnectionId(1L);

    private StationRegistry stations;
    private StationProtocol protocol;
    private final DecompressionViewSource activeBreach = ship -> Optional.of(ventingView());

    @BeforeEach
    void setUp() {
        stations = new StationRegistry();
        protocol = new StationProtocol(
                stations, StationPolicy.standard(), StationPermissions.standard(), everyoneIsSeated());
        protocol.observe(HANDLE);
    }

    @Test
    @DisplayName("a seat without Damage Control permission is never sent this ship's active breach")
    void unentitledSeatReceivesNoBreachPayload() {
        ActorKey helm = new ActorKey(41L);
        StationDescriptor station =
                stations.bind(SHIP, StationRoles.HELM, new BlockCell(0, 0, 0), ControlSharing.EXCLUSIVE, TICK);
        protocol.openSession(new SessionKey(700L, 1), helm, HANDLE, station.id(), StationAccessMode.PHYSICAL, TICK)
                .orElseThrow();

        List<DecompressionReplicationCoordinator.Observer> observers =
                DecompressionEntitlements.observersOf(protocol, SHIP, online(helm.value()));
        assertTrue(observers.isEmpty(), "a Helm seat is not Damage Control and must be entitled to nothing");

        RecordingSink sink = new RecordingSink();
        new DecompressionReplicationCoordinator().publish(
                activeBreach, Map.of(SHIP, observers), sink);

        assertTrue(sink.sentTo.isEmpty(),
                "with no entitled observer, the coordinator must never call Sink.send at all — "
                        + "there is nothing for a client-side DecompressionClientState to accept");
    }

    @Test
    @DisplayName(
            "projecting directly for an unauthorized relation yields an omitted, unavailable projection")
    void unauthorizedRelationProjectionCarriesNothing() {
        DecompressionProjector projector = new DecompressionProjector();

        DecompressionShipProjection projection =
                projector.project(activeBreach, SHIP, ObserverRelation.UNAUTHORIZED, true);

        assertFalse(projection.available(),
                "an unauthorized observer's projection must be the omitted row, not a redacted one");
        assertTrue(projection.sources().isEmpty(), "no breach location may leak into an omitted row");
        assertEquals(0L, projection.stateVersion());
        // DecompressionClientState.accept only ever stores what accept() is called with, and
        // DecompressionClientNetworking only calls it when payload.projection() is present at all
        // — an omitted/unavailable projection is exactly the case a real server never even sends,
        // so a client that receives nothing keeps DecompressionClientState.state(shipId) empty.
    }

    @Test
    @DisplayName("a Damage Control seat that later loses its session stops receiving the breach")
    void entitlementRevokedOnSessionClose() {
        ActorKey chief = new ActorKey(52L);
        StationDescriptor station = stations.bind(
                SHIP, StationRoles.DAMAGE_CONTROL, new BlockCell(0, 0, 4), ControlSharing.EXCLUSIVE, TICK);
        SessionKey session = new SessionKey(800L, 1);
        protocol.openSession(session, chief, HANDLE, station.id(), StationAccessMode.PHYSICAL, TICK)
                .orElseThrow();

        DecompressionReplicationCoordinator coordinator = new DecompressionReplicationCoordinator();
        RecordingSink sink = new RecordingSink();
        List<DecompressionReplicationCoordinator.Observer> entitledObservers =
                DecompressionEntitlements.observersOf(protocol, SHIP, online(chief.value()));
        assertEquals(1, entitledObservers.size());
        coordinator.publish(activeBreach, Map.of(SHIP, entitledObservers), sink);
        assertTrue(sink.sentTo.contains(chief.value()), "the seated Damage Control chief must receive it");

        protocol.closeSession(session, TICK);
        sink.sentTo.clear();
        sink.cleared.clear();
        List<DecompressionReplicationCoordinator.Observer> afterClose =
                DecompressionEntitlements.observersOf(protocol, SHIP, online(chief.value()));
        assertTrue(afterClose.isEmpty());
        coordinator.publish(activeBreach, Map.of(SHIP, afterClose), sink);

        assertFalse(sink.sentTo.contains(chief.value()),
                "leaving the seat must stop new breach traffic reaching this observer");
        assertTrue(sink.cleared.contains(chief.value()),
                "the coordinator must actively clear the observer's retained state, not merely stop "
                        + "refreshing it, so a client-side DecompressionClientState.clear(shipId) follows");
    }

    private static DecompressionShipView ventingView() {
        DecompressionSource source = new DecompressionSource(
                CONNECTION,
                ConnectionKind.BREACH,
                new BlockCell(4, 5, 6).centreInModel(),
                new CompartmentId(1L),
                Optional.empty(),
                true,
                2,
                90_000.0,
                1.0);
        return new DecompressionShipView(
                SHIP, new TickStamp(10L), 5L, 9L, DecompressionDegradeReason.NONE,
                List.of(source), List.of(), List.of(), List.of(), 0, false, false, false);
    }

    private static java.util.function.LongPredicate online(long... ids) {
        Set<Long> present = new HashSet<>();
        for (long id : ids) {
            present.add(id);
        }
        return present::contains;
    }

    private static ShipProximityPort everyoneIsSeated() {
        return query -> ShipResult.of(ProximityVerdict.WITHIN);
    }

    private static final class RecordingSink implements DecompressionReplicationCoordinator.Sink {
        private final List<Long> sentTo = new ArrayList<>();
        private final List<Long> cleared = new ArrayList<>();

        @Override
        public boolean send(long observerId, ShipKey ship, DecompressionShipProjection projection) {
            sentTo.add(observerId);
            return true;
        }

        @Override
        public boolean clear(long observerId, ShipKey ship) {
            cleared.add(observerId);
            return true;
        }
    }
}
