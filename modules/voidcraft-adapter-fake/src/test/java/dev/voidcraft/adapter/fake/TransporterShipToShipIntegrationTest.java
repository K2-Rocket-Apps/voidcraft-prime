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
import dev.voidcraft.domain.transporter.ShieldPathEvaluator;
import dev.voidcraft.domain.transporter.TransportAffiliation;
import dev.voidcraft.domain.transporter.TransportJournalPort;
import dev.voidcraft.domain.transporter.TransportOperations;
import dev.voidcraft.domain.transporter.TransportPassengerPort;
import dev.voidcraft.domain.transporter.TransportWindowLedger;
import dev.voidcraft.domain.transporter.TransporterDiscoveryRules;
import dev.voidcraft.domain.transporter.TransporterSystem;
import dev.voidcraft.domain.transporter.TransporterTypes;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.transporter.ActorMove;
import dev.voidcraft.model.transporter.TransportAnchor;
import dev.voidcraft.model.transporter.TransportFaultCode;
import dev.voidcraft.model.transporter.TransportJournalEntry;
import dev.voidcraft.model.transporter.TransportOperationId;
import dev.voidcraft.model.transporter.TransportStage;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0152 Amendment 4's ship-to-ship transport (plan T4), through the real discovery, power and allocation on two fake
 * ships: a passenger lands on the other ship's pad in her frame while both move and turn, groups need a buffer, range
 * and the shield path rule refuse, and a shield turned into the path during the charge aborts before anyone moves.
 */
class TransporterShipToShipIntegrationTest {

    private static final BlockCell SUPPLY = new BlockCell(0, 9, 0);
    private static final BlockCell CORE = new BlockCell(2, 9, 0);
    private static final BlockCell BUFFER = new BlockCell(2, 9, 1);
    private static final BlockCell PAD_A1 = new BlockCell(4, 9, 2);
    private static final BlockCell PAD_A2 = new BlockCell(4, 9, 5);
    private static final BlockCell PAD_B1 = new BlockCell(6, 9, 6);
    private static final BlockCell PAD_B2 = new BlockCell(6, 9, 9);

    private FakeShipWorld world;
    private ShipKey shipA;
    private ShipKey shipB;
    private ComponentRegistry registry;
    private PowerNetworkSystem power;
    private PowerAllocationSystem allocation;
    private IncrementalComponentDiscovery discovery;
    private TransportOperations operations;
    private final Map<UUID, Where> where = new HashMap<>();
    private final Map<UUID, Integer> moved = new HashMap<>();
    private final List<ActorMove> moves = new ArrayList<>();
    private final List<TransportJournalEntry> journal = new ArrayList<>();
    private final Set<TransportOperationId> durable = new HashSet<>();
    private final Map<ShipKey, Set<ShieldRegion>> holding = new HashMap<>();
    private boolean friends = true;
    /** ADR-0152 Amendment 9: whether the rules let A board B, and whether B's rooms are known to A. */
    private boolean boardingAllowed;
    private boolean roomsDisclosed;
    private final dev.voidcraft.domain.alert.ShipAlertSystem alerts = new dev.voidcraft.domain.alert.ShipAlertSystem();
    private final TransportWindowLedger windows = new TransportWindowLedger();
    private long nextPlan = 4_000L;

    private record Where(ShipKey ship, ModelPoint feet) {
    }

