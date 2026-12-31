package dev.voidcraft.application.station;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
import dev.voidcraft.model.space.PlacedBlock;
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
import dev.voidcraft.model.station.StationBindingDiagnosis;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationPolicy;
import dev.voidcraft.model.station.StationRoles;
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
            public Optional<ShipBlockSite> shipOwningPlacedBlock(PlacedBlock block) {
                DimensionKey dimension = block.world();
                BlockCell placement = block.cell();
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
    @DisplayName("a placed block aboard the ship resolves to its ship-local cell")
    void resolvesShipAndCell() {
        Optional<ShipBlockSite> site = gateway.siteOfPlacedBlock(PlacedBlock.host(OVERWORLD, new BlockCell(3, 1, 2)));
        assertTrue(site.isPresent());
        assertEquals(ship, site.orElseThrow().ship());
        assertEquals(new BlockCell(3, 1, 2), site.orElseThrow().cell());
    }

    @Test
    @DisplayName("a placed block off any ship resolves to nothing")
    void offShipResolvesToNothing() {
        assertTrue(gateway.siteOfPlacedBlock(PlacedBlock.host(OVERWORLD, new BlockCell(50, 1, 2))).isEmpty());
    }

    @Test
    @DisplayName("the gateway exposes no world-point lookup for a physical block to reach for")
    void noWorldPointLookupIsReachable() {
        // A structural assertion rather than a behavioural one, and deliberately so. The shipped
        // defect was a block entity picking `shipAt(dimension, worldPoint)` off this class because
        // it was there; the fix is that it is not there any more. This fails to compile — which is
        // the point — if either method comes back.
        List<String> worldPointLookups = java.util.Arrays.stream(StationGateway.class.getMethods())
                .filter(method -> java.util.Arrays.stream(method.getParameterTypes())
                        .anyMatch(parameter -> parameter.equals(WorldPoint.class)))
                .map(java.lang.reflect.Method::getName)
                .toList();
        assertEquals(List.of(), worldPointLookups,
                "a physical block's position is ship-local; a gateway method taking a world point"
                        + " is one an author will reach for and get wrong");
    }

    @Test
    @DisplayName("binding, seating, leasing, and submitting all really change authoritative state")
    void bindSeatLeaseAndSubmit() {
        BlockCell cell = new BlockCell(0, 0, 0);
        StationDescriptor bound = gateway
                .bindPlacedStation(
                        PlacedBlock.host(OVERWORLD, cell), StationRoles.ENGINEERING, ControlSharing.SHARED, stamp())
                .station()
                .orElseThrow();
        assertEquals(Optional.of(bound), gateway.stationAt(SHIP_KEY, cell));
        assertEquals(StationBindingDiagnosis.ALREADY_BOUND, gateway
                .bindPlacedStation(
                        PlacedBlock.host(OVERWORLD, cell), StationRoles.ENGINEERING, ControlSharing.SHARED, stamp())
                .diagnosis(), "a second bind on the same cell adopts rather than duplicating");
        assertEquals(StationBindingDiagnosis.STATION_CELL_CONFLICT, gateway
                .bindPlacedStation(
                        PlacedBlock.host(OVERWORLD, cell), StationRoles.HELM, ControlSharing.EXCLUSIVE, stamp())
                .diagnosis(), "and a different role on the same cell is refused, not adopted");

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
