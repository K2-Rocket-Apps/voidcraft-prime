package dev.voidcraft.application.station;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.ship.ProximityVerdict;
import dev.voidcraft.domain.ship.ShipLocatorPort;
import dev.voidcraft.domain.ship.ShipProximityPort;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.station.AdmittedCommand;
import dev.voidcraft.domain.station.StationCommandBus;
import dev.voidcraft.domain.station.StationCommandHandler;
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
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipBlockSite;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.ControlLease;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationBinding;
import dev.voidcraft.model.station.StationBindingDiagnosis;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationFault;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationPolicy;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.station.StationSeat;
import dev.voidcraft.model.station.StationSeatDisposition;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The physical Helm/Engineering console binding, against a ship whose shipyard coordinates are
 * nowhere near its world coordinates.
 *
 * <p><b>This is the regression suite for a defect that shipped.</b> A console placed on a real
 * Valkyrien Skies ship rendered correctly and did nothing at all when right-clicked, because the
 * block entity built a {@link WorldPoint} out of its own stored {@code BlockPos} and asked the
 * world-space locator about it. A block that belongs to a ship is not stored at the ship's world
 * position: the level keeps it in the ship's own authoring region, tens of millions of blocks away.
 * So the query matched nothing, binding silently returned, {@code onUse} tripped its
 * {@code station.isEmpty()} guard, and no menu opened.
 *
 * <p>The fixture below reproduces that geometry rather than approximating it. The shipyard anchor
 * is the value a live run against the qualified Valkyrien Skies jar reported for the test fixture
 * — {@code (-28669955, 128, 12290044)} — and the ship floats near {@code x = 1997}, rotated a
 * quarter turn about +Y so that no axis-aligned coincidence can make a world-space reading work by
 * accident. {@link #worldSpaceLookupOfAStoredPositionFindsNothing} pins the old path's failure
 * explicitly, so this suite fails on the old implementation for the stated reason rather than by
 * happening to.
 */
class PhysicalStationBindingTest {

    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    private static final ShipKey SHIP_KEY = new ShipKey(1);
    private static final ActorKey PILOT = new ActorKey(9);

    /**
     * The shipyard region the level actually stores this ship's blocks in.
     *
     * <p>Measured, not invented: {@code VsShipAdapter} records this exact minimum for the live
     * 7x7 plate fixture, and the distance from the world anchor is the whole point of the test.
     */
    private static final BlockCell SHIPYARD_MIN = new BlockCell(-28669955, 128, 12290044);

    /** Where the console sits on the ship: a cell of the shipyard region, not of the world. */
    private static final BlockCell CONSOLE_CELL = SHIPYARD_MIN.offset(3, 0, 4);

    /** A second cell, for the Engineering console. */
    private static final BlockCell ENGINEERING_CELL = SHIPYARD_MIN.offset(5, 0, 4);

    /** The chunk-claim-sized region the level's block lookup answers for. */
    private static final BlockRegion CLAIM =
            BlockRegion.between(SHIPYARD_MIN, SHIPYARD_MIN.offset(15, 15, 15));

    private StationRegistry stations;
    private StationProtocol protocol;
    private StationGateway gateway;
    private ShipHandle ship;
    private MovingShip world;
    private long tick = 1L;

    /**
     * A ship the test can move and unload, exposing both locator lookups the way the live adapter
     * does: the world-space one narrows by the ship's current world volume, and the placed-block
     * one answers straight out of the shipyard claim.
     */
    private static final class MovingShip {

        private ShipFrame frame;
        private boolean frameReadable = true;
        private final ShipHandle handle;

        MovingShip(ShipHandle handle, ShipFrame frame) {
            this.handle = handle;
            this.frame = frame;
        }

        void moveTo(WorldPoint worldAnchor, Rotation rotation) {
            frame = new ShipFrame(
                    frame.dimension(), frame.modelAnchor(), worldAnchor, rotation, 1.0);
        }

        void withholdFrame() {
            frameReadable = false;
        }
    }

    @BeforeEach
    void setUp() {
        ship = new ShipHandle(SHIP_KEY, ShipEpoch.INITIAL);
        // Anchored at the shipyard minimum and floating near the world origin, a quarter turn about
        // +Y. Model and world are 28 million blocks apart on x alone.
        world = new MovingShip(ship, new ShipFrame(
                OVERWORLD,
                SHIPYARD_MIN.centreInModel(),
                new WorldPoint(1997.5, 70.5, 300.5),
                Rotation.ofAxisAngle(0.0, 1.0, 0.0, Math.PI / 2),
                1.0));

        stations = new StationRegistry();
        ShipProximityPort proximity = query -> ShipResult.of(ProximityVerdict.WITHIN);
        protocol = new StationProtocol(
                stations, StationPolicy.standard(), StationPermissions.standard(), proximity);
        protocol.observe(ship);
        StationCommandBus bus = new StationCommandBus(protocol, StationCommandKinds.registered());
        for (StationCommandKind kind : StationCommandKinds.registered()) {
            bus.register(new StationCommandHandler() {
                @Override
                public StationCommandKind kind() {
                    return kind;
                }

                @Override
                public boolean accepts(CommandPayload payload, CommandTarget target) {
                    return true;
                }

                @Override
                public Optional<StationFault> apply(AdmittedCommand command) {
                    return Optional.empty();
                }
            });
        }
        bus.start();

        gateway = new StationGateway(stations, protocol, bus, new Locator(), new State());
    }

    /** The world-space lookup, narrowed by the ship's world volume exactly as the live one is. */
    private final class Locator implements ShipLocatorPort {

        @Override
        public Optional<ShipHandle> shipManagingChunkAt(DimensionKey dimension, WorldPoint point) {
            if (!dimension.equals(OVERWORLD)) {
                return Optional.empty();
            }
            BlockCell cell = world.frame.toModel(point).containingCell();
            return CLAIM.contains(cell) ? Optional.of(ship) : Optional.empty();
        }

        @Override
        public Optional<ShipBlockSite> shipOwningPlacedBlock(DimensionKey dimension, BlockCell placement) {
            if (!dimension.equals(OVERWORLD) || !CLAIM.contains(placement)) {
                return Optional.empty();
            }
            return Optional.of(new ShipBlockSite(ship, placement));
        }

        @Override
        public ShipResult<List<ShipHandle>> shipsIntersecting(WorldAabb box) {
            return ShipResult.of(List.of(ship));
        }

        @Override
        public double maxIntersectionEdgeMetres() {
            return 256.0;
        }
    }

    private final class State implements ShipStatePort {

        @Override
        public ShipResult<ShipFrame> frameOf(ShipHandle queried) {
            return world.frameReadable
                    ? ShipResult.of(world.frame)
                    : ShipResult.unavailable(ShipFault.of(FaultCode.SHIP_NOT_LOADED, queried));
        }

        @Override
        public ShipResult<ShipKinematics> kinematicsOf(ShipHandle queried) {
            return ShipResult.unavailable(ShipFault.of(FaultCode.PHYSICS_VIEW_UNAVAILABLE));
        }
    }

    @Test
    @DisplayName("the old world-point reading of a stored console position finds no ship at all")
    void worldSpaceLookupOfAStoredPositionFindsNothing() {
        // Exactly what the shipped block entity did: treat the block's own stored position as a
        // world coordinate, offset to the block centre, and ask the world-space locator.
        WorldPoint asIfItWereWorldSpace = new WorldPoint(
                CONSOLE_CELL.x() + 0.5, CONSOLE_CELL.y() + 0.5, CONSOLE_CELL.z() + 0.5);
        assertTrue(gateway.shipAt(OVERWORLD, asIfItWereWorldSpace).isEmpty(),
                "a stored shipyard position read as a world point matches no ship — this is the"
                        + " defect, and every assertion below would fail with it in place");

        // And the world position the ship is actually rendered at is nowhere near the stored one,
        // so the two readings cannot be accidentally interchangeable.
        WorldPoint renderedAt = world.frame.toWorld(CONSOLE_CELL.centreInModel());
        assertTrue(Math.abs(renderedAt.x() - CONSOLE_CELL.x()) > 1.0e6,
                "the console renders 28 million blocks from where the level stores it");
        assertEquals(Optional.of(ship), gateway.shipAt(OVERWORLD, renderedAt),
                "the world-space lookup still works for a genuine world point");
    }

    @Test
    @DisplayName("a Helm console on a translated, rotated ship binds and opens its menu")
    void helmConsoleBindsSeatsAndLeases() {
        PhysicalStationHost helm =
                new PhysicalStationHost(StationRoles.HELM, ControlSharing.EXCLUSIVE);

        StationBinding binding = helm.bind(gateway, OVERWORLD, CONSOLE_CELL, stamp());
        assertEquals(StationBindingDiagnosis.BOUND, binding.diagnosis());
        StationDescriptor station = binding.station().orElseThrow();
        assertEquals(StationRoles.HELM, station.role());
        assertEquals(CONSOLE_CELL, station.cell(), "the station is indexed at the ship-local cell");
        assertEquals(Optional.of(SHIP_KEY), helm.ship());

        // What a right-click does. Seated means the block entity calls openMenu; everything else
        // means it returns false and opens nothing.
        StationSeat seat = helm.seat(gateway, PILOT, OVERWORLD, CONSOLE_CELL, stamp());
        assertEquals(StationSeatDisposition.SEATED, seat.disposition());
        assertTrue(seat.isSeated(), "right-clicking Helm opens its menu");

        // And the lease is the real one the station protocol issued, held by this operator.
        SessionKey session = seat.session().orElseThrow();
        List<ControlLease> leases = protocol.leasesAt(station.id());
        assertEquals(1, leases.size(), "exactly one real control lease exists at this station");
        assertEquals(PILOT, leases.get(0).actor());
        assertEquals(session, leases.get(0).holder());
        assertEquals(Optional.of(session), helm.sessionOf(PILOT));

        assertTrue(helm.leave(gateway, PILOT, stamp()));
        assertTrue(protocol.leasesAt(station.id()).isEmpty(), "leaving releases the real lease");
    }

    @Test
    @DisplayName("an Engineering console on the same ship binds and leases independently")
    void engineeringConsoleBindsSeatsAndLeases() {
        PhysicalStationHost engineering =
                new PhysicalStationHost(StationRoles.ENGINEERING, ControlSharing.SHARED);

        StationBinding binding = engineering.bind(gateway, OVERWORLD, ENGINEERING_CELL, stamp());
        assertEquals(StationBindingDiagnosis.BOUND, binding.diagnosis());
        StationDescriptor station = binding.station().orElseThrow();
        assertEquals(StationRoles.ENGINEERING, station.role());
        assertEquals(ENGINEERING_CELL, station.cell());

        StationSeat seat = engineering.seat(gateway, PILOT, OVERWORLD, ENGINEERING_CELL, stamp());
        assertEquals(StationSeatDisposition.SEATED, seat.disposition());
        List<ControlLease> leases = protocol.leasesAt(station.id());
        assertEquals(1, leases.size());
        assertEquals(PILOT, leases.get(0).actor());

        // The command surface the Engineering buttons use resolves the same live handle.
        assertEquals(Optional.of(ship),
                engineering.shipHandle(gateway, OVERWORLD, ENGINEERING_CELL));
    }

    @Test
    @DisplayName("a ship that translates and rotates does not disturb its consoles")
    void bindingSurvivesMovement() {
        PhysicalStationHost helm =
                new PhysicalStationHost(StationRoles.HELM, ControlSharing.EXCLUSIVE);
        StationDescriptor first = helm.bind(gateway, OVERWORLD, CONSOLE_CELL, stamp())
                .station().orElseThrow();

        world.moveTo(new WorldPoint(-4210.25, 190.75, 8800.5), Rotation.ofAxisAngle(0.0, 1.0, 0.0, 2.1));

        StationBinding after = helm.bind(gateway, OVERWORLD, CONSOLE_CELL, stamp());
        assertEquals(StationBindingDiagnosis.ALREADY_BOUND, after.diagnosis());
        assertEquals(first.id(), after.station().orElseThrow().id(),
                "a ship-local cell does not move when the ship does, so the station is the same one");
        assertTrue(helm.seat(gateway, PILOT, OVERWORLD, CONSOLE_CELL, stamp()).isSeated());
    }

    @Test
    @DisplayName("a console re-derives its binding after the registry loses it, as a restart does")
    void bindingRecoversAfterTheRegistryIsCleared() {
        PhysicalStationHost helm =
                new PhysicalStationHost(StationRoles.HELM, ControlSharing.EXCLUSIVE);
        StationDescriptor first = helm.bind(gateway, OVERWORLD, CONSOLE_CELL, stamp())
                .station().orElseThrow();

        // What a retirement — or a restart, which starts from an empty registry — leaves behind.
        stations.unbind(first.id(), stamp());
        assertTrue(gateway.stationAt(SHIP_KEY, CONSOLE_CELL).isEmpty());

        StationBinding rebound = helm.bind(gateway, OVERWORLD, CONSOLE_CELL, stamp());
        assertEquals(StationBindingDiagnosis.BOUND, rebound.diagnosis());
        assertNotEquals(first.id(), rebound.station().orElseThrow().id(),
                "a fresh station id, because the old one no longer exists");
        assertTrue(helm.seat(gateway, PILOT, OVERWORLD, CONSOLE_CELL, stamp()).isSeated(),
                "and the console works again without the block being replaced");
    }

    @Test
    @DisplayName("a console off any ship reports NO_OWNING_SHIP rather than failing silently")
    void offShipIsDiagnosed() {
        PhysicalStationHost helm =
                new PhysicalStationHost(StationRoles.HELM, ControlSharing.EXCLUSIVE);
        BlockCell inTheOrdinaryWorld = new BlockCell(12, 65, -40);

        StationBinding binding = helm.bind(gateway, OVERWORLD, inTheOrdinaryWorld, stamp());
        assertEquals(StationBindingDiagnosis.NO_OWNING_SHIP, binding.diagnosis());
        assertFalse(binding.isBound());

        StationSeat seat = helm.seat(gateway, PILOT, OVERWORLD, inTheOrdinaryWorld, stamp());
        assertEquals(StationSeatDisposition.NOT_BOUND, seat.disposition());
    }

    @Test
    @DisplayName("a ship whose frame cannot be read reports SHIP_FRAME_UNAVAILABLE, not absence")
    void unreadableFrameIsDiagnosedSeparately() {
        PhysicalStationHost helm =
                new PhysicalStationHost(StationRoles.HELM, ControlSharing.EXCLUSIVE);
        world.withholdFrame();

        StationBinding binding = helm.bind(gateway, OVERWORLD, CONSOLE_CELL, stamp());
        assertEquals(StationBindingDiagnosis.SHIP_FRAME_UNAVAILABLE, binding.diagnosis());
        assertEquals(Optional.of(ship), binding.ship(),
                "the ship was resolved; only its placement was not");
        assertEquals(Optional.of(CONSOLE_CELL), binding.cell());
    }

    @Test
    @DisplayName("a cell already carrying another role's station reports STATION_CELL_CONFLICT")
    void conflictingCellIsDiagnosed() {
        stations.bind(
                SHIP_KEY, StationRoles.ENGINEERING, CONSOLE_CELL, ControlSharing.SHARED, stamp());

        PhysicalStationHost helm =
                new PhysicalStationHost(StationRoles.HELM, ControlSharing.EXCLUSIVE);
        StationBinding binding = helm.bind(gateway, OVERWORLD, CONSOLE_CELL, stamp());

        assertEquals(StationBindingDiagnosis.STATION_CELL_CONFLICT, binding.diagnosis());
        assertFalse(binding.isBound());
        assertEquals(Optional.of(CONSOLE_CELL), binding.cell());
    }

    @Test
    @DisplayName("a lease another operator holds is reported as LEASE_REFUSED, with the code")
    void leaseRefusalIsDiagnosed() {
        PhysicalStationHost helm =
                new PhysicalStationHost(StationRoles.HELM, ControlSharing.EXCLUSIVE);
        helm.bind(gateway, OVERWORLD, CONSOLE_CELL, stamp());
        assertTrue(helm.seat(gateway, PILOT, OVERWORLD, CONSOLE_CELL, stamp()).isSeated());

        ActorKey stowaway = new ActorKey(77);
        StationSeat refused = helm.seat(gateway, stowaway, OVERWORLD, CONSOLE_CELL, stamp());

        assertEquals(StationSeatDisposition.LEASE_REFUSED, refused.disposition());
        assertTrue(refused.refusal().isPresent(), "the protocol's own fault code is carried out");
        assertFalse(refused.isSeated(), "and no menu opens");
    }

    @Test
    @DisplayName("breaking a console unbinds its station and frees the cell")
    void breakingTheBlockUnbinds() {
        PhysicalStationHost helm =
                new PhysicalStationHost(StationRoles.HELM, ControlSharing.EXCLUSIVE);
        StationDescriptor station = helm.bind(gateway, OVERWORLD, CONSOLE_CELL, stamp())
                .station().orElseThrow();
        helm.seat(gateway, PILOT, OVERWORLD, CONSOLE_CELL, stamp());

        assertEquals(Optional.of(station), helm.unbind(gateway, stamp()));
        assertTrue(gateway.stationAt(SHIP_KEY, CONSOLE_CELL).isEmpty());
        assertTrue(protocol.leasesAt(station.id()).isEmpty(), "and the seated lease ended with it");
        assertTrue(helm.station().isEmpty());
    }

    private TickStamp stamp() {
        return new TickStamp(tick++);
    }
}
