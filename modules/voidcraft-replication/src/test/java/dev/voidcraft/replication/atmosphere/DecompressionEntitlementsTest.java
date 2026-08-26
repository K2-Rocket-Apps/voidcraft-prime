package dev.voidcraft.replication.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.domain.ship.ProximityVerdict;
import dev.voidcraft.domain.ship.ShipProximityPort;
import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.domain.station.StationRegistry;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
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
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The P9 entitlement rule itself, away from the Fabric server it used to be welded to.
 *
 * <p>"Which seated crew member may be told a compartment is venting" is a role decision, and it was
 * previously expressible only inside a class that needs a {@code MinecraftServer} to construct. It
 * is now a pure function of the station sessions and who is online, which is what lets Issue #31's
 * cascade replicate through the same rule the dedicated server applies rather than a restatement
 * of it.
 */
class DecompressionEntitlementsTest {

    private static final ShipKey SHIP = new ShipKey(31L);
    private static final ShipHandle HANDLE = new ShipHandle(SHIP, ShipEpoch.INITIAL);
    private static final TickStamp TICK = new TickStamp(1L);

    private StationRegistry stations;
    private StationProtocol protocol;

    @BeforeEach
    void setUp() {
        stations = new StationRegistry();
        protocol = new StationProtocol(
                stations, StationPolicy.standard(), StationPermissions.standard(), everyoneIsSeated());
        protocol.observe(HANDLE);
    }

    @Test
    @DisplayName("a seated Damage Control operator who is online is the entitled observer")
    void damageControlSeatIsEntitled() {
        ActorKey chief = new ActorKey(7L);
        seat(chief, StationRoles.DAMAGE_CONTROL, new BlockCell(0, 0, 0), 100L);

        List<DecompressionReplicationCoordinator.Observer> observers =
                DecompressionEntitlements.observersOf(protocol, SHIP, online(chief.value()));

        assertEquals(1, observers.size(), "the one entitled seat must produce one observer");
        assertEquals(chief.value(), observers.get(0).id());
        assertEquals(ObserverRelation.OWNER, observers.get(0).relation(),
                "a seated crew member is crew, whatever else they may be");
        assertTrue(observers.get(0).damageControlPermitted());
    }

    @Test
    @DisplayName("Engineering is crew and still learns nothing: its role table grants POWER, not DAMAGE_CONTROL")
    void engineeringSeatIsNotEntitled() {
        ActorKey engineer = new ActorKey(8L);
        seat(engineer, StationRoles.ENGINEERING, new BlockCell(0, 0, 4), 200L);

        assertEquals(
                List.of(),
                DecompressionEntitlements.observersOf(protocol, SHIP, online(engineer.value())),
                "compartment interior is Damage Control's disclosure, not every crew seat's");
    }

    @Test
    @DisplayName("a Helm seat is not entitled either")
    void helmSeatIsNotEntitled() {
        ActorKey pilot = new ActorKey(9L);
        seat(pilot, StationRoles.HELM, new BlockCell(0, 0, 8), 300L);

        assertEquals(
                List.of(),
                DecompressionEntitlements.observersOf(protocol, SHIP, online(pilot.value())));
    }

    @Test
    @DisplayName("an entitled seat whose player is not online produces no observer")
    void offlineActorIsNotEntitled() {
        ActorKey chief = new ActorKey(10L);
        seat(chief, StationRoles.DAMAGE_CONTROL, new BlockCell(0, 0, 12), 400L);

        assertEquals(
                List.of(),
                DecompressionEntitlements.observersOf(protocol, SHIP, online()),
                "a session that outlives its connection must not be delivered to");
    }

    @Test
    @DisplayName("closing the session removes the entitlement on the same tick")
    void closedSessionIsNotEntitled() {
        ActorKey chief = new ActorKey(11L);
        SessionKey key = seat(chief, StationRoles.DAMAGE_CONTROL, new BlockCell(0, 0, 16), 500L);
        assertEquals(1,
                DecompressionEntitlements.observersOf(protocol, SHIP, online(chief.value())).size());

        protocol.closeSession(key, TICK);

        assertEquals(
                List.of(),
                DecompressionEntitlements.observersOf(protocol, SHIP, online(chief.value())),
                "leaving the seat must revoke the disclosure, not merely stop refreshing it");
    }

    private SessionKey seat(ActorKey actor, StationRole role, BlockCell cell, long sessionId) {
        StationDescriptor station =
                stations.bind(SHIP, role, cell, ControlSharing.EXCLUSIVE, TICK);
        SessionKey key = new SessionKey(sessionId, 1);
        protocol.openSession(key, actor, HANDLE, station.id(), StationAccessMode.PHYSICAL, TICK)
                .orElseThrow();
        return key;
    }

    private static java.util.function.LongPredicate online(long... ids) {
        Set<Long> present = new java.util.LinkedHashSet<>();
        for (long id : ids) {
            present.add(id);
        }
        return present::contains;
    }

    private static ShipProximityPort everyoneIsSeated() {
        return query -> ShipResult.of(ProximityVerdict.WITHIN);
    }
}