    @BeforeEach
    void setUp() {
        world = FakeShipWorld.withOnePlateShip();
        shipA = world.directory().activeShips().iterator().next().ship();
        shipB = world.addPlateShip(FakeShipWorld.OVERWORLD, new WorldPoint(1040, 70, 2000), 1.0);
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
        TransportAffiliation affiliation = (a, b) -> friends;
        operations = new TransportOperations(new TransporterSystem(registry,
                TransporterSystem.PowerPort.ofAllocation(allocation)), new TransportOperations.Ports(world.state(),
                        world.blocks(), Optional.of(world.directory()), new Passengers(), move -> {
                            where.put(move.actor(), new Where(((TransportAnchor.Ship) move.to()).ship(),
                                    ((TransportAnchor.Ship) move.to()).feet()));
                            moved.merge(move.actor(), 1, Integer::sum);
                            moves.add(move);
                        }, new Journal(), Optional.of(new ShieldPathEvaluator(fields, world.state(), windows,
                                affiliation)), affiliation));
        // Plan section 5.8: an inhibitor protects rooms. B's deck around the boarding site is one room of the topology.
        operations.installations().inhibitors().useTopology(ship -> Optional.of(
                new dev.voidcraft.model.atmosphere.CompartmentPublishedView(ship, 1, true, false, java.util.Map.of(
                        new dev.voidcraft.model.atmosphere.CompartmentId(1),
                        new dev.voidcraft.model.atmosphere.CompartmentAggregates(150, 100, false,
                                new BlockCell(10, 10, 10))), java.util.Map.of(),
                        cell -> cell.x() >= 6 && cell.x() <= 11 && cell.y() >= 9 && cell.y() <= 12 && cell.z() >= 6
                                && cell.z() <= 14 ? Optional.of(new dev.voidcraft.model.atmosphere.CompartmentId(1))
                                : Optional.empty())));
        operations.useBoarding(new dev.voidcraft.domain.transporter.TransportBoarding() {
            @Override
            public boolean allows(ShipKey from, ShipKey to) {
                return boardingAllowed;
            }

            @Override
            public boolean disclosed(ShipKey from, ShipKey to, BlockCell floor) {
                return roomsDisclosed;
            }
        });
        operations.useCycleListener(new dev.voidcraft.domain.transporter.TransportIntruderAlerts(alerts, affiliation));
        for (ShipKey ship : List.of(shipA, shipB)) {
            world.suspend(ship);
            world.reload(ship);
        }
        drainDiscovery();
        commit(shipA, new BlockMutation.SetBlock(SUPPLY, PowerTypes.REACTOR_CORE_BLOCK),
                new BlockMutation.SetBlock(new BlockCell(1, 9, 0), PowerTypes.CONDUIT_BLOCK),
                new BlockMutation.SetBlock(new BlockCell(1, 9, 1), PowerTypes.CONDUIT_BLOCK),
                BlockMutation.SetBlock.oriented(CORE, TransporterTypes.CORE_BLOCK, BlockFacing.WEST),
                BlockMutation.SetBlock.oriented(BUFFER, TransporterTypes.BUFFER_BLOCK, BlockFacing.WEST),
                new BlockMutation.SetBlock(PAD_A1, TransporterTypes.PAD_BLOCK),
                new BlockMutation.SetBlock(PAD_A2, TransporterTypes.PAD_BLOCK),
                BlockMutation.SetBlock.oriented(new BlockCell(4, 13, 2), TransporterTypes.EMITTER_BLOCK,
                        BlockFacing.DOWN),
                BlockMutation.SetBlock.oriented(new BlockCell(4, 13, 5), TransporterTypes.EMITTER_BLOCK,
                        BlockFacing.DOWN));
        commit(shipB, new BlockMutation.SetBlock(PAD_B1, TransporterTypes.PAD_BLOCK),
                new BlockMutation.SetBlock(PAD_B2, TransporterTypes.PAD_BLOCK));
        drainDiscovery();
        tick();
    }

    @Test
    @DisplayName("a passenger on A's pad lands on B's pad, in B's frame, once")
    void shipToShip() {
        UUID crew = stand(shipA, PAD_A1);
        start(PAD_A1, shipB, PAD_B1);
        runUntil(() -> moved.containsKey(crew), 60);
        assertEquals(new Where(shipB, slot(PAD_B1)), where.get(crew));
        ShipFrame frame = world.frameOf(shipB);
        WorldPoint expected = frame.toWorld(slot(PAD_B1));
        assertEquals(expected.x(), moves.get(0).resolvedFeet().x(), 1e-9);
        assertEquals(expected.z(), moves.get(0).resolvedFeet().z(), 1e-9);
        runUntil(() -> view().stage().orElseThrow() == TransportStage.TARGETING, 60);
        assertEquals(1, moved.get(crew));
    }

    @Test
    @DisplayName("both ships moving at 100 m/s and B turning: she lands on B's slot and leaves with B's deck velocity")
    void moving() {
        UUID crew = stand(shipA, PAD_A1);
        select(PAD_A1, shipB, PAD_B1);
        operations.lock(handle(shipA), core());
        operations.energize(handle(shipA), core(), 0, Optional.empty(), now());
        WorldVector velocity = new WorldVector(100, 0, 0);
        WorldVector spin = new WorldVector(0, 0.1, 0);
        world.setVelocities(shipA, velocity, new WorldVector(0, 0, 0));
        world.setVelocities(shipB, velocity, spin);
        double yaw = Math.PI / 2;
        for (int ticks = 0; ticks < 500 && !moved.containsKey(crew); ticks++) {
            yaw += 0.1 / 20.0;
            for (ShipKey ship : List.of(shipA, shipB)) {
                ShipFrame frame = world.frameOf(ship);
                world.reposition(ship, new WorldPoint(frame.worldAnchor().x() + 5.0, frame.worldAnchor().y(),
                        frame.worldAnchor().z()), ship.equals(shipB) ? Rotation.ofAxisAngle(0, 1, 0, yaw)
                                : frame.rotation());
            }
            tick();
        }
        assertEquals(1, moved.get(crew));
        assertEquals(new Where(shipB, slot(PAD_B1)), where.get(crew), "landed on her slot in B's own frame");
        ActorMove move = moves.get(0);
        ShipFrame frame = world.frameOf(shipB);
        WorldPoint feet = move.resolvedFeet();
        double rx = feet.x() - frame.worldAnchor().x();
        double rz = feet.z() - frame.worldAnchor().z();
        assertEquals(100 + 0.1 * rz, move.arrivalVelocity().x(), 1e-6, "v + w x r, x");
        assertEquals(-0.1 * rx, move.arrivalVelocity().z(), 1e-6, "v + w x r, z");
    }

