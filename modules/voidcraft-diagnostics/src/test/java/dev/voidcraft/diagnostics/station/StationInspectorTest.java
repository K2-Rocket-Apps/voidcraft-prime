package dev.voidcraft.diagnostics.station;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
import dev.voidcraft.model.station.ControlLease;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationPolicy;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The bridge inspection reads retained state and agrees with the protocol.
 */
class StationInspectorTest {

    private static final ShipKey SHIP_KEY = new ShipKey(1);
    private static final ShipHandle SHIP = new ShipHandle(SHIP_KEY, ShipEpoch.INITIAL);
    private static final BlockCell BRIDGE = new BlockCell(0, 0, 0);
    private static final ActorKey PILOT = new ActorKey(7);
    private static final SessionKey PILOT_SESSION = new SessionKey(100, 1);

    private final StationRegistry stations = new StationRegistry();
    private final ShipProximityPort atTheConsole =
            query -> ShipResult.of(ProximityVerdict.WITHIN);
    private StationProtocol protocol;
    private StationInspector inspector;
    private StationDescriptor helm;
    private final TickStamp tick = new TickStamp(500);

    @BeforeEach
    void setUp() {
        protocol = new StationProtocol(
                stations, StationPolicy.standard(), StationPermissions.standard(), atTheConsole);
        protocol.observe(SHIP);
        inspector = new StationInspector(protocol, stations);
        helm = stations.bind(SHIP_KEY, StationRoles.HELM, BRIDGE, ControlSharing.EXCLUSIVE, tick);
    }

    @Test
    @DisplayName("an empty bridge inspects to its bound stations and no seats")
    void emptyBridge() {
        StationInspector.ShipInspection inspection = inspector.inspect(SHIP_KEY, tick);
        assertEquals(1, inspection.stations().size());
        assertEquals("voidcraft:helm", inspection.stations().get(0).role());
        assertEquals("0,0,0", inspection.stations().get(0).cell());
        assertEquals(0, inspection.stations().get(0).holders());
        assertTrue(inspection.stations().get(0).leaseId().isEmpty());
        assertTrue(inspection.seats().isEmpty());
        assertEquals(0, inspection.openSeats());
    }

    @Test
    @DisplayName("a held station names the same lease the protocol holds")
    void heldStationAgreesWithTheProtocol() {
        protocol.openSession(
                PILOT_SESSION, PILOT, SHIP, helm.id(), StationAccessMode.PHYSICAL, tick)
                .orElseThrow();
        ControlLease lease = protocol.acquire(PILOT_SESSION, tick).orElseThrow();
        StationInspector.ShipInspection inspection = inspector.inspect(SHIP_KEY, tick);
        assertEquals(Optional.of(lease.id()), inspection.stations().get(0).leaseId());
        assertEquals(Optional.of(PILOT.value()), inspection.stations().get(0).holderActor());
        assertEquals(
                Optional.of((long) StationPolicy.standard().leaseTimeoutTicks()),
                inspection.stations().get(0).remainingTicks());
        assertEquals(1, inspection.openSeats());
        StationInspector.SeatLine seat = inspection.seats().get(0);
        assertEquals(Optional.of(lease.id()), seat.leaseId());
        assertEquals("OPEN", seat.state());
        assertEquals("PHYSICAL", seat.access());
        assertEquals(0L, seat.idleTicks());
    }

    @Test
    @DisplayName("a suspended seat is still listed, holding nothing")
    void suspendedSeatHoldsNothing() {
        protocol.openSession(
                PILOT_SESSION, PILOT, SHIP, helm.id(), StationAccessMode.PHYSICAL, tick)
                .orElseThrow();
        protocol.acquire(PILOT_SESSION, tick);
        protocol.suspendForDeath(PILOT, tick);
        StationInspector.ShipInspection inspection = inspector.inspect(SHIP_KEY, tick);
        assertEquals(1, inspection.seats().size());
        assertEquals("SUSPENDED", inspection.seats().get(0).state());
        assertTrue(inspection.seats().get(0).leaseId().isEmpty());
        assertEquals(0, inspection.openSeats());
        assertFalse(inspection.stations().get(0).leaseId().isPresent());
    }

    @Test
    @DisplayName("idle time is reported from the session's own activity clock")
    void idleTimeIsReported() {
        protocol.openSession(
                PILOT_SESSION, PILOT, SHIP, helm.id(), StationAccessMode.PHYSICAL, tick)
                .orElseThrow();
        StationInspector.ShipInspection inspection =
                inspector.inspect(SHIP_KEY, new TickStamp(tick.tick() + 40));
        assertEquals(40L, inspection.seats().get(0).idleTicks());
    }
}
