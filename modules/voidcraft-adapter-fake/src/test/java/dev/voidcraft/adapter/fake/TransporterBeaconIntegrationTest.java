package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.IncrementalComponentDiscovery;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerDiscoveryRules;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.transporter.TransportJournalPort;
import dev.voidcraft.domain.transporter.TransportOperations;
import dev.voidcraft.domain.transporter.TransportPassengerPort;
import dev.voidcraft.domain.transporter.TransporterDiscoveryRules;
import dev.voidcraft.domain.transporter.TransporterSystem;
import dev.voidcraft.domain.transporter.TransporterTypes;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.transporter.TransportAnchor;
import dev.voidcraft.model.transporter.TransportFaultCode;
import dev.voidcraft.model.transporter.TransportJournalEntry;
import dev.voidcraft.model.transporter.TransportOperationId;
import dev.voidcraft.model.transporter.TransportStage;
import dev.voidcraft.domain.transporter.TransportBeacons;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.transporter.BeaconState;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Plan section 5.9 (ADR-0152 Amendment 23), through the real discovery, power topology and allocation: a beacon placed
 * on a ship is her component, charges from her power and is landed on as one of her sites; a world beacon is landed on
 * under the station rules and runs dry; and extraction takes only the crew standing on one.
 */
class TransporterBeaconIntegrationTest {

    private static final BlockCell SUPPLY = new BlockCell(0, 9, 0);
    private static final BlockCell CONDUIT = new BlockCell(1, 9, 0);
    private static final BlockCell CORE = new BlockCell(2, 9, 0);
    /** Beacon transports are advanced operations (plan section 5.5): the installation keeps a buffer. */
    private static final BlockCell BUFFER = new BlockCell(1, 9, -1);
    private static final BlockCell PAD_A = new BlockCell(4, 9, 2);
    private static final BlockCell PAD_B = new BlockCell(4, 9, 5);
    /** A floor cell that is no pad: a landing site (ADR-0152 Amendment 7). */
    private static final BlockCell DECK = new BlockCell(7, 9, 2);
    private static final dev.voidcraft.model.block.BlockTypeId PLATE =
            new dev.voidcraft.model.block.BlockTypeId("voidcraft", "hull_plate");

    private FakeShipWorld world;
    private ShipKey ship;
    private ComponentRegistry registry;
    private PowerNetworkSystem power;
    private PowerAllocationSystem allocation;
    private IncrementalComponentDiscovery discovery;
    private TransportOperations operations;
    private final Map<UUID, ModelPoint> feet = new LinkedHashMap<>();
    private final Map<UUID, Integer> moved = new HashMap<>();
    private final Map<UUID, dev.voidcraft.model.transporter.ActorMove> arrivals = new HashMap<>();
    private final Set<UUID> suited = new HashSet<>();
    /** Whether the ship's dimension counts as space. */
    private boolean inSpace = true;
    private final Stations stations = new Stations();
    private dev.voidcraft.domain.transporter.TransportBeacons beacons;
    private final Set<UUID> crew = new HashSet<>();
    /** People standing off the ship, world space. */
    private final Map<UUID, dev.voidcraft.model.space.WorldPoint> away = new LinkedHashMap<>();
    private static final BlockCell BEACON = new BlockCell(10, 9, 5);
    private final List<TransportJournalEntry> journal = new ArrayList<>();
    private final Set<TransportOperationId> durable = new HashSet<>();
    /** What the presentation was told, in order: "started", "committed" and "ended" with their ticks. */
    private final List<String> cycle = new ArrayList<>();
    private final List<Long> cycleTicks = new ArrayList<>();
    private boolean journalWorks = true;
    private long nextPlan = 2_500L;

