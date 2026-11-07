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
import dev.voidcraft.model.celestial.CelestialKey;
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
 * Plan section 8, mode 5 (ADR-0152 Amendment 22): a transport to a station, through the real discovery, power topology
 * and allocation. Chosen, a station is held realized; once it is built its sites are catalogued from its blocks; a
 * passenger lands on one, once. No transport lands in a station that is not built, a site that is blocked, or vacuum
 * without the acknowledgement and a suit.
 */
class TransporterStationIntegrationTest {

    private static final BlockCell SUPPLY = new BlockCell(0, 9, 0);
    private static final BlockCell CONDUIT = new BlockCell(1, 9, 0);
    private static final BlockCell CORE = new BlockCell(2, 9, 0);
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
                    moved.merge(move.actor(), 1, Integer::sum);
                }, new Journal()));
        operations.useVacuum((vacuumShip, floor) -> false, suited::contains);
        operations.useOpenSpace((dimension, at) -> false, dimension -> inSpace);
        operations.useStations(stations, new dev.voidcraft.domain.transporter.StationSiteCatalog(stations));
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
                new BlockMutation.SetBlock(PAD_A, TransporterTypes.PAD_BLOCK),
                new BlockMutation.SetBlock(PAD_B, TransporterTypes.PAD_BLOCK));
        drainDiscovery();
        tick();
    }

    @Test
    @DisplayName("chosen, a station is held realized; built, its sites are offered; a suited passenger lands once")
    void beamsToAStation() {
        stations.place(world.frameOf(ship).worldAnchor());
        UUID crew = stand(PAD_A);
        suited.add(crew);
        CelestialKey key = stations.station.key();
        assertEquals(List.of(stations.station), operations.stationsInReach(handle(), core()));
        assertEquals(Optional.empty(), operations.selectStation(handle(), core(), padAt(PAD_A), key, -1));
        assertEquals(Optional.of(key), view().station(), "the station alone is chosen");
        assertTrue(stations.demands > 0, "held realized as a destination");
        stations.ready = true;
        runUntil(() -> operations.stationSites().catalogOf(key).isPresent(), 200);
        assertTrue(stations.demands > 1, "and held while it stays chosen");
        assertEquals(Optional.of(TransportFaultCode.VACUUM_NOT_ACKNOWLEDGED),
                operations.selectStation(handle(), core(), padAt(PAD_A), key, 0), "a station in space is vacuum");
        assertEquals(Optional.empty(), operations.acknowledgeVacuum(handle(), core(), true));
        assertEquals(Optional.empty(), operations.selectStation(handle(), core(), padAt(PAD_A), key, 0));
        assertEquals(0, view().stationSite());
        BlockCell floor = operations.stationSites().catalogOf(key).orElseThrow().site(0).orElseThrow().floor();
        assertEquals(Optional.empty(), operations.lock(handle(), core()));
        runUntil(() -> view().stage().orElseThrow() == TransportStage.LOCKED, 400);
        assertEquals(Optional.empty(), operations.energize(handle(), core(), 0, Optional.empty(), now()));
        runUntil(() -> moved.containsKey(crew), 500);
        TransportAnchor.World to = (TransportAnchor.World) arrivals.get(crew).to();
        assertEquals(floor.x() + 0.5, to.feet().x(), 1e-9);
        assertEquals(floor.y() + 1.0, to.feet().y(), 1e-9, "standing on the site's floor");
        assertEquals(floor.z() + 0.5, to.feet().z(), 1e-9);
        assertEquals(new dev.voidcraft.model.space.WorldVector(0, 0, 0), arrivals.get(crew).arrivalVelocity(),
                "a station does not move");
        runUntil(() -> view().stage().orElseThrow() == TransportStage.TARGETING, 100);
        assertEquals(1, moved.get(crew), "exactly once");
        assertEquals(TransportJournalEntry.Outcome.COMPLETED, lastSettlement());
    }

    @Test
    @DisplayName("a station not yet built offers no site: TARGET_NOT_READY; one beyond reach is not offered")
    void notReadyAndOutOfReach() {
        stations.place(world.frameOf(ship).worldAnchor());
        stand(PAD_A);
        CelestialKey key = stations.station.key();
        assertEquals(Optional.empty(), operations.selectStation(handle(), core(), padAt(PAD_A), key, -1));
        runUntil(() -> true, 50);
        assertTrue(operations.stationSites().catalogOf(key).isEmpty(), "nothing read before it is built");
        assertEquals(Optional.of(TransportFaultCode.TARGET_NOT_READY),
                operations.selectStation(handle(), core(), padAt(PAD_A), key, 0));
        stations.far = true;
        assertEquals(List.of(), operations.stationsInReach(handle(), core()));
        assertEquals(Optional.of(TransportFaultCode.OUT_OF_RANGE),
                operations.selectStation(handle(), core(), padAt(PAD_A), key, -1));
    }

    @Test
    @DisplayName("unsuited, or with a block put on the site after ENERGIZE, nobody is moved")
    void suitsAndBlockedSites() {
        stations.place(world.frameOf(ship).worldAnchor());
        stations.ready = true;
        UUID crew = stand(PAD_A);
        CelestialKey key = stations.station.key();
        operations.selectStation(handle(), core(), padAt(PAD_A), key, -1);
        runUntil(() -> operations.stationSites().catalogOf(key).isPresent(), 200);
        operations.acknowledgeVacuum(handle(), core(), true);
        assertEquals(Optional.empty(), operations.selectStation(handle(), core(), padAt(PAD_A), key, 0));
        operations.lock(handle(), core());
        runUntil(() -> view().stage().orElseThrow() == TransportStage.LOCKED, 400);
        assertEquals(Optional.empty(), operations.energize(handle(), core(), 0, Optional.empty(), now()));
        runUntil(() -> view().lastFault().isPresent(), 400);
        assertEquals(Optional.of(TransportFaultCode.VACUUM_UNSUITED), view().lastFault(), "no sealed suit");
        assertFalse(moved.containsKey(crew));

        suited.add(crew);
        assertEquals(Optional.empty(), operations.energize(handle(), core(), 0, Optional.empty(), now()));
        runUntil(() -> view().stage().orElseThrow() == TransportStage.ENERGIZING, 400);
        BlockCell floor = operations.stationSites().catalogOf(key).orElseThrow().site(0).orElseThrow().floor();
        stations.solid.add(new BlockCell(floor.x(), floor.y() + 1, floor.z()));
        runUntil(() -> view().stage().orElseThrow() == TransportStage.TARGETING, 100);
        assertFalse(moved.containsKey(crew), "re-checked at the commit");
        assertEquals(Optional.of(TransportFaultCode.DESTINATION_UNSAFE), view().lastFault());
        assertEquals(TransportJournalEntry.Outcome.CANCELLED, lastSettlement());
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