    @Test
    @DisplayName("two passengers go together with a buffer; one stepping off is left behind, the other goes")
    void groups() {
        UUID first = stand(shipA, PAD_A1);
        UUID second = stand(shipA, PAD_A2);
        start(PAD_A1, shipB, PAD_B1);
        where.put(second, new Where(shipA, new ModelPoint(12.5, 10, 12.5)));
        runUntil(() -> moved.containsKey(first), 60);
        assertTrue(!moved.containsKey(second), "she stepped off and stays");
        runUntil(() -> view().cooldownTicks() == 0 && view().stage().orElseThrow() == TransportStage.TARGETING,
                600);

        where.clear();
        UUID third = stand(shipA, PAD_A1);
        UUID fourth = stand(shipA, PAD_A2);
        start(PAD_A1, shipB, PAD_B1);
        runUntil(() -> moved.containsKey(third) && moved.containsKey(fourth), 60);
        assertEquals(new Where(shipB, slot(PAD_B1)), where.get(third));
        assertEquals(new Where(shipB, slot(PAD_B2)), where.get(fourth), "the next free pad");
        TransportJournalEntry.Intent intent = (TransportJournalEntry.Intent) journal.stream()
                .filter(TransportJournalEntry.Intent.class::isInstance).reduce((a, b) -> b).orElseThrow();
        assertEquals(2, intent.moves().size(), "one intent names both");
    }

    @Test
    @DisplayName("ENERGIZE SELF from the pad that was not chosen: the operator goes from it, the group with them")
    void selfEnergizeGroupFromAnotherPad() {
        UUID operator = stand(shipA, PAD_A2);
        UUID companion = stand(shipA, PAD_A1);
        select(PAD_A1, shipB, PAD_B1);
        operations.lock(handle(shipA), core());
        assertEquals(Optional.empty(), operations.energize(handle(shipA), core(), 40,
                Optional.of(dev.voidcraft.model.actor.ActorKeys.fromUuid(operator)), now()));
        runUntil(() -> (moved.containsKey(operator) && moved.containsKey(companion))
                || view().lastFault().isPresent(), 600);
        assertEquals(Optional.empty(), view().lastFault());
        assertEquals(Optional.of(padAt(shipA, PAD_A2)), view().sourcePad(), "the source used");
        assertEquals(new Where(shipB, slot(PAD_B1)), where.get(operator), "the operator lands on the chosen pad");
        assertEquals(new Where(shipB, slot(PAD_B2)), where.get(companion), "the group as from the chosen pad");
    }

    @Test
    @DisplayName("ENERGIZE SELF from a pad whose lock cannot hold says why and does not wait: no emitter over it")
    void selfEnergizeFromAPadThatCannotLock() {
        commit(shipA, new BlockMutation.RemoveBlock(new BlockCell(4, 13, 5)));
        drainDiscovery();
        tick();
        UUID operator = stand(shipA, PAD_A2);
        select(PAD_A1, shipB, PAD_B1);
        operations.lock(handle(shipA), core());
        runUntil(() -> view().stage().orElseThrow() == TransportStage.LOCKED, 400);
        operations.energize(handle(shipA), core(), 20,
                Optional.of(dev.voidcraft.model.actor.ActorKeys.fromUuid(operator)), now());
        runUntil(() -> view().lastFault().isPresent(), 60);
        assertEquals(Optional.of(TransportFaultCode.EMITTER_DAMAGED), view().lastFault());
        assertEquals(Optional.of(padAt(shipA, PAD_A2)), view().sourcePad(), "the pad judged is the one shown");
        for (int i = 0; i < 200; i++) {
            tick();
        }
        assertTrue(moved.isEmpty());
        assertTrue(journal.stream().noneMatch(TransportJournalEntry.Intent.class::isInstance), "no intent");
    }

