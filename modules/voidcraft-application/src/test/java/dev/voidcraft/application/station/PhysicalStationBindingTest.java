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
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipFault;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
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
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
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
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationPolicy;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.station.StationSeat;
import dev.voidcraft.model.station.StationSeatDisposition;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.warp.Warp;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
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
    private static final ActorKey RELIEF = new ActorKey(10);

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

    /** A third cell, for the Tactical console (Issue #135). */
    private static final BlockCell TACTICAL_CELL = SHIPYARD_MIN.offset(7, 0, 4);

    /** The chunk-claim-sized region the level's block lookup answers for. */
    private static final BlockRegion CLAIM =
            BlockRegion.between(SHIPYARD_MIN, SHIPYARD_MIN.offset(15, 15, 15));

    private StationRegistry stations;
    private StationProtocol protocol;
    private StationGateway gateway;
    private ShipHandle ship;
    private MovingShip world;
    private ProximityVerdict proximityVerdict = ProximityVerdict.WITHIN;
    private boolean proximityRefuses;
    private int worldSpaceLookups;
    private long tick = 1L;
    private ShipLifecycleState state = ShipLifecycleState.ACTIVE;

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

        void restoreFrame() {
            frameReadable = true;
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
        // Able to refuse, and to refuse the two ways the live adapter can. A stub that always
        // answers WITHIN is why the shipped VS adapter could refuse every physical session on a
        // real server — because its ActorKey was read as a Minecraft entity id — without a single
        // test noticing. See actorTheProximityPortCannotResolveIsReportedNotGuessed.
        ShipProximityPort proximity = query -> proximityRefuses
                ? ShipResult.unavailable(ShipFault.of(FaultCode.ADAPTER_CONTRACT_BROKEN, query.ship()))
                : ShipResult.of(proximityVerdict);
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
            // Counted, and the count is the real regression guard. Asserting that a world point
            // built out of a shipyard cell finds nothing only proves this fixture was written to
            // have the defect's shape; asserting that the binding path never calls this method at
            // all fails the moment anyone routes a placed block through world space again.
            worldSpaceLookups++;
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
    @DisplayName("binding and seating never consult the world-space lookup")
    void bindingNeverUsesTheWorldSpaceLookup() {
        // The fixture is faithful: this ship's stored cells really are tens of millions of blocks
        // from where it is rendered, so a world-space reading of a stored position cannot work by
        // accident here.
        WorldPoint renderedAt = world.frame.toWorld(CONSOLE_CELL.centreInModel());
        assertTrue(Math.abs(renderedAt.x() - CONSOLE_CELL.x()) > 1.0e6,
                "the console renders 28 million blocks from where the level stores it");

        PhysicalStationHost helm =
                new PhysicalStationHost(StationRoles.HELM, ControlSharing.EXCLUSIVE);
        worldSpaceLookups = 0;
        helm.bind(gateway, OVERWORLD, CONSOLE_CELL, stamp());
        helm.seat(gateway, PILOT, OVERWORLD, CONSOLE_CELL, stamp());
        helm.leave(gateway, PILOT, stamp());
        helm.unbind(gateway, OVERWORLD, CONSOLE_CELL, stamp());

        // This is the assertion that bites. The shipped implementation reached the world-space
        // locator for every one of those calls; a re-introduction of that path fails here even if
        // it somehow produced a correct answer.
        assertEquals(0, worldSpaceLookups,
                "a block the level already stores is resolved from its own cell, never from a"
                        + " world point built out of it");
    }

    @Test
    @DisplayName("a Helm console on a translated, rotated ship binds, seats, and takes the lease")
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
        assertTrue(seat.isSeated(),
                "SEATED is the exact disposition BridgeStationBlockEntity.onUse opens the menu on;"
                        + " the openMenu call itself needs a Minecraft runtime and is not covered"
                        + " here");

        // And the lease is the real one the station protocol issued, held by this operator.
        SessionKey session = seat.session().orElseThrow();
        List<ControlLease> leases = protocol.leasesAt(station.id());
        assertEquals(1, leases.size(), "exactly one real control lease exists at this station");
        assertEquals(PILOT, leases.get(0).actor());
        assertEquals(session, leases.get(0).holder());
        assertEquals(Optional.of(session), helm.sessionOf(PILOT));

        assertTrue(helm.leave(gateway, PILOT, stamp()));
        assertTrue(protocol.leasesAt(station.id()).isEmpty(), "leaving releases the real lease");
        assertTrue(helm.sessionOf(PILOT).isEmpty(), "and the console forgets the seat");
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
    @DisplayName("a Tactical console on the same ship binds, seats, and takes the lease")
    void tacticalConsoleBindsSeatsAndLeases() {
        // PhysicalStationHost, StationGateway, and StationRegistry take the role as an ordinary
        // value — PhysicalStationHost.bind/seat and StationGateway.bindPlacedStation never branch
        // on which built-in role it is — so this one Tactical run exercises exactly the code path
        // Helm and Engineering above already proved; Science, Captain, and Damage Control bind,
        // seat, and lease identically by construction, not merely by assertion.
        PhysicalStationHost tactical =
                new PhysicalStationHost(StationRoles.TACTICAL, ControlSharing.SHARED);

        StationBinding binding = tactical.bind(gateway, OVERWORLD, TACTICAL_CELL, stamp());
        assertEquals(StationBindingDiagnosis.BOUND, binding.diagnosis());
        StationDescriptor station = binding.station().orElseThrow();
        assertEquals(StationRoles.TACTICAL, station.role());
        assertEquals(TACTICAL_CELL, station.cell());

        StationSeat seat = tactical.seat(gateway, PILOT, OVERWORLD, TACTICAL_CELL, stamp());
        assertEquals(StationSeatDisposition.SEATED, seat.disposition());
        SessionKey session = seat.session().orElseThrow();
        List<ControlLease> leases = protocol.leasesAt(station.id());
        assertEquals(1, leases.size(), "exactly one real control lease exists at this station");
        assertEquals(PILOT, leases.get(0).actor());
        assertEquals(session, leases.get(0).holder());

        assertEquals(Optional.of(ship), tactical.shipHandle(gateway, OVERWORLD, TACTICAL_CELL),
                "the command surface a Tactical console's buttons use resolves the same live handle");

        assertTrue(tactical.leave(gateway, PILOT, stamp()));
        assertTrue(protocol.leasesAt(station.id()).isEmpty(), "leaving releases the real lease");
    }

    @Test
    @DisplayName("a chunk reload adopts the existing Tactical binding instead of minting a second station")
    void aFreshHostAdoptsTheExistingTacticalBinding() {
        PhysicalStationHost original =
                new PhysicalStationHost(StationRoles.TACTICAL, ControlSharing.SHARED);
        StationDescriptor first = original.bind(gateway, OVERWORLD, TACTICAL_CELL, stamp())
                .station().orElseThrow();

        // A chunk reload constructs a brand new block entity, and with it a brand new host,
        // against a registry that still holds the binding — the same steady state
        // aFreshHostAdoptsTheExistingBinding proves for Helm.
        PhysicalStationHost reloaded =
                new PhysicalStationHost(StationRoles.TACTICAL, ControlSharing.SHARED);
        StationBinding adopted = reloaded.bind(gateway, OVERWORLD, TACTICAL_CELL, stamp());

        assertEquals(StationBindingDiagnosis.ALREADY_BOUND, adopted.diagnosis());
        assertEquals(first.id(), adopted.station().orElseThrow().id(),
                "the same station, not a second one bound beside it");
        assertEquals(1, stations.stationsOf(SHIP_KEY).size(), "no station accumulated");
        assertTrue(reloaded.seat(gateway, PILOT, OVERWORLD, TACTICAL_CELL, stamp()).isSeated());
    }

    @Test
    @DisplayName("a ship that translates and rotates does not disturb its consoles")
    void bindingSurvivesMovement() {
        PhysicalStationHost helm =
                new PhysicalStationHost(StationRoles.HELM, ControlSharing.EXCLUSIVE);
        StationDescriptor first = helm.bind(gateway, OVERWORLD, CONSOLE_CELL, stamp())
                .station().orElseThrow();

        WorldPoint before = world.frame.toWorld(CONSOLE_CELL.centreInModel());
        world.moveTo(new WorldPoint(-4210.25, 190.75, 8800.5), Rotation.ofAxisAngle(0.0, 1.0, 0.0, 2.1));
        WorldPoint moved = world.frame.toWorld(CONSOLE_CELL.centreInModel());
        assertTrue(before.minus(moved).length() > 1000.0,
                "the console really is somewhere else in the world now");

        worldSpaceLookups = 0;
        StationBinding after = helm.bind(gateway, OVERWORLD, CONSOLE_CELL, stamp());
        assertEquals(StationBindingDiagnosis.ALREADY_BOUND, after.diagnosis());
        assertEquals(first.id(), after.station().orElseThrow().id(),
                "a ship-local cell does not move when the ship does, so the station is the same one");
        assertTrue(helm.seat(gateway, PILOT, OVERWORLD, CONSOLE_CELL, stamp()).isSeated());
        assertEquals(0, worldSpaceLookups,
                "and it got there without asking where in the world the ship is");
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

        assertEquals(Optional.of(station), helm.unbind(gateway, OVERWORLD, CONSOLE_CELL, stamp()));
        assertTrue(gateway.stationAt(SHIP_KEY, CONSOLE_CELL).isEmpty());
        assertTrue(protocol.leasesAt(station.id()).isEmpty(), "and the seated lease ended with it");
        assertTrue(helm.station().isEmpty());
    }

    @Test
    @DisplayName("breaking a console on a tick that refused still unbinds its station")
    void breakingWhileUnboundStillUnbinds() {
        PhysicalStationHost helm =
                new PhysicalStationHost(StationRoles.HELM, ControlSharing.EXCLUSIVE);
        StationDescriptor station = helm.bind(gateway, OVERWORLD, CONSOLE_CELL, stamp())
                .station().orElseThrow();
        assertTrue(helm.seat(gateway, PILOT, OVERWORLD, CONSOLE_CELL, stamp()).isSeated());

        // The ship's frame goes unreadable for one tick — an unload, a quiesce — and the console
        // dutifully reports it and forgets its binding. A player whose console has stopped working
        // does the obvious thing and breaks it.
        world.withholdFrame();
        assertEquals(StationBindingDiagnosis.SHIP_FRAME_UNAVAILABLE,
                helm.bind(gateway, OVERWORLD, CONSOLE_CELL, stamp()).diagnosis());
        assertTrue(helm.station().isEmpty(), "the console is not bound as far as it knows");

        assertEquals(Optional.of(station), helm.unbind(gateway, OVERWORLD, CONSOLE_CELL, stamp()),
                "unbind re-resolves rather than trusting the last tick, so the station still goes");
        assertTrue(gateway.stationAt(SHIP_KEY, CONSOLE_CELL).isEmpty(),
                "otherwise the registry keeps a station at a cell whose block no longer exists,"
                        + " and nothing in the game can ever clear it");
        assertTrue(protocol.leasesAt(station.id()).isEmpty(), "and the seated lease ended with it");

        // The cell is free again, which is the consequence that matters: a replacement console of
        // any role binds instead of reporting STATION_CELL_CONFLICT for the rest of the run.
        world.restoreFrame();
        PhysicalStationHost engineering =
                new PhysicalStationHost(StationRoles.ENGINEERING, ControlSharing.SHARED);
        assertEquals(StationBindingDiagnosis.BOUND,
                engineering.bind(gateway, OVERWORLD, CONSOLE_CELL, stamp()).diagnosis());
    }

    @Test
    @DisplayName("a chunk reload adopts the existing binding instead of minting a second station")
    void aFreshHostAdoptsTheExistingBinding() {
        PhysicalStationHost original =
                new PhysicalStationHost(StationRoles.HELM, ControlSharing.EXCLUSIVE);
        StationDescriptor first = original.bind(gateway, OVERWORLD, CONSOLE_CELL, stamp())
                .station().orElseThrow();

        // A chunk reload constructs a brand new block entity, and with it a brand new host, against
        // a registry that still holds the binding. This is the steady state of the whole design.
        PhysicalStationHost reloaded =
                new PhysicalStationHost(StationRoles.HELM, ControlSharing.EXCLUSIVE);
        StationBinding adopted = reloaded.bind(gateway, OVERWORLD, CONSOLE_CELL, stamp());

        assertEquals(StationBindingDiagnosis.ALREADY_BOUND, adopted.diagnosis());
        assertEquals(first.id(), adopted.station().orElseThrow().id(),
                "the same station, not a second one bound beside it");
        assertEquals(1, stations.stationsOf(SHIP_KEY).size(), "no station accumulated");
        assertTrue(reloaded.seat(gateway, PILOT, OVERWORLD, CONSOLE_CELL, stamp()).isSeated());
    }

    @Test
    @DisplayName("ticking a bound console for a hundred ticks binds exactly one station")
    void repeatedTicksDoNotAccumulateStations() {
        PhysicalStationHost helm =
                new PhysicalStationHost(StationRoles.HELM, ControlSharing.EXCLUSIVE);
        for (int tickIndex = 0; tickIndex < 100; tickIndex++) {
            // Half the ticks with the ship's frame withheld, so the console alternates between
            // bound and refused the way a ship crossing lifecycle states makes it.
            if (tickIndex % 2 == 0) {
                world.restoreFrame();
            } else {
                world.withholdFrame();
            }
            helm.bind(gateway, OVERWORLD, CONSOLE_CELL, stamp());
        }
        world.restoreFrame();
        helm.bind(gateway, OVERWORLD, CONSOLE_CELL, stamp());
        assertEquals(1, stations.stationsOf(SHIP_KEY).size());
    }

    @Test
    @DisplayName("leaving one console does not release the session the operator moved to")
    void leavingOneConsoleDoesNotReleaseAnother() {
        PhysicalStationHost helm =
                new PhysicalStationHost(StationRoles.HELM, ControlSharing.EXCLUSIVE);
        PhysicalStationHost engineering =
                new PhysicalStationHost(StationRoles.ENGINEERING, ControlSharing.SHARED);
        StationDescriptor helmStation = helm.bind(gateway, OVERWORLD, CONSOLE_CELL, stamp())
                .station().orElseThrow();
        StationDescriptor engineeringStation =
                engineering.bind(gateway, OVERWORLD, ENGINEERING_CELL, stamp())
                        .station().orElseThrow();

        assertTrue(helm.seat(gateway, PILOT, OVERWORLD, CONSOLE_CELL, stamp()).isSeated());
        // One session key per actor (ADR-0019 D9), so sitting at Engineering supersedes the Helm
        // session — and then Helm's menu closes, after the fact.
        assertTrue(engineering.seat(gateway, PILOT, OVERWORLD, ENGINEERING_CELL, stamp()).isSeated());
        helm.leave(gateway, PILOT, stamp());

        assertEquals(1, protocol.leasesAt(engineeringStation.id()).size(),
                "Helm's menu-close must not release the lease the operator is now holding at"
                        + " Engineering; the console would open over a dead session and every"
                        + " button would submit NOT_AUTHENTICATED");
        assertTrue(protocol.leasesAt(helmStation.id()).isEmpty());
        assertTrue(helm.sessionOf(PILOT).isEmpty(), "Helm still forgets its own seat");
    }

    @Test
    @DisplayName("an actor the proximity port cannot resolve is reported, not guessed")
    void actorTheProximityPortCannotResolveIsReportedNotGuessed() {
        PhysicalStationHost helm =
                new PhysicalStationHost(StationRoles.HELM, ControlSharing.EXCLUSIVE);
        helm.bind(gateway, OVERWORLD, CONSOLE_CELL, stamp());

        // What the shipped Valkyrien Skies adapter did for every real player: read the ActorKey as
        // a Minecraft entity id, find it beyond int range, and refuse with ADAPTER_CONTRACT_BROKEN.
        // StationProtocol collapses that to WRONG_CONTEXT, so the console bound correctly and still
        // opened nothing.
        proximityRefuses = true;
        StationSeat refused = helm.seat(gateway, PILOT, OVERWORLD, CONSOLE_CELL, stamp());
        assertEquals(StationSeatDisposition.SESSION_REFUSED, refused.disposition());
        assertEquals(Optional.of(StationFaultCode.WRONG_CONTEXT), refused.refusal());
        assertFalse(refused.isSeated());

        proximityRefuses = false;
        assertTrue(helm.seat(gateway, PILOT, OVERWORLD, CONSOLE_CELL, stamp()).isSeated());
    }

    @Test
    @DisplayName("a real UUID-derived operator key seats, and is nowhere near an entity id")
    void aUuidDerivedActorSeats() {
        PhysicalStationHost helm =
                new PhysicalStationHost(StationRoles.HELM, ControlSharing.EXCLUSIVE);
        helm.bind(gateway, OVERWORLD, CONSOLE_CELL, stamp());

        // ActorKeys.fromUuid is the only way production mints a player's key. Its values are ~2^62,
        // so anything that treats an ActorKey as a Minecraft entity id — an int — cannot resolve
        // one. Pinned here because that assumption cost a working console once already.
        ActorKey player = ActorKeys.fromUuid(
                UUID.fromString("da18fbb7-8515-4922-bbdd-e48e6c925c2b"));
        assertTrue(player.value() > Integer.MAX_VALUE,
                "a UUID-derived actor key does not fit in an entity id, and must be resolved by"
                        + " lookup rather than by cast");
        assertTrue(helm.seat(gateway, player, OVERWORLD, CONSOLE_CELL, stamp()).isSeated());
    }

    @Test
    @DisplayName("an operator standing too far away is refused, and told which refusal it was")
    void outOfRangeOperatorIsRefused() {
        PhysicalStationHost helm =
                new PhysicalStationHost(StationRoles.HELM, ControlSharing.EXCLUSIVE);
        helm.bind(gateway, OVERWORLD, CONSOLE_CELL, stamp());

        proximityVerdict = ProximityVerdict.OUT_OF_RANGE;
        StationSeat refused = helm.seat(gateway, PILOT, OVERWORLD, CONSOLE_CELL, stamp());
        assertEquals(StationSeatDisposition.SESSION_REFUSED, refused.disposition());
        assertEquals(Optional.of(StationFaultCode.WRONG_CONTEXT), refused.refusal());
    }

    @Test
    @DisplayName("a console keeps its operator's lease alive for as long as it is sat at")
    void anOpenConsoleHoldsItsLease() {
        PhysicalStationHost helm = new PhysicalStationHost(StationRoles.HELM, ControlSharing.EXCLUSIVE);
        helm.bind(gateway, OVERWORLD, CONSOLE_CELL, stamp());
        StationSeat seated = helm.seat(gateway, PILOT, OVERWORLD, CONSOLE_CELL, stamp());
        assertTrue(seated.isSeated());
        SessionKey session = seated.session().orElseThrow();
        long leaseId = gateway.acquire(session, stamp()).orElseThrow().id();

        // Well past StationPolicy.standard().leaseTimeoutTicks(), which is five seconds. The
        // pipeline runs expiry at the top of every P3, so this is exactly the sequence a pilot
        // who presses Forward once and then watches the ship produces.
        long timeout = StationPolicy.standard().leaseTimeoutTicks();
        for (long elapsed = 0; elapsed < timeout * 3; elapsed++) {
            TickStamp now = stamp();
            protocol.expire(now);
            helm.bind(gateway, OVERWORLD, CONSOLE_CELL, now);
            helm.holdSeats(gateway, now);
        }

        assertEquals(Optional.of(session), helm.sessionOf(PILOT),
                "the console must still be seating the operator it seated");
        assertEquals(
                leaseId,
                protocol.leaseOf(session).orElseThrow(
                        () -> new AssertionError("the lease lapsed underneath an open console"))
                        .id(),
                "renewing must keep the same lease rather than mint a new one, so the flight token"
                        + " it is bound to survives too");
    }

    @Test
    @DisplayName("a console whose seat died behind its back renews nothing and forgets it")
    void anUnattendedConsoleDoesNotHoldALease() {
        PhysicalStationHost helm = new PhysicalStationHost(StationRoles.HELM, ControlSharing.EXCLUSIVE);
        helm.bind(gateway, OVERWORLD, CONSOLE_CELL, stamp());
        StationSeat seated = helm.seat(gateway, PILOT, OVERWORLD, CONSOLE_CELL, stamp());
        SessionKey session = seated.session().orElseThrow();
        gateway.acquire(session, stamp()).orElseThrow();
        // The session goes away behind the console's back — a disconnect, a sweep, another console
        // superseding it. The console's own map still has the entry, so this really does reach
        // holdSeats' unknown-session branch; calling `leave` first would not, because `leave`
        // releases synchronously and empties the map before the loop ever runs.
        assertTrue(gateway.closeSession(session, stamp()));

        long timeout = StationPolicy.standard().leaseTimeoutTicks();
        for (long elapsed = 0; elapsed < timeout * 2; elapsed++) {
            TickStamp now = stamp();
            protocol.expire(now);
            helm.bind(gateway, OVERWORLD, CONSOLE_CELL, now);
            helm.holdSeats(gateway, now);
        }

        assertTrue(protocol.leaseOf(session).isEmpty(),
                "a console nobody is sat at must not keep a lease alive");
        assertTrue(helm.sessionOf(PILOT).isEmpty(),
                "and it must stop answering sessionOf for a seat that cannot answer");
    }

    @Test
    @DisplayName("a console does not renew a seat its operator has moved to another console")
    void aConsoleRenewsOnlyItsOwnSeats() {
        PhysicalStationHost helm = new PhysicalStationHost(StationRoles.HELM, ControlSharing.EXCLUSIVE);
        PhysicalStationHost engineering =
                new PhysicalStationHost(StationRoles.ENGINEERING, ControlSharing.EXCLUSIVE);
        helm.bind(gateway, OVERWORLD, CONSOLE_CELL, stamp());
        engineering.bind(gateway, OVERWORLD, ENGINEERING_CELL, stamp());

        helm.seat(gateway, PILOT, OVERWORLD, CONSOLE_CELL, stamp());
        // A physical console's session key is fixed per actor (ADR-0019 D9), so sitting down at
        // the second console supersedes the first console's session while the first console still
        // holds the same key in its own map. Renewing it there would be one console holding a
        // lease open for a seat somebody is sitting in somewhere else.
        SessionKey moved =
                engineering.seat(gateway, PILOT, OVERWORLD, ENGINEERING_CELL, stamp())
                        .session().orElseThrow();
        gateway.acquire(moved, stamp()).orElseThrow();

        long timeout = StationPolicy.standard().leaseTimeoutTicks();
        for (long elapsed = 0; elapsed < timeout * 2; elapsed++) {
            TickStamp now = stamp();
            protocol.expire(now);
            helm.bind(gateway, OVERWORLD, CONSOLE_CELL, now);
            // Only the Helm console renews. The Engineering console the operator actually moved to
            // is deliberately not ticked, so the lease can only survive if Helm wrongly renewed it.
            helm.holdSeats(gateway, now);
        }

        assertTrue(protocol.leaseOf(moved).isEmpty(),
                "the Helm console must not renew a seat that now belongs to Engineering");
    }

    @Test
    @DisplayName("an operator carried out of reach stops being renewed and loses the station")
    void anOperatorOutOfReachLosesTheLease() {
        PhysicalStationHost helm = new PhysicalStationHost(StationRoles.HELM, ControlSharing.EXCLUSIVE);
        helm.bind(gateway, OVERWORLD, CONSOLE_CELL, stamp());
        SessionKey session =
                helm.seat(gateway, PILOT, OVERWORLD, CONSOLE_CELL, stamp()).session().orElseThrow();
        gateway.acquire(session, stamp()).orElseThrow();

        // The five-second timeout was doing two jobs, and renewing unconditionally would have
        // fixed one and broken the other: a screen left open by somebody no longer at the console
        // would hold an EXCLUSIVE station against every other pilot for as long as their client
        // stayed connected. Renewal asks stage 7 the same question a command does.
        proximityVerdict = ProximityVerdict.OUT_OF_RANGE;
        long timeout = StationPolicy.standard().leaseTimeoutTicks();
        for (long elapsed = 0; elapsed < timeout * 2; elapsed++) {
            TickStamp now = stamp();
            protocol.expire(now);
            helm.bind(gateway, OVERWORLD, CONSOLE_CELL, now);
            helm.holdSeats(gateway, now);
        }

        assertTrue(protocol.leaseOf(session).isEmpty(),
                "a console must not renew a lease for an operator who is no longer at it");
    }

    @Test
    @DisplayName("a pilot still at the open Helm has it back after a warp moves the ship, once she is placed aboard")
    void aMoveOfTheShipGivesTheOpenConsoleBack() {
        PhysicalStationHost helm = seatedHelm();
        proximityVerdict = ProximityVerdict.OUT_OF_RANGE;
        moveShip();

        assertEquals(List.of(), consoleTick(helm, true), "the crew are placed after the ship");
        proximityVerdict = ProximityVerdict.WITHIN;
        assertEquals(List.of(PILOT), consoleTick(helm, true));

        SessionKey session = helm.sessionOf(PILOT).orElseThrow();
        assertEquals(helm.station(), protocol.leaseOf(session).map(lease -> lease.station()));
        assertEquals(List.of(), consoleTick(helm, true), "she is seated once");
    }

    @Test
    @DisplayName("a pilot who closed the Helm during the move is not seated again")
    void aMoveDoesNotSeatSomebodyWhoLeft() {
        PhysicalStationHost helm = seatedHelm();
        moveShip();
        assertEquals(List.of(), consoleTick(helm, false));
        assertEquals(List.of(), consoleTick(helm, true));
        assertEquals(0, protocol.leaseCount(), "nobody holds the Helm");
    }

    @Test
    @DisplayName("a session closed for any other reason is not given back")
    void onlyAMoveOfTheShipGivesASeatBack() {
        PhysicalStationHost helm = seatedHelm();
        gateway.closeSession(helm.sessionOf(PILOT).orElseThrow(), stamp());
        assertEquals(List.of(), consoleTick(helm, true));
        moveShip();
        assertEquals(List.of(), consoleTick(helm, true), "her seat ended before the ship moved");
    }

    @Test
    @DisplayName("a pilot who is never placed back within reach is given up after five seconds")
    void aCarriedSeatIsNotOwedForever() {
        PhysicalStationHost helm = seatedHelm();
        proximityVerdict = ProximityVerdict.OUT_OF_RANGE;
        moveShip();
        for (int i = 0; i <= 101; i++) {
            consoleTick(helm, true);
        }
        proximityVerdict = ProximityVerdict.WITHIN;
        assertEquals(List.of(), consoleTick(helm, true));
    }

    @Test
    @DisplayName("a warp gives the Helm back to whoever was flying, not to an open screen that had lost it")
    void aMoveGivesTheHelmBackToItsHolder() {
        PhysicalStationHost helm = seatedHelm();
        gateway.release(helm.sessionOf(PILOT).orElseThrow(), stamp());
        assertTrue(helm.seat(gateway, RELIEF, OVERWORLD, CONSOLE_CELL, stamp()).isSeated());
        consoleTick(helm, true);

        moveShip();

        assertEquals(List.of(RELIEF), consoleTick(helm, true));
        assertEquals(1, protocol.leaseCount());
    }

    @Test
    @DisplayName("somebody who takes the Helm first after a warp keeps it, and it is not taken when they leave")
    void aHelmTakenAfterTheMoveIsNotOwed() {
        PhysicalStationHost helm = seatedHelm();
        consoleTick(helm, true);
        moveShip();
        helm.bind(gateway, OVERWORLD, CONSOLE_CELL, stamp());
        assertTrue(helm.seat(gateway, RELIEF, OVERWORLD, CONSOLE_CELL, stamp()).isSeated());

        assertEquals(List.of(), consoleTick(helm, true));
        helm.leave(gateway, RELIEF, stamp());
        assertEquals(List.of(), consoleTick(helm, true));
    }

    private PhysicalStationHost seatedHelm() {
        PhysicalStationHost helm = new PhysicalStationHost(StationRoles.HELM, ControlSharing.EXCLUSIVE);
        helm.bind(gateway, OVERWORLD, CONSOLE_CELL, stamp());
        assertTrue(helm.seat(gateway, PILOT, OVERWORLD, CONSOLE_CELL, stamp()).isSeated());
        return helm;
    }

    /** What a warp's move does: the lifecycle fence ends her leases, and she comes back a later incarnation. */
    private void moveShip() {
        for (ShipLifecycleState to : List.of(ShipLifecycleState.QUIESCING, ShipLifecycleState.SUSPENDED,
                ShipLifecycleState.RECONCILING, ShipLifecycleState.ACTIVE)) {
            ShipHandle before = ship;
            ship = new ShipHandle(SHIP_KEY, before.epoch().next());
            protocol.onLifecycleTransition(new ShipLifecycleTransition(before, ship, state, to,
                    LifecycleReason.DIMENSION_CHANGED, stamp()));
            state = to;
        }
    }

    private List<ActorKey> consoleTick(PhysicalStationHost console, boolean attending) {
        TickStamp now = stamp();
        console.bind(gateway, OVERWORLD, CONSOLE_CELL, now);
        console.holdSeats(gateway, now);
        return console.reseatCarried(gateway, OVERWORLD, CONSOLE_CELL, now, actor -> attending);
    }

    // ---------------------------------------------------------------- the seat a console leaves when its screen closes

    /**
     * {@code BridgeStationBlockEntity.onUse} against the real gateway: {@link ConsoleSeatLeaves#use}, as it calls it,
     * seating the operator, and opening the menu, which first closes the menu the player already has open (vanilla's
     * {@code ServerPlayer.openMenu}); {@code oldMenuOf} is the console whose menu that was, if any.
     */
    private void use(PhysicalStationHost console, ConsoleSeatLeaves leaves, BlockCell cell, ActorKey actor,
            Optional<ConsoleSeatLeaves> oldMenuOf) {
        TickStamp now = stamp();
        assertTrue(leaves.use(actor, () -> console.seat(gateway, actor, OVERWORLD, cell, now).isSeated(), () -> {
            oldMenuOf.ifPresent(old -> old.closed(actor, now.tick()));
            return true;
        }, () -> console.sessionOf(actor).isPresent(), now.tick()), "seated");
    }

    /** One console tick: the seats whose screens closed before it are left, as the console leaves them. */
    private void leaveDue(PhysicalStationHost console, ConsoleSeatLeaves leaves) {
        TickStamp now = stamp();
        for (ActorKey actor : leaves.due(now.tick(), false)) {
            console.leave(gateway, actor, now);
        }
    }

    private CommandAcknowledgement warpEngage(PhysicalStationHost console, ActorKey actor, StationDescriptor station) {
        return gateway.submit(new CommandEnvelope(console.sessionOf(actor).orElse(PhysicalStationHost.sessionKeyOf(
                actor)), tick, StationCommandKinds.WARP_HELM, ship, station.id(), CommandTarget.NONE,
                new CommandPayload.WarpPayload(Warp.Intent.ENGAGE)), stamp());
    }

    @Test
    @DisplayName("using the Helm again while its screen is still open keeps the seat, and the next order is accepted")
    void usingTheSameConsoleAgainKeepsTheSeat() {
        // The owner's chase of 2027-01-01: his client hid the Helm's screen without closing its menu, he right-clicked
        // the Helm again, and every ENGAGE after it was refused: the old menu's close, reported while the new one
        // opened, left the seat the reopen had just given him on the next tick.
        PhysicalStationHost helm = new PhysicalStationHost(StationRoles.HELM, ControlSharing.EXCLUSIVE);
        ConsoleSeatLeaves leaves = new ConsoleSeatLeaves();
        StationDescriptor station = helm.bind(gateway, OVERWORLD, CONSOLE_CELL, stamp()).station().orElseThrow();
        use(helm, leaves, CONSOLE_CELL, PILOT, Optional.empty());
        leaveDue(helm, leaves);

        use(helm, leaves, CONSOLE_CELL, PILOT, Optional.of(leaves));
        leaveDue(helm, leaves);
        leaveDue(helm, leaves);

        assertTrue(helm.sessionOf(PILOT).isPresent(), "the seat the reopen gave is kept");
        assertEquals(1, protocol.leasesAt(station.id()).size(), "and its lease");
        CommandAcknowledgement ack = warpEngage(helm, PILOT, station);
        assertEquals(CommandStatus.ACCEPTED, ack.status(), ack::toString);
    }

    @Test
    @DisplayName("opening another console still gives the first one's seat up, and the new seat keeps its lease")
    void openingAnotherConsoleGivesTheFirstUp() {
        PhysicalStationHost helm = new PhysicalStationHost(StationRoles.HELM, ControlSharing.EXCLUSIVE);
        PhysicalStationHost engineering = new PhysicalStationHost(StationRoles.ENGINEERING, ControlSharing.SHARED);
        ConsoleSeatLeaves helmLeaves = new ConsoleSeatLeaves();
        ConsoleSeatLeaves engineeringLeaves = new ConsoleSeatLeaves();
        StationDescriptor helmStation = helm.bind(gateway, OVERWORLD, CONSOLE_CELL, stamp()).station().orElseThrow();
        StationDescriptor engineeringStation = engineering.bind(gateway, OVERWORLD, ENGINEERING_CELL, stamp())
                .station().orElseThrow();
        use(helm, helmLeaves, CONSOLE_CELL, PILOT, Optional.empty());

        // The Helm's menu closes as Engineering's opens: that close is the Helm's, not Engineering's reopen.
        use(engineering, engineeringLeaves, ENGINEERING_CELL, PILOT, Optional.of(helmLeaves));
        leaveDue(helm, helmLeaves);
        leaveDue(engineering, engineeringLeaves);
        leaveDue(helm, helmLeaves);

        assertTrue(helm.sessionOf(PILOT).isEmpty(), "the Helm forgets the seat it gave up");
        assertTrue(protocol.leasesAt(helmStation.id()).isEmpty());
        assertEquals(1, protocol.leasesAt(engineeringStation.id()).size(), "Engineering's seat is untouched");
        assertTrue(engineering.sessionOf(PILOT).isPresent());
    }

    @Test
    @DisplayName("closing the screen for good leaves the seat on the next tick, and a press before it is decided first")
    void closingForGoodLeavesOnTheNextTick() {
        PhysicalStationHost helm = new PhysicalStationHost(StationRoles.HELM, ControlSharing.EXCLUSIVE);
        ConsoleSeatLeaves leaves = new ConsoleSeatLeaves();
        StationDescriptor station = helm.bind(gateway, OVERWORLD, CONSOLE_CELL, stamp()).station().orElseThrow();
        use(helm, leaves, CONSOLE_CELL, PILOT, Optional.empty());

        // A press, then Esc, between the same two ticks: the close does not leave the seat yet.
        CommandAcknowledgement press = warpEngage(helm, PILOT, station);
        long closedAt = tick - 1;
        assertTrue(leaves.closed(PILOT, closedAt));
        assertEquals(CommandStatus.ACCEPTED, press.status(), press::toString);
        assertTrue(leaves.due(closedAt, false).isEmpty(), "not in the tick it closed in");
        assertTrue(helm.sessionOf(PILOT).isPresent(), "the press is drained under a live session");

        leaveDue(helm, leaves);
        assertTrue(helm.sessionOf(PILOT).isEmpty(), "left on the console's next tick");
        assertTrue(protocol.leasesAt(station.id()).isEmpty());
        assertTrue(leaves.isEmpty());
    }

    @Test
    @DisplayName("a reopen whose screen did not open leaves the seat, as a closed screen does")
    void aReopenWithNoScreenLeaves() {
        ConsoleSeatLeaves leaves = new ConsoleSeatLeaves();
        leaves.reopening(PILOT);
        leaves.seated(PILOT);
        assertFalse(leaves.closed(PILOT, 5), "the screen being replaced");
        assertTrue(leaves.reopened(PILOT, false, 5), "but nothing replaced it");
        assertEquals(List.of(PILOT), leaves.due(6, false));
        // And once the reopen is over, a close is a close again.
        assertTrue(leaves.closed(PILOT, 7));
        assertEquals(List.of(PILOT), leaves.due(7, true), "everything, when the console unloads");
    }

    private TickStamp stamp() {
        return new TickStamp(tick++);
    }
}
