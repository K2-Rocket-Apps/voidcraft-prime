package dev.voidcraft.application.station;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.ship.ProximityQuery;
import dev.voidcraft.domain.ship.ProximityVerdict;
import dev.voidcraft.domain.ship.ShipLocatorPort;
import dev.voidcraft.domain.ship.ShipProximityPort;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.station.StationCommandBus;
import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.domain.station.StationRegistry;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipFault;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipBlockSite;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.ControlLease;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationPolicy;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #19: the whole gateway a Fabric transport module is allowed to touch — ship/cell
 * resolution, binding, sessions, leases, and command submission — end to end against real
 * domain wiring.
 */
class StationGatewayTest {

    private static final ShipKey SHIP_KEY = new ShipKey(1);
    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    private static final ActorKey CHIEF = new ActorKey(9);

    private StationGateway gateway;
    private ShipHandle ship;
    private long tick = 1L;

    @BeforeEach
    void setUp() {
        ShipHandle handle = new ShipHandle(SHIP_KEY, ShipEpoch.INITIAL);
        ship = handle;
        StationRegistry stations = new StationRegistry();
        ShipProximityPort proximity = query ->
                ShipResult.of(query.actor().equals(CHIEF) ? ProximityVerdict.WITHIN : ProximityVerdict.OUT_OF_RANGE);
        StationProtocol protocol = new StationProtocol(
                stations, StationPolicy.standard(), StationPermissions.standard(), proximity);
        protocol.observe(handle);
        StationCommandBus bus = new StationCommandBus(protocol, StationCommandKinds.registered());
        for (var kind : StationCommandKinds.registered()) {
            bus.register(new dev.voidcraft.domain.station.StationCommandHandler() {
                @Override
                public dev.voidcraft.model.station.StationCommandKind kind() {
                    return kind;
                }

                @Override
                public boolean accepts(CommandPayload payload, CommandTarget target) {
                    return true;
                }

                @Override
                public Optional<dev.voidcraft.model.station.StationFault> apply(
                        dev.voidcraft.domain.station.AdmittedCommand command) {
                    return Optional.empty();
                }
            });
        }
        bus.start();

        ShipLocatorPort locator = new ShipLocatorPort() {
            @Override
            public Optional<ShipHandle> shipManagingChunkAt(DimensionKey dimension, WorldPoint point) {
                return dimension.equals(OVERWORLD) && point.x() >= 0 && point.x() < 10
                        ? Optional.of(handle)
                        : Optional.empty();
            }

            @Override
            public Optional<ShipBlockSite> shipOwningPlacedBlock(
                    DimensionKey dimension, BlockCell placement) {
                return dimension.equals(OVERWORLD) && placement.x() >= 0 && placement.x() < 10
                        ? Optional.of(new ShipBlockSite(handle, placement))
                        : Optional.empty();
            }

            @Override
            public ShipResult<List<ShipHandle>> shipsIntersecting(WorldAabb box) {
                return ShipResult.of(List.of(handle));
            }

            @Override
            public double maxIntersectionEdgeMetres() {
                return 256.0;
            }
        };
        ShipStatePort state = new ShipStatePort() {
            @Override
            public ShipResult<ShipFrame> frameOf(ShipHandle queried) {
                return ShipResult.of(new ShipFrame(
                        OVERWORLD, ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 1.0));
            }

            @Override
            public ShipResult<ShipKinematics> kinematicsOf(ShipHandle queried) {
                return ShipResult.unavailable(ShipFault.of(FaultCode.PHYSICS_VIEW_UNAVAILABLE));
            }
        };

        gateway = new StationGateway(stations, protocol, bus, locator, state);
    }

    @Test
    @DisplayName("a world position aboard the ship resolves to a ship-local cell")
    void resolvesShipAndCell() {
        Optional<ShipHandle> located = gateway.shipAt(OVERWORLD, new WorldPoint(3, 1, 2));
        assertTrue(located.isPresent());
        Optional<BlockCell> cell = gateway.cellOf(located.orElseThrow(), new WorldPoint(3, 1, 2));
        assertEquals(new BlockCell(3, 1, 2), cell.orElseThrow());
    }

    @Test
    @DisplayName("a world position off the ship resolves to nothing")
    void offShipResolvesToNothing() {
        assertTrue(gateway.shipAt(OVERWORLD, new WorldPoint(50, 1, 2)).isEmpty());
    }

    @Test
    @DisplayName("binding, seating, leasing, and submitting all really change authoritative state")
    void bindSeatLeaseAndSubmit() {
        BlockCell cell = new BlockCell(0, 0, 0);
        StationDescriptor bound = gateway
                .bindStation(SHIP_KEY, StationRoles.ENGINEERING, cell, ControlSharing.SHARED, stamp())
                .orElseThrow();
        assertEquals(Optional.of(bound), gateway.stationAt(SHIP_KEY, cell));
        assertTrue(gateway
                .bindStation(SHIP_KEY, StationRoles.ENGINEERING, cell, ControlSharing.SHARED, stamp())
                .isEmpty(), "a second bind on the same cell is refused");

        SessionKey session = new SessionKey(100, 1);
        gateway.openSession(session, CHIEF, ship, bound.id(), StationAccessMode.PHYSICAL, stamp())
                .orElseThrow();
        ControlLease lease = gateway.acquire(session, stamp()).orElseThrow();
        assertEquals(CHIEF, lease.actor());

        CommandEnvelope envelope = new CommandEnvelope(
                session, 1L, StationCommandKinds.REACTOR_SCRAM, ship, bound.id(),
                new CommandTarget.OnComponent(new dev.voidcraft.model.component.ComponentKey(1)),
                new CommandPayload.ReactorScramPayload());
        TickStamp now = stamp();
        assertEquals(CommandStatus.ACCEPTED, gateway.submit(envelope, now).status());

        assertTrue(gateway.release(session, stamp()).isAvailable());
        assertTrue(gateway.closeSession(session, stamp()));

        assertEquals(Optional.of(bound), gateway.unbindStation(bound.id(), stamp()));
        assertTrue(gateway.stationAt(SHIP_KEY, cell).isEmpty());
    }

    private TickStamp stamp() {
        return new TickStamp(tick++);
    }
}