    @Test
    @DisplayName("out of range, an unfriendly ship, and a raised face on the beam's way in each refuse by name")
    void refusals() {
        stand(shipA, PAD_A1);
        friends = false;
        assertEquals(Optional.of(TransportFaultCode.NOT_AUTHORIZED),
                operations.selectTarget(handle(shipA), core(), padAt(shipA, PAD_A1), shipB, padAt(shipB, PAD_B1)));
        friends = true;

        holding.put(shipB, EnumSet.allOf(ShieldRegion.class));
        start(PAD_A1, shipB, PAD_B1);
        runUntil(() -> view().lastFault().isPresent(), 60);
        assertEquals(Optional.of(TransportFaultCode.SHIELD_BLOCKED_DESTINATION), view().lastFault());
        holding.clear();

        holding.put(shipA, EnumSet.allOf(ShieldRegion.class));
        operations.energize(handle(shipA), core(), 0, Optional.empty(), now());
        runUntil(() -> view().lastFault().orElse(null) == TransportFaultCode.SHIELD_BLOCKED_SOURCE, 60);
        holding.clear();

        world.reposition(shipB, new WorldPoint(1000 + 3000, 70, 2000), world.frameOf(shipB).rotation());
        runUntil(() -> view().lastFault().orElse(null) == TransportFaultCode.OUT_OF_RANGE, 60);
        assertEquals(TransportStage.LOCKING, view().stage().orElseThrow(), "no lock holds beyond the core's reach");
        assertTrue(moved.isEmpty());
    }

    @Test
    @DisplayName("Amendment 18: the shield path names the faces crossed, blocked while raised or windowed for a foe")
    void shieldPathVerdict() {
        stand(shipA, PAD_A1);
        start(PAD_A1, shipB, PAD_B1);
        ShieldPathEvaluator.Verdict clear = operations.pathOf(handle(shipA), core(), now());
        assertTrue(clear.exit().isPresent() && clear.entry().isPresent(), "both bubbles are crossed: " + clear);
        assertTrue(clear.exit().orElseThrow().open() && clear.entry().orElseThrow().open(), "nothing raised");
        ShieldRegion entry = clear.entry().orElseThrow().region();
        holding.put(shipB, EnumSet.allOf(ShieldRegion.class));
        ShieldPathEvaluator.Verdict raised = operations.pathOf(handle(shipA), core(), now());
        assertEquals(entry, raised.entry().orElseThrow().region());
        assertFalse(raised.entry().orElseThrow().open(), "B's raised face blocks the way in");
        assertTrue(raised.exit().orElseThrow().open(), "A's own face is not raised");
        holding.clear();
        windows.open(new TransportWindowLedger.Window(shipB, entry, 0, 10_000));
        assertTrue(operations.pathOf(handle(shipA), core(), now()).entry().orElseThrow().open(),
                "a lowered face with a window over it is open to a friendly pair");
        friends = false;
        assertFalse(operations.pathOf(handle(shipA), core(), now()).entry().orElseThrow().open(),
                "and closed to a hostile one, exactly as the beam would find it");
        friends = true;
    }

    @Test
    @DisplayName("a face raised into the path during the charge aborts at the commit: SHIELD_RESTORED, nobody moves")
    void shieldRestored() {
        stand(shipA, PAD_A1);
        start(PAD_A1, shipB, PAD_B1);
        holding.put(shipB, EnumSet.allOf(ShieldRegion.class));
        runUntil(() -> view().stage().orElseThrow() == TransportStage.TARGETING, 60);
        assertEquals(Optional.of(TransportFaultCode.SHIELD_RESTORED), view().lastFault());
        assertTrue(moved.isEmpty());
        assertTrue(journal.get(journal.size() - 1) instanceof TransportJournalEntry.Settled settled
                && settled.outcome() == TransportJournalEntry.Outcome.CANCELLED);
    }

    @Test
    @DisplayName("a fast spin with no emitter at the destination keeps the lock below stable: nobody is sent")
    void spinTooFast() {
        stand(shipA, PAD_A1);
        world.setVelocities(shipB, new WorldVector(0, 0, 0), new WorldVector(0, 0.5, 0));
        select(PAD_A1, shipB, PAD_B1);
        operations.lock(handle(shipA), core());
        operations.energize(handle(shipA), core(), 0, Optional.empty(), now());
        for (int ticks = 0; ticks < 200; ticks++) {
            tick();
        }
        assertEquals(TransportStage.LOCKING, view().stage().orElseThrow());
        assertTrue(view().lockQuality() < 0.75, "quality " + view().lockQuality());
        assertTrue(moved.isEmpty());
    }

