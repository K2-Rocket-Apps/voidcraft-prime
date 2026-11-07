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
import dev.voidcraft.model.transporter.TransporterConsoleView;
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
 * Plan section 8, mode 6 (ADR-0152 Amendment 21): a space deployment through the real discovery, power topology and
 * allocation. Suited passengers on the pads go into open space 4 to 12 m outside the hull, once; it is offered only in
 * space and only while every one of them is suited, and each rule is checked again at the commit.
 */
class TransporterSpaceDeploymentIntegrationTest {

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
    /** Model-space z below which nothing is open: a crowded -z side of her. */
    private double openFromZ = Double.NEGATIVE_INFINITY;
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
        operations.useOpenSpace((dimension, at) -> open(at), dimension -> inSpace);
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
    @DisplayName("a suited passenger goes into open space 4 m off her nearest side, once, and the journal settles")
    void deploysOne() {
        UUID crew = stand(PAD_A);
        suited.add(crew);
        assertEquals(TransporterConsoleView.DeploymentOffer.OFFERED, offer());
        assertEquals(Optional.empty(), operations.selectDeployment(handle(), core(), padAt(PAD_A)));
        assertTrue(view().deployment(), "open space is the chosen destination");
        assertEquals(Optional.empty(), operations.lock(handle(), core()));
        runUntil(() -> view().stage().orElseThrow() == TransportStage.LOCKED, 400);
        assertTrue(view().distance() >= 4.0 && view().distance() < 16.0, "the beam's length: " + view().distance());
        assertEquals(Optional.empty(), operations.energize(handle(), core(), 0, Optional.empty(), now()));
        runUntil(() -> moved.containsKey(crew), 500);
        dev.voidcraft.model.transporter.ActorMove move = arrivals.get(crew);
        TransportAnchor.World to = (TransportAnchor.World) move.to();
        ModelPoint there = world.frameOf(ship).toModel(to.feet());
        assertEquals(PAD_A.x() + 0.5, there.x(), 1e-6, "across from the pad");
        assertEquals(PAD_A.y() + 1.0, there.y(), 1e-6, "level with it");
        assertEquals(-4.0, there.z(), 1e-6, "her -z face is nearest pad A; 4 m beyond it");
        assertEquals(world.frameOf(ship).dimension(), move.destinationDimension());
        runUntil(() -> view().stage().orElseThrow() == TransportStage.TARGETING, 100);
        assertEquals(1, moved.get(crew), "exactly once");
        assertEquals(TransportJournalEntry.Outcome.COMPLETED, lastSettlement());
        assertTrue(journal.stream().anyMatch(entry -> entry instanceof TransportJournalEntry.Intent intent
                && intent.moves().get(0).to() instanceof TransportAnchor.World), "the intent names open space");
    }

    @Test
    @DisplayName("an unsuited passenger: SUIT REQUIRED, refused; one who takes the suit off after ENERGIZE stays")
    void suitsAreEnforced() {
        UUID crew = stand(PAD_A);
        assertEquals(TransporterConsoleView.DeploymentOffer.SUIT_REQUIRED, offer());
        assertEquals(Optional.of(TransportFaultCode.VACUUM_UNSUITED),
                operations.selectDeployment(handle(), core(), padAt(PAD_A)));
        suited.add(crew);
        assertEquals(Optional.empty(), operations.selectDeployment(handle(), core(), padAt(PAD_A)));
        operations.lock(handle(), core());
        assertEquals(Optional.empty(), operations.energize(handle(), core(), 0, Optional.empty(), now()));
        runUntil(() -> view().stage().orElseThrow() == TransportStage.ENERGIZING, 400);
        suited.remove(crew);
        runUntil(() -> view().stage().orElseThrow() == TransportStage.TARGETING, 100);
        assertFalse(moved.containsKey(crew), "checked again at the commit");
        assertEquals(Optional.of(TransportFaultCode.VACUUM_UNSUITED), view().lastFault());
        assertEquals(TransportJournalEntry.Outcome.CANCELLED, lastSettlement());
    }

    @Test
    @DisplayName("not offered outside space, nor with nobody on the pads")
    void onlyInSpaceAndOnlyWithPassengers() {
        assertEquals(TransporterConsoleView.DeploymentOffer.NO_PASSENGER, offer());
        assertEquals(Optional.of(TransportFaultCode.NO_PASSENGER),
                operations.selectDeployment(handle(), core(), padAt(PAD_A)));
        UUID crew = stand(PAD_A);
        suited.add(crew);
        inSpace = false;
        assertEquals(TransporterConsoleView.DeploymentOffer.NOT_IN_SPACE, offer());
        assertEquals(Optional.of(TransportFaultCode.NOT_IN_SPACE),
                operations.selectDeployment(handle(), core(), padAt(PAD_A)));
    }

    @Test
    @DisplayName("a crowded side is passed over for the next, and with nowhere open it is not offered")
    void crowdedSides() {
        UUID crew = stand(PAD_A);
        suited.add(crew);
        openFromZ = -1.0;
        assertEquals(Optional.empty(), operations.selectDeployment(handle(), core(), padAt(PAD_A)));
        operations.lock(handle(), core());
        assertEquals(Optional.empty(), operations.energize(handle(), core(), 0, Optional.empty(), now()));
        runUntil(() -> moved.containsKey(crew), 500);
        ModelPoint there = world.frameOf(ship).toModel(((TransportAnchor.World) arrivals.get(crew).to()).feet());
        assertEquals(-4.0, there.x(), 1e-6, "the crowded -z side passed over for -x, the next nearest: " + there);
        assertEquals(PAD_A.z() + 0.5, there.z(), 1e-6);
        runUntil(() -> view().stage().orElseThrow() == TransportStage.TARGETING, 100);

        UUID second = stand(PAD_A);
        suited.add(second);
        openFromZ = Double.POSITIVE_INFINITY;
        assertEquals(TransporterConsoleView.DeploymentOffer.NO_SLOT, offer());
        assertEquals(Optional.of(TransportFaultCode.DESTINATION_UNSAFE),
                operations.selectDeployment(handle(), core(), padAt(PAD_A)));
    }

    @Test
    @DisplayName("choosing a pad afterwards takes open space off the chosen destination")
    void aPadReplacesIt() {
        UUID crew = stand(PAD_A);
        suited.add(crew);
        assertEquals(Optional.empty(), operations.selectDeployment(handle(), core(), padAt(PAD_A)));
        select(PAD_A, PAD_B);
        assertFalse(view().deployment());
    }

    private TransporterConsoleView.DeploymentOffer offer() {
        return operations.deploymentOffer(handle(), core(), Optional.of(padAt(PAD_A)));
    }

    /** Open space: outside her box by a metre, and not on the crowded side. */
    private boolean open(dev.voidcraft.model.space.WorldPoint at) {
        ModelPoint model = world.frameOf(ship).toModel(at);
        boolean inside = model.x() > -1 && model.x() < 17 && model.y() > 7 && model.y() < 11 && model.z() > -1
                && model.z() < 17;
        return !inside && model.z() >= openFromZ;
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