    @BeforeEach
    void setUp() {
        world = FakeShipWorld.withOnePlateShip();
        ship = world.directory().activeShips().iterator().next().ship();
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        PowerTypes.registerInto(types);
        TransporterTypes.registerInto(types);
        registry = new ComponentRegistry(types);
        power = new PowerNetworkSystem(registry,
                new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        allocation = new PowerAllocationSystem(registry, power);
        registry.addListener(power);
        registry.addListener(allocation);
        world.lifecycle().addLifecycleListener(power);
        world.lifecycle().addLifecycleListener(allocation);
        ComponentDiscoveryCatalog rules = new ComponentDiscoveryCatalog();
        PowerDiscoveryRules.registerInto(rules);
        TransporterDiscoveryRules.registerInto(rules);
        discovery = new IncrementalComponentDiscovery(registry, rules, world.blocks(), world.lifecycle());
        TransporterSystem system = new TransporterSystem(registry,
                TransporterSystem.PowerPort.ofAllocation(allocation));
        operations = new TransportOperations(system, new TransportOperations.Ports(world.state(), world.blocks(),
                new Passengers(), move -> {
                    arrivals.put(move.actor(), move);
                    feet.remove(move.actor());
                    away.remove(move.actor());
                    if (move.to() instanceof TransportAnchor.Ship landed) {
                        feet.put(move.actor(), landed.feet());
                    }
                    moved.merge(move.actor(), 1, Integer::sum);
                }, new Journal()));
        operations.useVacuum((vacuumShip, floor) -> false, suited::contains);
        operations.useOpenSpace((dimension, at) -> false, dimension -> inSpace);
        operations.useStations(stations, new dev.voidcraft.domain.transporter.StationSiteCatalog(stations));
        beacons = new dev.voidcraft.domain.transporter.TransportBeacons(registry);
        operations.useBeacons(beacons, (player, crewShip) -> crew.contains(player) && crewShip.equals(ship));
        operations.useCycleListener(new dev.voidcraft.domain.transporter.TransportCycleListener() {
            @Override
            public void started(TransportOperationId operation, List<Leg> legs, long tick) {
                cycle.add("started " + legs.size());
                cycleTicks.add(tick);
            }

            @Override
            public void committed(TransportOperationId operation, List<UUID> movedActors, long tick) {
                cycle.add("committed " + movedActors.size());
                cycleTicks.add(tick);
            }

            @Override
            public void ended(TransportOperationId operation, boolean completed, long tick) {
                cycle.add("ended " + completed);
                cycleTicks.add(tick);
            }
        });
        world.suspend(ship);
        world.reload(ship);
        drainDiscovery();
        commit(new BlockMutation.SetBlock(SUPPLY, PowerTypes.REACTOR_CORE_BLOCK),
                new BlockMutation.SetBlock(CONDUIT, PowerTypes.CONDUIT_BLOCK),
                BlockMutation.SetBlock.oriented(CORE, TransporterTypes.CORE_LIGHT_BLOCK, BlockFacing.WEST),
                BlockMutation.SetBlock.oriented(BUFFER, TransporterTypes.BUFFER_BLOCK, BlockFacing.WEST),
                new BlockMutation.SetBlock(PAD_A, TransporterTypes.PAD_BLOCK),
                new BlockMutation.SetBlock(PAD_B, TransporterTypes.PAD_BLOCK));
        drainDiscovery();
        tick();
    }

    @Test
    @DisplayName("a beacon on her deck is her component, offered to her console, and landed on as one of her sites")
    void aShipBeacon() {
        placeBeacon();
        List<TransportOperations.BeaconInReach> reach = operations.beaconsInReach(handle(), core());
        assertEquals(1, reach.size());
        TransportBeacons.Beacon beacon = reach.get(0).beacon();
        assertEquals(Optional.of(ship), beacon.ship());
        assertEquals(BeaconState.TRANSMITTING, beacon.state());
        UUID crewman = stand(PAD_A);
        assertEquals(Optional.empty(), operations.selectBeacon(handle(), core(), padAt(PAD_A), beacon.id()));
        assertEquals(Optional.of(beacon.id()), view().beacon());
        operations.lock(handle(), core());
        runUntil(() -> view().stage().orElseThrow() == TransportStage.LOCKED, 400);
        assertEquals(Optional.empty(), operations.energize(handle(), core(), 0, Optional.empty(), now()));
        runUntil(() -> moved.containsKey(crewman), 500);
        assertTrue(standing(BEACON, feet.get(crewman)), "on top of the beacon: " + feet.get(crewman));
    }

    @Test
    @DisplayName("a ship beacon below full draws her power and fills; broken, it is gone")
    void chargingAndDestruction() {
        placeBeacon();
        UUID unfed = TransportBeacons.shipBeaconId(ship, beaconKey());
        beacons.restore(List.of(), Map.of(unfed, 1_000_000L));
        for (int i = 0; i < 20; i++) {
            tick();
        }
        assertTrue(beacons.all(Set.of(ship)).get(0).milli() < 1_000_000L, "on no network it only drains");
        // Her conduit to the beacon, beside the pads: a beacon charges from the network it stands on.
        List<BlockMutation> run = new ArrayList<>();
        for (int z = 1; z <= 4; z++) {
            run.add(new BlockMutation.SetBlock(new BlockCell(1, 9, z), PowerTypes.CONDUIT_BLOCK));
        }
        for (int x = 2; x <= 10; x++) {
            run.add(new BlockMutation.SetBlock(new BlockCell(x, 9, 4), PowerTypes.CONDUIT_BLOCK));
        }
        commit(run.toArray(BlockMutation[]::new));
        drainDiscovery();
        tick();
        UUID id = TransportBeacons.shipBeaconId(ship, beaconKey());
        beacons.restore(List.of(), Map.of(id, 1_000L));
        tick();
        long low = beacons.all(Set.of(ship)).get(0).milli();
        runUntil(() -> beacons.all(Set.of(ship)).get(0).milli() > low + 50_000, 200);
        assertTrue(beacons.all(Set.of(ship)).get(0).milli()
                <= dev.voidcraft.model.transporter.BeaconRatings.CELL_MILLI);
        commit(new BlockMutation.RemoveBlock(BEACON));
        drainDiscovery();
        tick();
        assertEquals(List.of(), beacons.all(Set.of(ship)), "destroyed with its block");
        assertEquals(Optional.of(TransportFaultCode.OUT_OF_RANGE),
                operations.selectBeacon(handle(), core(), padAt(PAD_A), id), "nothing offered by that name");
    }

    @Test
    @DisplayName("extraction beams up the crew standing on it, never a stranger; nobody there is said")
    void extraction() {
        placeBeacon();
        UUID id = operations.beaconsInReach(handle(), core()).get(0).beacon().id();
        assertEquals(Optional.of(TransportFaultCode.NO_PASSENGER),
                operations.extractAtBeacon(handle(), core(), id, now()));
        UUID stranger = stand(BEACON);
        assertEquals(Optional.of(TransportFaultCode.NOT_AUTHORIZED),
                operations.extractAtBeacon(handle(), core(), id, now()),
                "standing on it is not consent for a stranger");
        feet.remove(stranger);
        UUID crewman = stand(BEACON);
        crew.add(crewman);
        assertEquals(Optional.empty(), operations.extractAtBeacon(handle(), core(), id, now()));
        runUntil(() -> moved.containsKey(crewman), 600);
        assertTrue(standing(PAD_A, feet.get(crewman)) || standing(PAD_B, feet.get(crewman)), "home on a pad");
    }

    @Test
    @DisplayName("without a pattern buffer no beacon is landed on or extracted from; one lost after the choice stops"
            + " it")
    void bufferRequired() {
        placeBeacon();
        UUID id = operations.beaconsInReach(handle(), core()).get(0).beacon().id();
        UUID crewman = stand(PAD_A);
        assertEquals(Optional.empty(), operations.selectBeacon(handle(), core(), padAt(PAD_A), id));
        operations.lock(handle(), core());
        runUntil(() -> view().stage().orElseThrow() == TransportStage.LOCKED, 400);
        commit(new BlockMutation.RemoveBlock(BUFFER));
        drainDiscovery();
        tick();
        operations.energize(handle(), core(), 0, Optional.empty(), now());
        runUntil(() -> view().lastFault().isPresent(), 100);
        assertEquals(Optional.of(TransportFaultCode.BUFFER_REQUIRED), view().lastFault(),
                "the buffer went after the lock");
        assertFalse(moved.containsKey(crewman));
        assertEquals(Optional.of(TransportFaultCode.BUFFER_REQUIRED),
                operations.selectBeacon(handle(), core(), padAt(PAD_A), id));
        feet.remove(crewman);
        UUID onIt = stand(BEACON);
        crew.add(onIt);
        assertEquals(Optional.of(TransportFaultCode.BUFFER_REQUIRED),
                operations.extractAtBeacon(handle(), core(), id, now()));
        for (int i = 0; i < 100; i++) {
            tick();
        }
        assertFalse(moved.containsKey(onIt), "nobody was moved without a buffer");
    }

    @Test
    @DisplayName("a world beacon is landed on under the station rules; run dry, it is offered as OFFLINE and refused")
    void aWorldBeacon() {
        dev.voidcraft.model.space.WorldPoint anchor = world.frameOf(ship).worldAnchor();
        BlockCell cell = new BlockCell((int) Math.floor(anchor.x()) + 20, (int) Math.floor(anchor.y()),
                (int) Math.floor(anchor.z()));
        UUID id = beacons.placeWorld(world.frameOf(ship).dimension(), cell, new UUID(5, 5), Optional.of(ship),
                dev.voidcraft.model.transporter.BeaconRatings.CELL_MILLI).orElseThrow();
        UUID crewman = stand(PAD_A);
        suited.add(crewman);
        assertEquals(Optional.of(TransportFaultCode.VACUUM_NOT_ACKNOWLEDGED),
                operations.selectBeacon(handle(), core(), padAt(PAD_A), id));
        operations.acknowledgeVacuum(handle(), core(), true);
        assertEquals(Optional.empty(), operations.selectBeacon(handle(), core(), padAt(PAD_A), id));
        operations.lock(handle(), core());
        runUntil(() -> view().stage().orElseThrow() == TransportStage.LOCKED, 400);
        assertEquals(Optional.empty(), operations.energize(handle(), core(), 0, Optional.empty(), now()));
        runUntil(() -> moved.containsKey(crewman), 500);
        TransportAnchor.World to = (TransportAnchor.World) arrivals.get(crewman).to();
        assertEquals(cell.x() + 0.5, to.feet().x(), 1e-9);
        assertEquals(cell.y() + 1.0, to.feet().y(), 1e-9, "standing on the beacon");
        for (int i = 0; i < dev.voidcraft.model.transporter.BeaconRatings.UNPOWERED_TICKS + 100; i++) {
            beacons.tickWorld();
        }
        TransportOperations.BeaconInReach dry = operations.beaconsInReach(handle(), core()).stream()
                .filter(found -> found.beacon().id().equals(id)).findFirst().orElseThrow();
        assertEquals(BeaconState.OFFLINE, dry.beacon().state(), "still listed, so the console can say why");
        runUntil(() -> view().stage().orElseThrow() == TransportStage.TARGETING, 200);
        assertEquals(Optional.of(TransportFaultCode.BEACON_OFFLINE),
                operations.selectBeacon(handle(), core(), padAt(PAD_A), id));
    }

    private void placeBeacon() {
        commit(BlockMutation.SetBlock.oriented(BEACON, dev.voidcraft.domain.transporter.TransporterTypes.BEACON_BLOCK,
                BlockFacing.NORTH));
        drainDiscovery();
        tick();
    }

    private dev.voidcraft.model.component.ComponentKey beaconKey() {
        return registry.byCapability(ship, dev.voidcraft.domain.transporter.TransporterTypes.BEACON_SIGNAL).get(0)
                .key();
    }

    /** One station beside the ship: a deck of plate 20 m off her anchor, ready or not. */
    private final class Stations implements dev.voidcraft.domain.transporter.TransportStations {
        final Set<BlockCell> solid = new HashSet<>();
        Station station;
        boolean ready;
        boolean far;
        int demands;

        void place(dev.voidcraft.model.space.WorldPoint anchor) {
            dev.voidcraft.model.space.WorldPoint centre = new dev.voidcraft.model.space.WorldPoint(
                    Math.floor(anchor.x()) + 20.5, Math.floor(anchor.y()) + 0.5, Math.floor(anchor.z()) + 0.5);
            station = new Station(new CelestialKey("voidcraft", "cradle_station"), "CRADLE STATION",
                    world.frameOf(ship).dimension(), centre, 8);
            int y = (int) Math.floor(centre.y()) - 1;
            for (int x = -6; x <= 6; x++) {
                for (int z = -6; z <= 6; z++) {
                    solid.add(new BlockCell((int) Math.floor(centre.x()) + x, y, (int) Math.floor(centre.z()) + z));
                }
            }
        }

        @Override
        public List<Station> near(dev.voidcraft.model.space.DimensionKey dimension,
                dev.voidcraft.model.space.WorldPoint at, double rangeMetres, int limit) {
            return station == null || far ? List.of() : List.of(station);
        }

        @Override
        public void demand(Station chosen, long holdTicks) {
            demands++;
        }

        @Override
        public boolean ready(Station chosen) {
            return ready;
        }

        @Override
        public boolean floor(dev.voidcraft.model.space.DimensionKey dimension, BlockCell cell) {
            return solid.contains(cell);
        }

        @Override
        public boolean clear(dev.voidcraft.model.space.DimensionKey dimension, BlockCell cell) {
            return !solid.contains(cell);
        }

        @Override
        public boolean occupied(dev.voidcraft.model.space.DimensionKey dimension, BlockCell feet) {
            return false;
        }
    }

    private void select(BlockCell source, BlockCell destination) {
        assertEquals(Optional.empty(), operations.selectTarget(handle(), core(), padAt(source), padAt(destination)));
    }

    private UUID stand(BlockCell pad) {
        UUID actor = UUID.randomUUID();
        feet.put(actor, new ModelPoint(pad.x() + 0.5, pad.y() + 1.0, pad.z() + 0.5));
        return actor;
    }

    private TransportOperations.OperationView view() {
        return operations.viewOf(ship, core(), now()).orElseThrow();
    }

    private TransportJournalEntry.Outcome lastSettlement() {
        for (int i = journal.size() - 1; i >= 0; i--) {
            if (journal.get(i) instanceof TransportJournalEntry.Settled settled) {
                return settled.outcome();
            }
        }
        throw new AssertionError("nothing settled: " + journal);
    }

    private ComponentKey core() {
        return registry.byCapability(ship, TransporterTypes.CONTROL).get(0).key();
    }

    private ComponentKey padAt(BlockCell cell) {
        return registry.byCapability(ship, TransporterTypes.BINDABLE).stream()
                .filter(record -> record.placement().cell().equals(cell)).findFirst().orElseThrow().key();
    }

    private ShipHandle handle() {
        return world.handleOf(ship);
    }

    private long now() {
        return world.tick().tick();
    }

    /** Runs whole ticks until the condition holds; returns how many ran. */
    private int runUntil(java.util.function.BooleanSupplier condition, int limit) {
        for (int ran = 1; ran <= limit; ran++) {
            tick();
            if (condition.getAsBoolean()) {
                return ran;
            }
        }
        throw new AssertionError("not reached in " + limit + " ticks: " + view());
    }

    /** P3, P5, P6, P7, P8, in the server's order. */
    private void tick() {
        for (int attempts = 0; attempts < 1_000 && (power.published(ship).isEmpty() || power.dirty(ship));
                attempts++) {
            power.pumpTopology();
        }
        long now = now();
        operations.declareDemand(handle());
        allocation.solve(handle(), world.tick()).orElseThrow();
        operations.step(handle(), now);
        operations.resolve(handle(), now);
        operations.commit(handle(), now);
        world.advanceTick();
    }

    private static boolean standing(BlockCell pad, ModelPoint at) {
        return at != null && Math.abs(at.x() - (pad.x() + 0.5)) < 0.7 && Math.abs(at.z() - (pad.z() + 0.5)) < 0.7
                && Math.abs(at.y() - (pad.y() + 1.0)) < 0.7;
    }

    private void commit(BlockMutation... mutations) {
        world.blocks().commit(new BlockMutationPlan(
                world.handleOf(ship), new PlanId(nextPlan++), List.of(mutations))).orElseThrow();
    }

    private void drainDiscovery() {
        int guard = 0;
        while (discovery.hasPendingDiscovery()) {
            discovery.processDiscovery(world.tick(), 64);
            assertTrue(++guard < 10_000, "transporter discovery did not converge");
        }
    }

    private final class Passengers implements TransportPassengerPort {
        @Override
        public List<Passenger> standingOn(ShipHandle on, BlockCell pad) {
            List<Passenger> found = new ArrayList<>();
            feet.forEach((actor, at) -> {
                if (standing(pad, at)) {
                    found.add(new Passenger(actor, at, 0.0));
                }
            });
            return found;
        }

        @Override
        public Optional<Presence> locate(UUID actor) {
            if (away.containsKey(actor)) {
                return Optional.of(new Presence(actor, world.frameOf(ship).dimension(), away.get(actor), 0.0,
                        Optional.empty(), 1.0, -1, false));
            }
            ModelPoint at = feet.get(actor);
            return at == null ? Optional.empty() : Optional.of(new Presence(actor, world.frameOf(ship).dimension(),
                    world.frameOf(ship).toWorld(at), 0.0, Optional.of(ship), 1.0, -1, false));
        }

        @Override
        public Optional<Passenger> find(UUID actor, ShipHandle on) {
            ModelPoint at = feet.get(actor);
            return at == null ? Optional.empty() : Optional.of(new Passenger(actor, at, 0.0));
        }
    }

    private final class Journal implements TransportJournalPort {
        @Override
        public void append(TransportJournalEntry entry) {
            journal.add(entry);
            if (journalWorks && entry instanceof TransportJournalEntry.Intent intent) {
                durable.add(intent.operation());
            }
        }

        @Override
        public boolean durable(TransportOperationId operation) {
            return durable.contains(operation);
        }

        @Override
        public long serverEpoch() {
            return 1;
        }
    }
}