    @Test
    @DisplayName("an open window on a friendly ship's face lets the beam through; held for a hostile pair")
    void windows() {
        stand(shipA, PAD_A1);
        windows.open(new TransportWindowLedger.Window(shipB, ShieldRegion.FORWARD, 0, 10_000));
        windows.open(new TransportWindowLedger.Window(shipB, ShieldRegion.AFT, 0, 10_000));
        windows.open(new TransportWindowLedger.Window(shipB, ShieldRegion.PORT, 0, 10_000));
        windows.open(new TransportWindowLedger.Window(shipB, ShieldRegion.STARBOARD, 0, 10_000));
        windows.open(new TransportWindowLedger.Window(shipB, ShieldRegion.DORSAL, 0, 10_000));
        windows.open(new TransportWindowLedger.Window(shipB, ShieldRegion.VENTRAL, 0, 10_000));
        UUID crew = where.keySet().iterator().next();
        start(PAD_A1, shipB, PAD_B1);
        runUntil(() -> moved.containsKey(crew), 60);
        ShieldPathEvaluator hostile = new ShieldPathEvaluator(new ShieldFieldLookup() {
            @Override
            public Optional<Field> fieldOf(ShipKey ship) {
                ShieldFieldGeometry base = ShieldFieldGeometry.standard();
                return Optional.of(new Field(new ShieldFieldGeometry(new ModelPoint(8, 10, 8),
                        new ModelVector(10, 5, 10), base.surfaceEpsilonMetres(), base.maxNormalizedDistance(),
                        base.interiorPolicy(), base.outsidePolicy(), base.tieOrder()), Set.of()));
            }
        }, world.state(), windows, (a, b) -> false);
        WorldPoint from = world.frameOf(shipA).toWorld(slot(PAD_A2));
        WorldPoint to = world.frameOf(shipB).toWorld(slot(PAD_B2));
        assertEquals(Optional.of(TransportFaultCode.SHIELD_BLOCKED_DESTINATION),
                hostile.blocked(handle(shipA), from, handle(shipB), to, now()), "a window is not a hole for them");
    }

    @Test
    @DisplayName("TransportWorldHold: B is held from LOCKED to the end, renewed, and let go at completion and abort")
    void destinationHeldLoaded() {
        List<String> events = new ArrayList<>();
        java.util.Set<dev.voidcraft.domain.transporter.TransportLoadHold.Key> held = new HashSet<>();
        operations.useLoadHold(new dev.voidcraft.domain.transporter.TransportLoadHold() {
            @Override
            public boolean holdLoaded(Key key, dev.voidcraft.model.space.DimensionKey dimension, WorldPoint anchor,
                    long untilTick) {
                assertEquals(new Key(shipA, core()), key);
                WorldPoint expected = world.frameOf(shipB).toWorld(slot(PAD_B1));
                assertEquals(expected.x(), anchor.x(), 1e-6, "anchored at B's destination slot");
                assertEquals(now() + RENEW_TICKS, untilTick);
                if (held.add(key)) {
                    events.add("hold");
                }
                return true;
            }

            @Override
            public void release(Key key) {
                assertTrue(held.remove(key), "released only what was held");
                events.add("release");
            }
        });
        UUID crew = stand(shipA, PAD_A1);
        select(PAD_A1, shipB, PAD_B1);
        tick();
        assertTrue(held.isEmpty(), "not held while only targeting");
        operations.lock(handle(shipA), core());
        runUntil(() -> view().stage().orElseThrow() == TransportStage.LOCKED, 60);
        tick();
        assertEquals(List.of("hold"), events, "held once LOCKED");
        assertTrue(operations.destinationHeld(shipA, core()));
        operations.energize(handle(shipA), core(), 0, Optional.empty(), now());
        runUntil(() -> moved.containsKey(crew), 120);
        assertEquals(1, held.size(), "held through the sequence");
        runUntil(() -> view().stage().orElseThrow() == TransportStage.TARGETING, 60);
        tick();
        assertEquals(List.of("hold", "release"), events, "let go at completion");
        assertFalse(operations.destinationHeld(shipA, core()));

        operations.lock(handle(shipA), core());
        runUntil(() -> view().stage().orElseThrow() == TransportStage.LOCKED, 60);
        tick();
        assertEquals(1, held.size());
        operations.abort(handle(shipA), core(), now());
        runUntil(() -> held.isEmpty(), 10);
        assertEquals(List.of("hold", "release", "hold", "release"), events, "let go at abort");
    }

    /**
     * Plan section 12.3, D-07: a window request. Opening one stands the region down, as {@code TransportWindows} has
     * the shield system do, and enters a window bound to the transport in the ledger the beam's path reads.
     */
    private dev.voidcraft.domain.transporter.TransportWindowRequests requests(boolean[] matchLive) {
        return new dev.voidcraft.domain.transporter.TransportWindowRequests(operations,
                (owner, region, ticks, tick, requester, core) -> {
                    Set<ShieldRegion> raised = EnumSet.noneOf(ShieldRegion.class);
                    raised.addAll(holding.getOrDefault(owner.ship(), Set.of()));
                    raised.remove(region);
                    holding.put(owner.ship(), raised);
                    windows.open(new TransportWindowLedger.Window(owner.ship(), region, tick, tick + ticks,
                            Optional.of(new TransportWindowLedger.Binding(requester, core))));
                    return true;
                }, world.directory(), (a, b) -> friends, () -> matchLive[0]);
    }

