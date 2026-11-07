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
import dev.voidcraft.domain.ship.ShieldFieldLookup;
import dev.voidcraft.domain.transporter.BrigFields;
import dev.voidcraft.domain.transporter.CaptainAuthorizations;
import dev.voidcraft.domain.transporter.InteriorDisclosure;
import dev.voidcraft.domain.transporter.PersonnelSensing;
import dev.voidcraft.domain.transporter.ShieldPathEvaluator;
import dev.voidcraft.domain.transporter.TransportAffiliation;
import dev.voidcraft.domain.transporter.TransportJournalPort;
import dev.voidcraft.domain.transporter.TransportOperations;
import dev.voidcraft.domain.transporter.TransportPassengerPort;
import dev.voidcraft.domain.transporter.TransportSiteCatalog;
import dev.voidcraft.domain.transporter.TransportWindowLedger;
import dev.voidcraft.domain.transporter.TransporterDiscoveryRules;
import dev.voidcraft.domain.transporter.TransporterSystem;
import dev.voidcraft.domain.transporter.TransporterTypes;
import dev.voidcraft.model.atmosphere.CompartmentAggregates;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.transporter.ActorMove;
import dev.voidcraft.model.transporter.TransportAnchor;
import dev.voidcraft.model.transporter.TransportFaultCode;
import dev.voidcraft.model.transporter.TransportJournalEntry;
import dev.voidcraft.model.transporter.TransportOperationId;
import dev.voidcraft.model.transporter.TransportOperationKind;
import dev.voidcraft.model.transporter.TransporterRules;
import java.util.ArrayList;
import java.util.EnumSet;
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
 * ADR-0156 D5's involuntary transport (plan section 11.4, T12), through the real discovery, power, installations,
 * shield path, personnel sensing and brig cages on two fake ships: A, with a core, a buffer and a brig receiver, beams
 * a person off B. It is off by default; it needs the Captain's authorization and a level-4 lock; the warning runs 64
 * ticks by default before the commit; every counterplay aborts it before anyone moves; each attempt makes its target
 * immune and counts toward the ship's rate; the brig cages its prisoner and lets them go on power loss or after 60 s;
 * and the transporter does nothing to anyone but move them.
 */
class TransporterInvoluntaryIntegrationTest {

    private static final BlockCell SUPPLY = new BlockCell(0, 9, 0);
    private static final BlockCell CORE = new BlockCell(2, 9, 0);
    private static final BlockCell BUFFER = new BlockCell(2, 9, 1);
    private static final BlockCell BRIG = new BlockCell(2, 9, 2);
    private static final BlockCell PAD = new BlockCell(4, 9, 2);
    private static final CompartmentId FORE = new CompartmentId(1);
    private static final UUID VISITOR = new UUID(1, 1);
    private static final UUID TARGET = new UUID(2, 2);

    private FakeShipWorld world;
    private ShipKey shipA;
    private ShipKey shipB;
    private PowerNetworkSystem power;
    private PowerAllocationSystem allocation;
    private IncrementalComponentDiscovery discovery;
    private TransporterSystem transporters;
    private TransportOperations operations;
    private PersonnelSensing sensing;
    private InteriorDisclosure disclosure;
    private TransportSiteCatalog sites;
    private BrigFields brigs;
    private final CaptainAuthorizations authorizations = new CaptainAuthorizations();
    private final Map<ShipKey, Set<ShieldRegion>> holding = new HashMap<>();
    private final Map<UUID, ModelPoint> aboardB = new LinkedHashMap<>();
    private final Map<UUID, TransportAnchor> movedTo = new HashMap<>();
    private final List<ActorMove> moves = new ArrayList<>();
    private final List<TransportJournalEntry> journal = new ArrayList<>();
    private final Set<TransportOperationId> durable = new HashSet<>();
    private final Set<UUID> scramblers = new HashSet<>();
    private final Set<UUID> suited = new HashSet<>();
    private final Set<UUID> offline = new HashSet<>();
    private final List<String> warnings = new ArrayList<>();
    private final List<String> cycleStarts = new ArrayList<>();
    private TransporterRules rules = TransporterRules.DEFAULTS;
    private InterferenceBand band = InterferenceBand.NONE;
    private long warnedAt = -1;
    private long nextPlan = 9_000L;