    @Test
    @DisplayName("REQUEST WINDOW: auto-approved outside a match, the beam goes through, the window closes when it ends")
    void requestedWindowAutoApproved() {
        UUID crew = stand(shipA, PAD_A1);
        holding.put(shipB, EnumSet.allOf(ShieldRegion.class));
        start(PAD_A1, shipB, PAD_B1);
        runUntil(() -> view().lastFault().isPresent(), 60);
        assertEquals(Optional.of(TransportFaultCode.SHIELD_BLOCKED_DESTINATION), view().lastFault());
        var requests = requests(new boolean[] {false});
        assertTrue(requests.autoApproves(shipB), "on by default outside a match");
        assertEquals(Optional.empty(), requests.request(handle(shipA), core(), now()));
        assertEquals(1, windows.windowsOf(shipB).size(), "one region stood down, the one in the beam's way");
        TransportWindowLedger.Window window = windows.windowsOf(shipB).get(0);
        assertEquals(Optional.of(new TransportWindowLedger.Binding(shipA, core())), window.boundTo());
        assertTrue(window.closesTick() - window.opensTick()
                <= dev.voidcraft.domain.transporter.TransportWindowRequests.WINDOW_TICKS, "never over 200 ticks");
        assertTrue(requests.pendingFor(shipB).isEmpty(), "nothing waits on her Tactical");

        operations.energize(handle(shipA), core(), 0, Optional.empty(), now());
        // P3 asks, every tick, whether each bound window's transport has ended, as the composition root does.
        java.util.function.BooleanSupplier closing = () -> {
            windows.closeEnded((ship, key) -> operations.viewOf(ship, key, now()).flatMap(
                    TransportOperations.OperationView::stage));
            return true;
        };
        runUntil(() -> closing.getAsBoolean() && moved.containsKey(crew), 120);
        assertEquals(new Where(shipB, slot(PAD_B1)), where.get(crew));
        assertEquals(1, windows.windowsOf(shipB).size(), "open while the beam is in its sequence");
        runUntil(() -> closing.getAsBoolean() && view().stage().orElseThrow() == TransportStage.TARGETING, 60);
        closing.getAsBoolean();
        assertTrue(windows.windowsOf(shipB).isEmpty(), "closed early: its transport is over");
    }

    @Test
    @DisplayName("REQUEST WINDOW in a match waits on her Tactical: one a core, approve opens, deny and lapse do not")
    void requestedWindowWaitsOnTactical() {
        stand(shipA, PAD_A1);
        holding.put(shipB, EnumSet.allOf(ShieldRegion.class));
        start(PAD_A1, shipB, PAD_B1);
        runUntil(() -> view().lastFault().isPresent(), 60);
        boolean[] live = {true};
        var requests = requests(live);
        assertFalse(requests.autoApproves(shipB), "off during a match");
        assertEquals(Optional.empty(), requests.request(handle(shipA), core(), now()));
        assertEquals(Optional.empty(), requests.request(handle(shipA), core(), now()), "asked again: still waiting");
        assertEquals(1, requests.pendingFor(shipB).size(), "one request a core");
        assertTrue(windows.windowsOf(shipB).isEmpty(), "nothing opens until she answers");
        long id = requests.pendingFor(shipB).get(0).id();
        assertEquals(Optional.of(TransportFaultCode.STALE_OPERATION), requests.answer(handle(shipA), id, true, now()),
                "only the ship whose region it is answers");
        assertEquals(Optional.empty(), requests.answer(handle(shipB), id, false, now()));
        assertTrue(windows.windowsOf(shipB).isEmpty(), "denied");
        assertTrue(requests.pendingFor(shipB).isEmpty());

        requests.request(handle(shipA), core(), now());
        long lapsing = requests.pendingFor(shipB).get(0).id();
        requests.tick(now() + dev.voidcraft.domain.transporter.TransportWindowRequests.REQUEST_TICKS + 1);
        assertTrue(requests.pendingFor(shipB).isEmpty(), "lapsed after 200 ticks");
        assertEquals(Optional.of(TransportFaultCode.STALE_OPERATION),
                requests.answer(handle(shipB), lapsing, true, now()));

        requests.request(handle(shipA), core(), now());
        assertEquals(Optional.empty(),
                requests.answer(handle(shipB), requests.pendingFor(shipB).get(0).id(), true, now()));
        assertEquals(1, windows.windowsOf(shipB).size(), "approved: open");

        holding.put(shipB, EnumSet.allOf(ShieldRegion.class));
        requests.setPolicy(shipB, true);
        assertTrue(requests.autoApproves(shipB), "her own AUTO beats the match default");
        friends = false;
        assertEquals(Optional.of(TransportFaultCode.NOT_AUTHORIZED), requests.request(handle(shipA), core(), now()),
                "a ship that is not friendly cannot ask");
        friends = true;
        requests.forget(shipB);
        assertFalse(requests.autoApproves(shipB), "forgotten with the ship");
    }

    @Test
    @DisplayName("review: a beam from open space into a ship is held by her raised face")
    void openSpaceIntoARaisedFace() {
        holding.put(shipB, java.util.EnumSet.allOf(ShieldRegion.class));
        ShieldFieldGeometry base = ShieldFieldGeometry.standard();
        ShieldPathEvaluator evaluator = new ShieldPathEvaluator(new ShieldFieldLookup() {
            @Override
            public Optional<Field> fieldOf(ShipKey ship) {
                return Optional.of(new Field(new ShieldFieldGeometry(new ModelPoint(8, 10, 8),
                        new ModelVector(10, 5, 10), base.surfaceEpsilonMetres(), base.maxNormalizedDistance(),
                        base.interiorPolicy(), base.outsidePolicy(), base.tieOrder()),
                        holding.getOrDefault(ship, Set.of())));
            }
        }, world.state(), windows, (a, b) -> true);
        WorldPoint inside = world.frameOf(shipB).toWorld(slot(PAD_B1));
        WorldPoint outside = new WorldPoint(inside.x() + 60, inside.y(), inside.z());
        assertEquals(Optional.of(TransportFaultCode.SHIELD_BLOCKED_DESTINATION),
                evaluator.blockedFromOpenSpace(outside, handle(shipB), inside, now()));
        holding.put(shipB, Set.of());
        assertEquals(Optional.empty(), evaluator.blockedFromOpenSpace(outside, handle(shipB), inside, now()));
    }

    private static final BlockCell B_DECK = new BlockCell(10, 9, 10);
    private static final BlockCell B_INHIBITOR = new BlockCell(12, 9, 10);

    /** B gets her own reactor and a deck cell no pad stands on: a boarding site. */
    private void fitBoardingTarget() {
        commit(shipB, new BlockMutation.SetBlock(new BlockCell(14, 9, 10), PowerTypes.REACTOR_CORE_BLOCK),
                new BlockMutation.SetBlock(new BlockCell(13, 9, 10), PowerTypes.CONDUIT_BLOCK),
                new BlockMutation.SetBlock(B_DECK, new dev.voidcraft.model.block.BlockTypeId("voidcraft",
                        "hull_plate")));
        drainDiscovery();
        tick();
    }

    @Test
    @DisplayName("boarding: refused by the rules, refused into an unknown room, allowed into a known one, alerting B")
    void boarding() {
        fitBoardingTarget();
        friends = false;
        UUID crew = stand(shipA, PAD_A1);
        assertEquals(Optional.of(TransportFaultCode.NOT_AUTHORIZED), operations.selectSite(handle(shipA), core(),
                padAt(shipA, PAD_A1), shipB, B_DECK), "the rules allow no boarding");
        boardingAllowed = true;
        assertEquals(Optional.of(TransportFaultCode.NOT_AUTHORIZED), operations.selectSite(handle(shipA), core(),
                padAt(shipA, PAD_A1), shipB, B_DECK), "the room is not known to them");
        assertEquals(Optional.of(TransportFaultCode.NOT_AUTHORIZED), operations.selectTarget(handle(shipA), core(),
                padAt(shipA, PAD_A1), shipB, padAt(shipB, PAD_B1)), "a hostile ship's pad is never a destination");
        roomsDisclosed = true;
        assertEquals(Optional.empty(), operations.selectSite(handle(shipA), core(), padAt(shipA, PAD_A1), shipB,
                B_DECK));
        operations.lock(handle(shipA), core());
        operations.energize(handle(shipA), core(), 0, Optional.empty(), now());
        runUntil(() -> moved.containsKey(crew), 600);
        assertEquals(new Where(shipB, new ModelPoint(B_DECK.x() + 0.5, B_DECK.y() + 1.0, B_DECK.z() + 0.5)),
                where.get(crew));
        assertTrue(alerts.view(shipB, new dev.voidcraft.model.time.TickStamp(now())).alerts().stream()
                .anyMatch(alert -> alert.kind() == dev.voidcraft.model.alert.ShipAlertKind.INTRUDER_ALERT),
                "B's crew are told");
        assertTrue(alerts.view(shipA, new dev.voidcraft.model.time.TickStamp(now())).alerts().stream()
                .noneMatch(alert -> alert.kind() == dev.voidcraft.model.alert.ShipAlertKind.INTRUDER_ALERT));
    }