    @BeforeEach
    void setUp() {
        world = FakeShipWorld.withOnePlateShip();
        shipA = world.directory().activeShips().iterator().next().ship();
        shipB = world.addPlateShip(FakeShipWorld.OVERWORLD, new WorldPoint(1040, 70, 2000), 1.0);
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        PowerTypes.registerInto(types);
        TransporterTypes.registerInto(types);
        ComponentRegistry registry = new ComponentRegistry(types);
        power = new PowerNetworkSystem(registry,
                new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        allocation = new PowerAllocationSystem(registry, power);
        registry.addListener(power);
        registry.addListener(allocation);
        world.lifecycle().addLifecycleListener(power);
        world.lifecycle().addLifecycleListener(allocation);
        ComponentDiscoveryCatalog rules0 = new ComponentDiscoveryCatalog();
        PowerDiscoveryRules.registerInto(rules0);
        TransporterDiscoveryRules.registerInto(rules0);
        discovery = new IncrementalComponentDiscovery(registry, rules0, world.blocks(), world.lifecycle());
        transporters = new TransporterSystem(registry, TransporterSystem.PowerPort.ofAllocation(allocation));
        ShieldFieldGeometry base = ShieldFieldGeometry.standard();
        ShieldFieldGeometry field = new ShieldFieldGeometry(new ModelPoint(8, 10, 8), new ModelVector(10, 5, 10),
                base.surfaceEpsilonMetres(), base.maxNormalizedDistance(), base.interiorPolicy(),
                base.outsidePolicy(), base.tieOrder());
        ShieldFieldLookup fields = new ShieldFieldLookup() {
            @Override
            public Optional<Field> fieldOf(ShipKey ship) {
                return Optional.of(new Field(field, holding.getOrDefault(ship, Set.of())));
            }

            @Override
            public Optional<List<ShipHandle>> candidates(dev.voidcraft.model.space.WorldAabb box) {
                return Optional.of(List.copyOf(world.directory().activeShips()));
            }
        };
        TransportAffiliation hostile = (a, b) -> a.equals(b);
        ShieldPathEvaluator shields = new ShieldPathEvaluator(fields, world.state(), new TransportWindowLedger(),
                hostile);
        operations = new TransportOperations(transporters, new TransportOperations.Ports(world.state(),
                world.blocks(), Optional.of(world.directory()), new Passengers(), move -> {
                    moves.add(move);
                    movedTo.put(move.actor(), move.to());
                    aboardB.remove(move.actor());
                }, new Journal(), Optional.of(shields), hostile));
        disclosure = new InteriorDisclosure((player, ship) -> player.equals(VISITOR) && ship.equals(shipA), hostile);
        sites = new TransportSiteCatalog(this::topology, world.blocks(), world.directory(), ship -> List.of());
        sensing = new PersonnelSensing(transporters, world.directory(), world.state(), Optional.of(shields),
                disclosure, this::topology, sites, new SensingPorts());
        brigs = new BrigFields(transporters, world.blocks());
        operations.useInvoluntary(new TransportOperations.Involuntary(() -> rules, () -> false, authorizations,
                sensing, brigs, suited::contains, (dimension, at) -> true,
                new TransportOperations.InvoluntaryWarnings() {
                    @Override
                    public void warn(UUID target, ShipKey targetShip, ShipKey operatorShip, int commitTicks,
                            long tick) {
                        warnings.add("warn " + commitTicks);
                        warnedAt = tick;
                    }

                    @Override
                    public void ended(UUID target, boolean moved) {
                        warnings.add("ended " + moved);
                    }
                }));
        operations.useCycleListener(new dev.voidcraft.domain.transporter.TransportCycleListener() {
            @Override
            public void started(TransportOperationId operation, List<Leg> legs, long tick,
                    TransportOperationKind kind, int commitTick) {
                cycleStarts.add(kind + " " + commitTick);
            }
        });
        for (ShipKey ship : List.of(shipA, shipB)) {
            world.suspend(ship);
            world.reload(ship);
        }
        drainDiscovery();
        commit(shipA, new BlockMutation.SetBlock(SUPPLY, PowerTypes.REACTOR_CORE_BLOCK),
                new BlockMutation.SetBlock(new BlockCell(1, 9, 0), PowerTypes.CONDUIT_BLOCK),
                new BlockMutation.SetBlock(new BlockCell(1, 9, 1), PowerTypes.CONDUIT_BLOCK),
                new BlockMutation.SetBlock(new BlockCell(1, 9, 2), PowerTypes.CONDUIT_BLOCK),
                BlockMutation.SetBlock.oriented(CORE, TransporterTypes.CORE_BLOCK, BlockFacing.WEST),
                BlockMutation.SetBlock.oriented(BUFFER, TransporterTypes.BUFFER_BLOCK, BlockFacing.WEST),
                new BlockMutation.SetBlock(BRIG, TransporterTypes.BRIG_RECEIVER_BLOCK),
                new BlockMutation.SetBlock(PAD, TransporterTypes.PAD_BLOCK));
        drainDiscovery();
        aboardB.put(TARGET, new ModelPoint(7.6, 9.0, 3.4));
        disclosure.visited(world.handleOf(shipB), FORE, VISITOR);
        tick();
        tick();
    }

    @Test
    @DisplayName("off by default; on, it still needs the Captain's authorization and a level-4 lock")
    void gates() {
        assertEquals(Optional.of(TransportFaultCode.INVOLUNTARY_DISABLED), involuntary(true));
        rules = enabled();
        assertEquals(Optional.of(TransportFaultCode.AUTHORIZATION_REQUIRED), involuntary(true));
        authorizations.authorize(shipA, true, now());
        assertEquals(Optional.of(TransportFaultCode.PATTERN_LOCK_REQUIRED), involuntary(true));
        assertTrue(moves.isEmpty());
        run(CaptainAuthorizations.VALID_TICKS + 1);
        assertEquals(Optional.of(TransportFaultCode.AUTHORIZATION_REQUIRED), involuntary(true), "60 s, then gone");
    }

    @Test
    @DisplayName("to the brig: warned 64 ticks before the commit, moved once onto the receiver, caged, then released")
    void toTheBrig() {
        prepare();
        assertEquals(Optional.empty(), involuntary(true));
        run(400);
        assertEquals(List.of("warn 64", "ended true"), warnings);
        assertEquals(List.of("INVOLUNTARY 64"), cycleStarts,
                "the presentation is told its kind and its late commit, so it is drawn as its own");
        assertEquals(1, moves.size(), "moved exactly once");
        ActorMove move = moves.get(0);
        assertEquals(new TransportAnchor.Ship(shipA, new ModelPoint(BRIG.x() + 0.5, BRIG.y() + 1.0, BRIG.z() + 0.5)),
                move.to());
        assertTrue(journal.stream().anyMatch(entry -> entry instanceof TransportJournalEntry.Intent intent
                && intent.kind() == TransportOperationKind.INVOLUNTARY), "journalled as its own kind");
        long committedAt = journal.stream().filter(entry -> entry instanceof TransportJournalEntry.Committed)
                .mapToLong(entry -> ((TransportJournalEntry.Committed) entry).tick()).findFirst().orElseThrow();
        assertEquals(64, committedAt - warnedAt, "the commit comes the warning's 64 ticks after it began");
        for (BlockCell cell : BrigFields.cage(BRIG)) {
            assertEquals(TransporterTypes.BRIG_FIELD_BLOCK, typeAt(shipA, cell), "caged at " + cell);
        }
        assertTrue(brigs.holding(shipA, brigKey()));
        assertEquals(Optional.of(TransportFaultCode.COOLING_DOWN), involuntary(true), "30 s of cooldown first");
        assertTrue(operations.immunity(TARGET, now()) > 0, "and the target immune for 60 s from the attempt");
        run((int) BrigFields.DETENTION_TICKS);
        assertFalse(brigs.holding(shipA, brigKey()), "released after 60 s");
        for (BlockCell cell : BrigFields.cage(BRIG)) {
            assertEquals(BlockTypeId.AIR, typeAt(shipA, cell), "the cage is gone at " + cell);
        }
    }

    @Test
    @DisplayName("the brig drops its cage when its receiver loses power")
    void powerLossReleases() {
        prepare();
        involuntary(true);
        run(200);
        assertTrue(brigs.holding(shipA, brigKey()));
        commit(shipA, new BlockMutation.SetBlock(SUPPLY, BlockTypeId.AIR));
        drainDiscovery();
        run(20);
        assertFalse(brigs.holding(shipA, brigKey()), "no watts, no cage");
        for (BlockCell cell : BrigFields.cage(BRIG)) {
            assertEquals(BlockTypeId.AIR, typeAt(shipA, cell));
        }
    }

    @Test
    @DisplayName("counterplay: a region raised during the warning aborts before the commit")
    void raisedShieldAborts() {
        prepare();
        involuntary(true);
        runUntilWarned();
        holding.put(shipB, EnumSet.allOf(ShieldRegion.class));
        run(120);
        assertTrue(moves.isEmpty(), "nobody moved");
        assertTrue(warnings.contains("ended false"));
    }

    @Test
    @DisplayName("counterplay: a scrambler switched on during the warning aborts before the commit")
    void scramblerAborts() {
        prepare();
        involuntary(true);
        runUntilWarned();
        scramblers.add(TARGET);
        run(120);
        assertTrue(moves.isEmpty());
        assertEquals(Optional.of(TransportFaultCode.SCRAMBLED), operations.viewOf(shipA, core(), now()).orElseThrow()
                .lastFault());
    }

    @Test
    @DisplayName("counterplay: jamming the operator during the warning aborts before the commit")
    void jammingAborts() {
        prepare();
        involuntary(true);
        runUntilWarned();
        band = InterferenceBand.MODERATE;
        run(120);
        assertTrue(moves.isEmpty());
    }

    @Test
    @DisplayName("a target who disconnects is not moved, and keeps the immunity")
    void disconnectKeepsImmunity() {
        prepare();
        involuntary(true);
        runUntilWarned();
        offline.add(TARGET);
        run(120);
        assertTrue(moves.isEmpty());
        offline.clear();
        assertTrue(operations.immunity(TARGET, now()) > 0);
    }

    @Test
    @DisplayName("open space: a suited target goes 8 to 16 m outside A's hull;"
            + " an unsuited one is refused without the rule")
    void exterior() {
        prepare();
        assertEquals(Optional.of(TransportFaultCode.VACUUM_FORBIDDEN), involuntary(false));
        assertTrue(operations.immunity(TARGET, now()) > 0, "a refused attempt still counts");
    }

    @Test
    @DisplayName("open space, suited: the person arrives in open space, not on a ship")
    void exteriorSuited() {
        suited.add(TARGET);
        prepare();
        assertEquals(Optional.empty(), involuntary(false));
        run(400);
        assertEquals(1, moves.size());
        assertTrue(moves.get(0).to() instanceof TransportAnchor.World, "a place in open space: " + moves.get(0).to());
    }

    @Test
    @DisplayName("at most three attempts a minute from one ship")
    void rateLimited() {
        UUID second = new UUID(3, 3);
        UUID third = new UUID(4, 4);
        UUID fourth = new UUID(5, 5);
        aboardB.put(second, new ModelPoint(11.6, 9.0, 3.4));
        aboardB.put(third, new ModelPoint(3.6, 9.0, 1.4));
        aboardB.put(fourth, new ModelPoint(5.6, 9.0, 4.4));
        prepare();
        for (UUID person : List.of(TARGET, second, third)) {
            lockOn(person);
            assertEquals(Optional.of(TransportFaultCode.VACUUM_FORBIDDEN), involuntary(false));
        }
        lockOn(fourth);
        assertEquals(Optional.of(TransportFaultCode.RATE_LIMITED), involuntary(false));
    }

    // ----------------------------------------------------------------------------------------------- helpers

    private static TransporterRules enabled() {
        return new TransporterRules(TransporterRules.Boarding.OFF, TransporterRules.Boarding.OFF, true,
                TransporterRules.INVOLUNTARY_WARNING_DEFAULT);
    }

    /** The rules on, the Captain's authorization, a held scan of B and a level-4 lock on the target. */
    private void prepare() {
        rules = enabled();
        authorizations.authorize(shipA, true, now());
        assertEquals(Optional.empty(), sensing.scan(world.handleOf(shipA), core(), Optional.of(shipB), now()));
        run(PersonnelSensing.TRACK_HOLD_TICKS + 20);
        lockOn(TARGET);
    }

    private void lockOn(UUID person) {
        int label = sensing.tracksOf(shipA, core()).stream().filter(track -> track.person().equals(person))
                .findFirst().orElseThrow().label();
        assertEquals(Optional.empty(), sensing.patternLock(world.handleOf(shipA), core(), label, now()));
        run(PersonnelSensing.PATTERN_HOLD_TICKS + 1);
        assertEquals(Optional.empty(), sensing.patternFault(shipA, core(), now()));
    }

    private Optional<TransportFaultCode> involuntary(boolean toBrig) {
        return operations.involuntary(world.handleOf(shipA), core(), toBrig, now());
    }

    private void runUntilWarned() {
        for (int i = 0; i < 400 && warnedAt < 0; i++) {
            tick();
        }
        assertTrue(warnedAt >= 0, "the warning began");
        assertTrue(moves.isEmpty());
    }

    private Optional<CompartmentPublishedView> topology(ShipKey ship) {
        if (!ship.equals(shipB)) {
            return Optional.empty();
        }
        return Optional.of(new CompartmentPublishedView(shipB, 1, true, false,
                Map.of(FORE, new CompartmentAggregates(288, 300, false, new BlockCell(8, 9, 2))), Map.of(),
                cell -> cell.y() >= 9 && cell.y() <= 11 && cell.x() >= 0 && cell.x() <= 15 && cell.z() >= 0
                        && cell.z() <= 5 ? Optional.of(FORE) : Optional.empty()));
    }

    private BlockTypeId typeAt(ShipKey ship, BlockCell cell) {
        return world.blocks().sample(world.handleOf(ship), cell).orElseThrow().type();
    }

    private ComponentKey core() {
        return transporters.installationsOf(shipA).get(0).installation().core().key();
    }

    private ComponentKey brigKey() {
        return transporters.installationsOf(shipA).get(0).installation().brigs().get(0).key();
    }

    private long now() {
        return world.tick().tick();
    }

    private void run(long ticks) {
        for (long i = 0; i < ticks; i++) {
            tick();
        }
    }

    private void tick() {
        for (int attempts = 0; attempts < 1_000 && (power.published(shipA).isEmpty() || power.dirty(shipA));
                attempts++) {
            power.pumpTopology();
        }
        long now = now();
        ShipHandle a = world.handleOf(shipA);
        operations.declareDemand(a);
        allocation.solve(a, world.tick());
        operations.step(a, now);
        operations.resolve(a, now);
        operations.commit(a, now);
        sites.tick(now);
        sensing.step(now);
        brigs.step(a, now);
        world.advanceTick();
    }

    private void commit(ShipKey ship, BlockMutation... mutations) {
        world.blocks().commit(new BlockMutationPlan(world.handleOf(ship), new PlanId(nextPlan++),
                List.of(mutations))).orElseThrow();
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
        public List<Passenger> standingOn(ShipHandle ship, BlockCell pad) {
            return List.of();
        }

        @Override
        public Optional<Passenger> find(UUID actor, ShipHandle ship) {
            return Optional.empty();
        }

        @Override
        public Optional<Presence> locate(UUID actor) {
            ModelPoint feet = aboardB.get(actor);
            if (feet == null || offline.contains(actor)) {
                return Optional.empty();
            }
            DimensionKey dimension = world.frameOf(shipB).dimension();
            return Optional.of(new Presence(actor, dimension, world.frameOf(shipB).toWorld(feet), 0.0,
                    Optional.of(shipB), 1.0, -1, false));
        }
    }

    private final class SensingPorts implements PersonnelSensing.Ports {
        @Override
        public ScanTier deepest(ShipKey observer, ShipKey target) {
            return observer.equals(shipA) && target.equals(shipB) ? ScanTier.DEEP : ScanTier.NONE;
        }

        @Override
        public InterferenceBand jamming(ShipKey observer) {
            return band;
        }

        @Override
        public List<PersonnelSensing.Person> aboard(ShipKey ship) {
            if (!ship.equals(shipB)) {
                return List.of();
            }
            return aboardB.entrySet().stream().filter(entry -> !offline.contains(entry.getKey()))
                    .map(entry -> new PersonnelSensing.Person(entry.getKey(), entry.getValue())).toList();
        }

        @Override
        public boolean polarizedAt(ShipKey ship, BlockCell cell) {
            return false;
        }

        @Override
        public boolean scrambled(UUID person) {
            return scramblers.contains(person);
        }

        @Override
        public boolean identifiable(ShipKey observer, UUID person) {
            return false;
        }

        @Override
        public Optional<String> nameOf(UUID person) {
            return Optional.empty();
        }
    }

    private final class Journal implements TransportJournalPort {
        @Override
        public void append(TransportJournalEntry entry) {
            journal.add(entry);
            if (entry instanceof TransportJournalEntry.Intent intent) {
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