    @Test
    @DisplayName("a powered inhibitor over the site refuses the beam at ENERGIZE; one switched on after, at the commit")
    void inhibitor() {
        fitBoardingTarget();
        friends = false;
        boardingAllowed = true;
        roomsDisclosed = true;
        commit(shipB, BlockMutation.SetBlock.oriented(B_INHIBITOR, TransporterTypes.INHIBITOR_BLOCK,
                dev.voidcraft.model.space.BlockFacing.WEST));
        drainDiscovery();
        tick();
        tick();
        UUID crew = stand(shipA, PAD_A1);
        assertEquals(Optional.empty(), operations.selectSite(handle(shipA), core(), padAt(shipA, PAD_A1), shipB,
                B_DECK));
        operations.lock(handle(shipA), core());
        operations.energize(handle(shipA), core(), 0, Optional.empty(), now());
        runUntil(() -> view().lastFault().orElse(null) == TransportFaultCode.INHIBITED_DESTINATION, 600);
        assertTrue(moved.isEmpty());
        commit(shipB, new BlockMutation.SetBlock(B_INHIBITOR, dev.voidcraft.model.block.BlockTypeId.AIR));
        drainDiscovery();
        tick();
        operations.energize(handle(shipA), core(), 0, Optional.empty(), now());
        runUntil(() -> view().stage().orElseThrow() == TransportStage.ENERGIZING, 600);
        commit(shipB, BlockMutation.SetBlock.oriented(B_INHIBITOR, TransporterTypes.INHIBITOR_BLOCK,
                dev.voidcraft.model.space.BlockFacing.WEST));
        drainDiscovery();
        runUntil(() -> view().stage().orElseThrow() == TransportStage.TARGETING, 100);
        assertFalse(moved.containsKey(crew), "re-checked at the commit");
        assertEquals(Optional.of(TransportFaultCode.INHIBITED_DESTINATION), view().lastFault());
    }

    // ----------------------------------------------------------------------------------------------- helpers

    private void start(BlockCell source, ShipKey destinationShip, BlockCell destination) {
        select(source, destinationShip, destination);
        operations.lock(handle(shipA), core());
        operations.energize(handle(shipA), core(), 0, Optional.empty(), now());
        runUntil(() -> view().stage().orElseThrow() == TransportStage.ENERGIZING
                || view().lastFault().isPresent(), 600);
    }

    private void select(BlockCell source, ShipKey destinationShip, BlockCell destination) {
        assertEquals(Optional.empty(), operations.selectTarget(handle(shipA), core(), padAt(shipA, source),
                destinationShip, padAt(destinationShip, destination)));
    }

    private UUID stand(ShipKey ship, BlockCell pad) {
        UUID actor = UUID.randomUUID();
        where.put(actor, new Where(ship, slot(pad)));
        return actor;
    }

    private static ModelPoint slot(BlockCell pad) {
        return new ModelPoint(pad.x() + 0.5, pad.y() + 1.0, pad.z() + 0.5);
    }

    private TransportOperations.OperationView view() {
        return operations.viewOf(shipA, core(), now()).orElseThrow();
    }

    private ComponentKey core() {
        return registry.byCapability(shipA, TransporterTypes.CONTROL).get(0).key();
    }

    private ComponentKey padAt(ShipKey ship, BlockCell cell) {
        return registry.byCapability(ship, TransporterTypes.BINDABLE).stream()
                .filter(record -> record.placement().cell().equals(cell)).findFirst().orElseThrow().key();
    }

    private ShipHandle handle(ShipKey ship) {
        return world.handleOf(ship);
    }

    private long now() {
        return world.tick().tick();
    }

    private int runUntil(java.util.function.BooleanSupplier condition, int limit) {
        for (int ran = 1; ran <= limit; ran++) {
            tick();
            if (condition.getAsBoolean()) {
                return ran;
            }
        }
        throw new AssertionError("not reached in " + limit + " ticks: " + view());
    }

    private void tick() {
        for (int attempts = 0; attempts < 1_000 && (power.published(shipA).isEmpty() || power.dirty(shipA)
                || power.dirty(shipB)); attempts++) {
            power.pumpTopology();
        }
        long now = now();
        for (ShipKey ship : List.of(shipA, shipB)) {
            operations.declareDemand(handle(ship));
        }
        allocation.solve(handle(shipA), world.tick()).orElseThrow();
        if (power.published(shipB).isPresent()) {
            allocation.solve(handle(shipB), world.tick());
        }
        for (ShipKey ship : List.of(shipA, shipB)) {
            operations.step(handle(ship), now);
            operations.resolve(handle(ship), now);
            operations.commit(handle(ship), now);
        }
        world.advanceTick();
    }

    private void commit(ShipKey ship, BlockMutation... mutations) {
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

    /** Where each player is, kept in the frame of the ship they stand on, so they ride her when she moves. */
    private final class Passengers implements TransportPassengerPort {
        @Override
        public List<Passenger> standingOn(ShipHandle on, BlockCell pad) {
            List<Passenger> found = new ArrayList<>();
            for (Map.Entry<UUID, Where> entry : where.entrySet()) {
                Optional<Passenger> passenger = find(entry.getKey(), on);
                if (passenger.isPresent() && TransportOperations.standingOn(pad, passenger.orElseThrow().feet())) {
                    found.add(passenger.orElseThrow());
                }
            }
            return found;
        }

        @Override
        public Optional<Passenger> find(UUID actor, ShipHandle on) {
            Where at = where.get(actor);
            if (at == null) {
                return Optional.empty();
            }
            WorldPoint world0 = world.frameOf(at.ship()).toWorld(at.feet());
            return Optional.of(new Passenger(actor, world.frameOf(on.ship()).toModel(world0), 0.0));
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
