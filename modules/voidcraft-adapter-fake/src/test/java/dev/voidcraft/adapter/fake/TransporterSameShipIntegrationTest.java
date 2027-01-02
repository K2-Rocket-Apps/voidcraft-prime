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
 * ADR-0152 Amendment 3's same-ship transport through the real discovery, power topology and allocation (plan T3): a
 * passenger on one pad is moved to the other exactly once, and every T3 refusal is reachable and named.
 */
class TransporterSameShipIntegrationTest {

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
                    feet.put(move.actor(), ((TransportAnchor.Ship) move.to()).feet());
                    moved.merge(move.actor(), 1, Integer::sum);
                }, new Journal()));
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
    @DisplayName("pad to pad: a passenger on A arrives on B once, at tick 32 of the sequence, and the journal settles")
    void padToPad() {
        UUID crew = stand(PAD_A);
        select(PAD_A, PAD_B);
        assertEquals(Optional.empty(), operations.lock(handle(), core()));
        assertEquals(Optional.empty(), operations.energize(handle(), core(), 0, Optional.empty(), now()));
        int energizedAt = runUntil(() -> view().stage().orElseThrow() == TransportStage.ENERGIZING, 400);
        assertTrue(energizedAt > 0, "the capacitor filled and the sequence began");
        int committedAt = runUntil(() -> moved.containsKey(crew), 100);
        assertEquals(32, committedAt, "moved at the commit tick");
        assertTrue(standing(PAD_B, feet.get(crew)), "on pad B");
        runUntil(() -> view().stage().orElseThrow() == TransportStage.TARGETING, 100);
        assertEquals(1, moved.get(crew), "exactly once");
        assertEquals(List.of(TransportJournalEntry.Intent.class, TransportJournalEntry.Committed.class,
                TransportJournalEntry.Settled.class), journal.stream().map(Object::getClass).toList());
        assertEquals(TransportJournalEntry.Outcome.COMPLETED, ((TransportJournalEntry.Settled) journal.get(2))
                .outcome());
        assertTrue(view().cooldownTicks() > 0, "the installation cools down");
        // inspect transporter reads every view, counted from the last tick the operations ran (one before now here),
        // so the cooldown left is the same within that tick, never the tick it ends at.
        assertTrue(Math.abs(view().cooldownTicks() - operations.viewsOf(ship).get(0).cooldownTicks()) <= 1,
                "every view counts the cooldown that is left, not its end tick: " + view().cooldownTicks() + " and "
                        + operations.viewsOf(ship).get(0).cooldownTicks());
        assertTrue(operations.installations().installationOf(ship, core()).orElseThrow().heat() > 0, "and heats");
        assertEquals(1, view().transports());
        assertEquals(List.of("started 1", "committed 1", "ended true"), cycle,
                "the presentation hears the start, the move and the end, once each");
        assertEquals(32L, cycleTicks.get(1) - cycleTicks.get(0), "the move is told at the sequence's tick 32");
    }

    @Test
    @DisplayName("the parts move with the stage: targeted, scanning, charging, beaming, settling, then idle again")
    void partsMoveWithTheStage() {
        stand(PAD_A);
        select(PAD_A, PAD_B);
        assertEquals(TransportOperations.PartMotion.IDLE, operations.looksOf(ship).get(CORE).motion());
        assertEquals(TransportOperations.PartMotion.TARGETED, operations.looksOf(ship).get(PAD_B).motion(),
                "the chosen destination pad chases");
        assertEquals(Optional.empty(), operations.lock(handle(), core()));
        assertEquals(TransportStage.LOCKING, view().stage().orElseThrow());
        assertEquals(TransportOperations.PartMotion.SCANNING, operations.looksOf(ship).get(CORE).motion(),
                "locking scans for the pattern");
        assertEquals(TransportOperations.PartMotion.TARGETED, operations.looksOf(ship).get(PAD_B).motion());
        runUntil(() -> view().stage().orElseThrow() == TransportStage.LOCKED, 200);
        TransportOperations.PartLook charging = operations.looksOf(ship).get(CORE);
        assertEquals(TransportOperations.PartMotion.CHARGING, charging.motion(), "locked: the capacitor builds");
        assertEquals(TransportOperations.PartMotion.CHARGING, operations.looksOf(ship).get(PAD_A).motion());
        assertEquals(0, operations.looksOf(ship).get(PAD_A).charge(), "only the core shows a charge");
        assertEquals(Optional.empty(), operations.energize(handle(), core(), 0, Optional.empty(), now()));
        java.util.Set<Integer> charges = new java.util.TreeSet<>();
        runUntil(() -> {
            charges.add(operations.looksOf(ship).get(CORE).charge());
            return view().stage().orElseThrow() == TransportStage.ENERGIZING;
        }, 400);
        assertTrue(charges.size() > 1, "the core's charge climbs as the capacitor fills: " + charges);
        assertEquals(TransportOperations.PartMotion.BEAMING, operations.looksOf(ship).get(PAD_B).motion());
        assertEquals(TransportOperations.MAX_CHARGE, operations.looksOf(ship).get(CORE).charge());
        runUntil(() -> view().stage().orElseThrow() == TransportStage.MATERIALIZING, 100);
        assertEquals(TransportOperations.PartMotion.SETTLING, operations.looksOf(ship).get(PAD_A).motion());
        runUntil(() -> view().stage().orElseThrow() == TransportStage.TARGETING, 100);
        assertEquals(TransportOperations.PartMotion.IDLE, operations.looksOf(ship).get(CORE).motion());
        assertEquals(0, operations.looksOf(ship).get(CORE).charge());
    }

    @Test
    @DisplayName("nobody on the pad, two on it, or someone on the destination: refused, nobody moves")
    void passengerRefusals() {
        select(PAD_A, PAD_B);
        operations.lock(handle(), core());
        operations.energize(handle(), core(), 0, Optional.empty(), now());
        runUntil(() -> view().lastFault().isPresent(), 400);
        assertEquals(Optional.of(TransportFaultCode.NO_PASSENGER), view().lastFault());

        stand(PAD_A);
        stand(PAD_A);
        operations.energize(handle(), core(), 0, Optional.empty(), now());
        runUntil(() -> view().lastFault().orElse(null) == TransportFaultCode.PAD_OBSTRUCTED, 50);
        assertEquals(Optional.of(TransportFaultCode.PAD_OBSTRUCTED), view().lastFault());

        feet.clear();
        stand(PAD_A);
        stand(PAD_B);
        operations.energize(handle(), core(), 0, Optional.empty(), now());
        runUntil(() -> view().lastFault().orElse(null) == TransportFaultCode.DESTINATION_OCCUPIED, 50);
        assertEquals(Optional.of(TransportFaultCode.DESTINATION_OCCUPIED), view().lastFault());
        assertTrue(moved.isEmpty());
        assertTrue(journal.isEmpty(), "no intent for a refused energize");
    }

    @Test
    @DisplayName("a block over the destination pad is DESTINATION_UNSAFE")
    void obstructedDestination() {
        commit(new BlockMutation.SetBlock(new BlockCell(PAD_B.x(), PAD_B.y() + 2, PAD_B.z()), FakeShipWorld.STONE));
        drainDiscovery();
        stand(PAD_A);
        select(PAD_A, PAD_B);
        operations.lock(handle(), core());
        operations.energize(handle(), core(), 0, Optional.empty(), now());
        runUntil(() -> view().lastFault().isPresent(), 400);
        assertEquals(Optional.of(TransportFaultCode.DESTINATION_UNSAFE), view().lastFault());
        assertTrue(moved.isEmpty());
    }

    @Test
    @DisplayName("a passenger who steps off before the commit is not moved; the operation cancels and still cools")
    void steppedOff() {
        UUID crew = stand(PAD_A);
        start();
        feet.put(crew, new ModelPoint(10.5, 10.0, 10.5));
        runUntil(() -> view().stage().orElseThrow() == TransportStage.TARGETING, 60);
        assertEquals(Optional.of(TransportFaultCode.ACTOR_INTERRUPTED), view().lastFault());
        assertTrue(moved.isEmpty());
        assertEquals(TransportJournalEntry.Outcome.CANCELLED, lastSettlement());
        assertTrue(view().cooldownTicks() > 0, "a sequence that began costs its cooldown");
    }

    @Test
    @DisplayName("a landing site: evaluated, chosen, and the passenger lands on its floor once, as on a pad")
    void toASite() {
        commit(new BlockMutation.SetBlock(DECK, PLATE));
        drainDiscovery();
        tick();
        UUID crew = stand(PAD_A);
        UUID other = stand(DECK);
        assertEquals(Optional.of(TransportFaultCode.DESTINATION_OCCUPIED),
                operations.selectSite(handle(), core(), padAt(PAD_A), ship, DECK), "someone stands there");
        feet.remove(other);
        BlockCell nowhere = new BlockCell(9, 9, 9);
        List<TransportOperations.SiteVerdict> verdicts = operations.evaluateSites(handle(), core(), ship,
                List.of(DECK, nowhere), cell -> false, now());
        assertEquals(dev.voidcraft.model.transporter.LandingMarkerColour.GREEN, verdicts.get(0).colour(),
                verdicts.get(0).toString());
        assertEquals(dev.voidcraft.model.transporter.LandingMarkerColour.RED, verdicts.get(1).colour());
        assertTrue(verdicts.get(1).reasons().contains(dev.voidcraft.model.transporter.LandingMarkerReason.NO_FLOOR));
        assertTrue(operations.evaluateSites(handle(), core(), ship, List.of(DECK), cell -> true, now()).get(0)
                .reasons().contains(dev.voidcraft.model.transporter.LandingMarkerReason.VACUUM));
        assertEquals(Optional.empty(), operations.selectSite(handle(), core(), padAt(PAD_A), ship, DECK));
        assertEquals(Optional.of(DECK), view().destinationSite());
        assertEquals(Optional.empty(), view().destinationPad());
        assertEquals(Optional.empty(), operations.lock(handle(), core()));
        assertEquals(Optional.empty(), operations.energize(handle(), core(), 0, Optional.empty(), now()));
        runUntil(() -> moved.containsKey(crew), 500);
        assertTrue(standing(DECK, feet.get(crew)), "on the site's floor: " + feet.get(crew));
        runUntil(() -> view().stage().orElseThrow() == TransportStage.TARGETING, 100);
        assertEquals(1, moved.get(crew), "exactly once");
        assertEquals(TransportJournalEntry.Outcome.COMPLETED, lastSettlement());
    }

    @Test
    @DisplayName("a vacuum site is AMBER, offered once acknowledged, landed on only suited, acknowledged once")
    void vacuumSiteNeedsAcknowledgementAndASuit() {
        commit(new BlockMutation.SetBlock(DECK, PLATE));
        drainDiscovery();
        tick();
        Set<BlockCell> breached = new HashSet<>(Set.of(DECK));
        Set<UUID> suited = new HashSet<>();
        operations.useVacuum((vacuumShip, floor) -> vacuumShip.equals(ship) && breached.contains(floor),
                suited::contains);
        UUID crew = stand(PAD_A);
        TransportOperations.SiteVerdict verdict = operations.evaluateSites(handle(), core(), ship, List.of(DECK),
                cell -> breached.contains(cell), now()).get(0);
        assertEquals(dev.voidcraft.model.transporter.LandingMarkerColour.AMBER, verdict.colour(), verdict.toString());
        assertTrue(verdict.reasons().contains(dev.voidcraft.model.transporter.LandingMarkerReason.VACUUM));
        assertEquals(Optional.of(TransportFaultCode.VACUUM_NOT_ACKNOWLEDGED),
                operations.selectSite(handle(), core(), padAt(PAD_A), ship, DECK), "not offered unacknowledged");

        assertEquals(Optional.empty(), operations.acknowledgeVacuum(handle(), core(), true));
        assertTrue(operations.vacuumAcknowledged(ship, core()));
        assertEquals(Optional.empty(), operations.selectSite(handle(), core(), padAt(PAD_A), ship, DECK));
        operations.lock(handle(), core());
        assertEquals(Optional.empty(), operations.energize(handle(), core(), 0, Optional.empty(), now()));
        runUntil(() -> view().lastFault().isPresent(), 400);
        assertEquals(Optional.of(TransportFaultCode.VACUUM_UNSUITED), view().lastFault(), "no sealed suit");
        assertFalse(moved.containsKey(crew));
        suited.add(crew);
        assertEquals(Optional.empty(), operations.energize(handle(), core(), 0, Optional.empty(), now()));
        runUntil(() -> moved.containsKey(crew), 500);
        assertTrue(standing(DECK, feet.get(crew)));
        runUntil(() -> view().stage().orElseThrow() == TransportStage.TARGETING, 100);
        assertFalse(operations.vacuumAcknowledged(ship, core()), "one acknowledgement, one transport");
    }

    @Test
    @DisplayName("a site that turns to vacuum after ENERGIZE aborts at the commit unless acknowledged and suited")
    void aSiteBreachedAfterEnergize() {
        commit(new BlockMutation.SetBlock(DECK, PLATE));
        drainDiscovery();
        tick();
        Set<BlockCell> breached = new HashSet<>();
        operations.useVacuum((vacuumShip, floor) -> breached.contains(floor), actor -> false);
        UUID crew = stand(PAD_A);
        assertEquals(Optional.empty(), operations.selectSite(handle(), core(), padAt(PAD_A), ship, DECK));
        operations.lock(handle(), core());
        assertEquals(Optional.empty(), operations.energize(handle(), core(), 0, Optional.empty(), now()));
        runUntil(() -> view().stage().orElseThrow() == TransportStage.ENERGIZING, 400);
        breached.add(DECK);
        runUntil(() -> view().stage().orElseThrow() == TransportStage.TARGETING, 100);
        assertFalse(moved.containsKey(crew), "re-validated at the commit");
        assertEquals(Optional.of(TransportFaultCode.VACUUM_NOT_ACKNOWLEDGED), view().lastFault());
        assertEquals(TransportJournalEntry.Outcome.CANCELLED, lastSettlement());
    }

    @Test
    @DisplayName("a block put on a site after ENERGIZE refuses the commit, and nobody is moved")
    void aSiteFilledAfterEnergize() {
        commit(new BlockMutation.SetBlock(DECK, PLATE));
        drainDiscovery();
        tick();
        UUID crew = stand(PAD_A);
        assertEquals(Optional.empty(), operations.selectSite(handle(), core(), padAt(PAD_A), ship, DECK));
        operations.lock(handle(), core());
        operations.energize(handle(), core(), 0, Optional.empty(), now());
        runUntil(() -> view().stage().orElseThrow() == TransportStage.ENERGIZING, 400);
        commit(new BlockMutation.SetBlock(new BlockCell(DECK.x(), DECK.y() + 1, DECK.z()), PLATE));
        runUntil(() -> view().stage().orElseThrow() == TransportStage.TARGETING, 100);
        assertTrue(moved.isEmpty(), "re-validated at the commit");
        assertEquals(Optional.of(TransportFaultCode.DESTINATION_UNSAFE), view().lastFault());
        assertFalse(moved.containsKey(crew));
    }

    @Test
    @DisplayName("ABORT before the commit cancels; after it, it is refused")
    void abort() {
        stand(PAD_A);
        start();
        assertEquals(Optional.empty(), operations.abort(handle(), core(), now()));
        assertEquals(TransportJournalEntry.Outcome.CANCELLED, lastSettlement());
        assertTrue(moved.isEmpty());
        assertEquals(List.of("started 1", "ended false"), cycle, "a cancel is told as an end with nobody moved");
    }

    @Test
    @DisplayName("a journal that never says durable aborts the sequence at tick 28: JOURNAL_NOT_DURABLE")
    void journalNotDurable() {
        journalWorks = false;
        stand(PAD_A);
        start();
        runUntil(() -> view().stage().orElseThrow() == TransportStage.TARGETING, 60);
        assertEquals(Optional.of(TransportFaultCode.JOURNAL_NOT_DURABLE), view().lastFault());
        assertTrue(moved.isEmpty(), "nobody commits without a durable intent");
    }

    @Test
    @DisplayName("cut power mid-sequence: POWER_INTERRUPTED, nobody moves")
    void powerLoss() {
        stand(PAD_A);
        start();
        commit(new BlockMutation.RemoveBlock(CONDUIT));
        drainDiscovery();
        runUntil(() -> view().stage().orElseThrow() == TransportStage.TARGETING, 60);
        assertEquals(Optional.of(TransportFaultCode.POWER_INTERRUPTED), view().lastFault());
        assertTrue(moved.isEmpty());
    }

    @Test
    @DisplayName("a second energize while cooling down is COOLING_DOWN; a destroyed core cancels and is CORE_OFFLINE")
    void cooldownAndDamage() {
        UUID crew = stand(PAD_A);
        start();
        runUntil(() -> moved.containsKey(crew), 60);
        runUntil(() -> view().stage().orElseThrow() == TransportStage.TARGETING, 60);
        feet.clear();
        stand(PAD_B);
        select(PAD_B, PAD_A);
        operations.lock(handle(), core());
        assertEquals(Optional.of(TransportFaultCode.COOLING_DOWN),
                operations.energize(handle(), core(), 0, Optional.empty(), now()));

        ComponentRecord record = registry.byCapability(ship, TransporterTypes.CONTROL).get(0);
        registry.update(record.key(), ship, record.revision(), new ComponentHealth(0, record.health().maximum()),
                ComponentOperatingState.DESTROYED, record.extension(), ComponentCause.DAMAGE, world.tick())
                .orElseThrow();
        tick();
        assertEquals(Optional.of(TransportFaultCode.CORE_OFFLINE),
                operations.energize(handle(), core(), 0, Optional.empty(), now()));
    }

    @Test
    @DisplayName("ENERGIZE SELF: the operator steps onto the pad during the countdown and is sent;"
            + " on no pad, NO_PASSENGER")
    void selfEnergize() {
        UUID operator = UUID.randomUUID();
        select(PAD_A, PAD_B);
        operations.lock(handle(), core());
        assertEquals(Optional.empty(), operations.energize(handle(), core(), 40,
                Optional.of(ActorKeys.fromUuid(operator)), now()));
        tick();
        feet.put(operator, new ModelPoint(PAD_A.x() + 0.5, PAD_A.y() + 1.0, PAD_A.z() + 0.5));
        runUntil(() -> moved.containsKey(operator), 600);
        assertEquals(1, moved.get(operator));

        runUntil(() -> view().cooldownTicks() == 0 && view().stage().orElseThrow() == TransportStage.TARGETING, 600);
        select(PAD_B, PAD_A);
        operations.lock(handle(), core());
        feet.put(operator, new ModelPoint(12.5, 10.0, 12.5));
        // On no pad at all: nobody is on a source pad for them. They never stepped off one (ACTOR_INTERRUPTED was
        // said here before the self-energize looked at every pad of the installation).
        operations.energize(handle(), core(), 20, Optional.of(ActorKeys.fromUuid(operator)), now());
        runUntil(() -> view().lastFault().orElse(null) == TransportFaultCode.NO_PASSENGER, 60);
        assertEquals(Optional.of(TransportFaultCode.NO_PASSENGER), view().lastFault());
        assertEquals(1, moved.get(operator), "not sent again");
    }

    @Test
    @DisplayName("ENERGIZE SELF from the other pad: the pad they walked onto is the source;"
            + " the one on the chosen pad stays")
    void selfEnergizeFromAnotherPad() {
        commit(new BlockMutation.SetBlock(DECK, PLATE));
        drainDiscovery();
        tick();
        UUID operator = UUID.randomUUID();
        assertEquals(Optional.empty(), operations.selectSite(handle(), core(), padAt(PAD_A), ship, DECK));
        operations.lock(handle(), core());
        assertEquals(Optional.empty(), operations.energize(handle(), core(), 40,
                Optional.of(ActorKeys.fromUuid(operator)), now()));
        feet.put(operator, new ModelPoint(PAD_A.x() + 0.5, PAD_A.y() + 1.0, PAD_A.z() + 0.5));
        for (int i = 0; i < 10; i++) {
            tick();
        }
        // They walk over to the other pad before the countdown ends; somebody else steps onto the chosen one.
        feet.put(operator, new ModelPoint(PAD_B.x() + 0.5, PAD_B.y() + 1.0, PAD_B.z() + 0.5));
        UUID bystander = stand(PAD_A);
        runUntil(() -> moved.containsKey(operator) || view().lastFault().isPresent(), 600);
        assertEquals(Optional.empty(), view().lastFault());
        assertTrue(standing(DECK, feet.get(operator)), "landed on the site: " + feet.get(operator));
        assertEquals(Optional.of(padAt(PAD_B)), view().sourcePad(), "the console shows the pad that was used");
        runUntil(() -> view().stage().orElseThrow() == TransportStage.TARGETING, 100);
        assertEquals(1, moved.get(operator));
        assertFalse(moved.containsKey(bystander), "nobody who did not ask goes in their place or with them");
    }

    @Test
    @DisplayName("ENERGIZE SELF onto the chosen destination pad: DESTINATION_OCCUPIED, nobody moves,"
            + " the source unchanged")
    void selfEnergizeOnTheDestination() {
        UUID operator = UUID.randomUUID();
        select(PAD_A, PAD_B);
        operations.lock(handle(), core());
        operations.energize(handle(), core(), 20, Optional.of(ActorKeys.fromUuid(operator)), now());
        feet.put(operator, new ModelPoint(PAD_B.x() + 0.5, PAD_B.y() + 1.0, PAD_B.z() + 0.5));
        runUntil(() -> view().lastFault().isPresent(), 60);
        assertEquals(Optional.of(TransportFaultCode.DESTINATION_OCCUPIED), view().lastFault());
        assertEquals(Optional.of(padAt(PAD_A)), view().sourcePad());
        for (int i = 0; i < 100; i++) {
            tick();
        }
        assertTrue(moved.isEmpty());
        assertTrue(journal.isEmpty(), "no intent");
    }

    @Test
    @DisplayName("ENERGIZE SELF with someone else on the operator's pad: PAD_OBSTRUCTED;"
            + " absent with a stranger on the chosen pad: NO_PASSENGER, and the stranger stays")
    void selfEnergizeObstructedOrAbsent() {
        commit(new BlockMutation.SetBlock(DECK, PLATE));
        drainDiscovery();
        tick();
        UUID operator = UUID.randomUUID();
        assertEquals(Optional.empty(), operations.selectSite(handle(), core(), padAt(PAD_A), ship, DECK));
        operations.lock(handle(), core());
        feet.put(operator, new ModelPoint(PAD_B.x() + 0.5, PAD_B.y() + 1.0, PAD_B.z() + 0.5));
        UUID companion = stand(PAD_B);
        operations.energize(handle(), core(), 20, Optional.of(ActorKeys.fromUuid(operator)), now());
        runUntil(() -> view().lastFault().isPresent(), 400);
        assertEquals(Optional.of(TransportFaultCode.PAD_OBSTRUCTED), view().lastFault());

        feet.clear();
        UUID stranger = stand(PAD_A);
        feet.put(operator, new ModelPoint(12.5, 10.0, 12.5));
        operations.energize(handle(), core(), 20, Optional.of(ActorKeys.fromUuid(operator)), now());
        runUntil(() -> view().lastFault().orElse(null) == TransportFaultCode.NO_PASSENGER, 60);
        for (int i = 0; i < 100; i++) {
            tick();
        }
        assertTrue(moved.isEmpty(), "neither " + companion + " nor " + stranger + " nor the operator moved");
        assertTrue(journal.isEmpty(), "no intent");
    }

    @Test
    @DisplayName("ENERGIZE SELF: an operator who steps off after the countdown, while the capacitor still fills, is not"
            + " replaced by whoever steps on")
    void selfEnergizeNobodyInTheirPlace() {
        UUID operator = stand(PAD_A);
        select(PAD_A, PAD_B);
        operations.lock(handle(), core());
        // A short countdown that ends while the capacitor still fills: the request waits for a full capacitor, and
        // the passengers are read only then.
        operations.energize(handle(), core(), 1, Optional.of(ActorKeys.fromUuid(operator)), now());
        tick();
        tick();
        assertTrue(view().selfCountdownTicks() < 0, "the countdown ended");
        assertEquals(Optional.of(TransportStage.LOCKED), view().stage());
        assertTrue(view().capacitor() < view().requiredEnergy(), "the test reaches the gap: " + view());
        assertEquals(Optional.empty(), view().lastFault());
        feet.remove(operator);
        UUID stranger = stand(PAD_A);
        runUntil(() -> view().lastFault().isPresent() || !moved.isEmpty(), 600);
        assertFalse(moved.containsKey(stranger), "a stranger is never sent in the operator's place");
        assertEquals(Optional.of(TransportFaultCode.ACTOR_INTERRUPTED), view().lastFault());
    }

    @Test
    @DisplayName("STANDBY draws nothing, refuses to lock, and coming back works")
    void standby() {
        assertEquals(Optional.empty(), operations.setStandby(handle(), core(), true, now()));
        tick();
        assertEquals(0, operations.installations().installationOf(ship, core()).orElseThrow().coreDemand());
        select(PAD_A, PAD_B);
        assertEquals(Optional.of(TransportFaultCode.STANDBY), operations.lock(handle(), core()));
        operations.setStandby(handle(), core(), false, now());
        assertEquals(Optional.empty(), operations.lock(handle(), core()));
    }

    @Test
    @DisplayName("revoking the requester aborts their pre-commit cycle and leaves another officer's lock")
    void revocationAbortsOnlyTheRequestersCycle() {
        stand(PAD_A);
        select(PAD_A, PAD_B);
        UUID officer = UUID.randomUUID();
        operations.attribute(ship, core(), ActorKeys.fromUuid(officer));
        assertEquals(Optional.empty(), operations.lock(handle(), core()));
        assertEquals(1, operations.abortAttributed(ship, officer, now()));
        assertEquals(TransportStage.TARGETING, view().stage().orElseThrow());
        UUID other = UUID.randomUUID();
        operations.attribute(ship, core(), ActorKeys.fromUuid(other));
        assertEquals(Optional.empty(), operations.lock(handle(), core()));
        assertEquals(0, operations.abortAttributed(ship, officer, now()));
        assertEquals(TransportStage.LOCKING, view().stage().orElseThrow());
        operations.energize(handle(), core(), 0, Optional.empty(), now());
        runUntil(() -> view().stage().orElseThrow() == TransportStage.ENERGIZING, 400);
        assertEquals(1, operations.abortAttributed(ship, other, now()));
        assertEquals(TransportStage.TARGETING, view().stage().orElseThrow());
        assertTrue(moved.isEmpty(), "nobody moves after the requester loses permission");
    }

    // ----------------------------------------------------------------------------------------------- helpers

    private void start() {
        select(PAD_A, PAD_B);
        operations.lock(handle(), core());
        operations.energize(handle(), core(), 0, Optional.empty(), now());
        runUntil(() -> view().stage().orElseThrow() == TransportStage.ENERGIZING, 400);
        tick();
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

    @Test
    @DisplayName("the operator pressing ABORT after the commit is refused and the passenger is not moved back")
    void noAbortAfterCommit() {
        UUID crew = stand(PAD_A);
        start();
        runUntil(() -> moved.containsKey(crew), 60);
        assertFalse(operations.abort(handle(), core(), now()).isEmpty());
        runUntil(() -> view().stage().orElseThrow() == TransportStage.TARGETING, 60);
        assertEquals(1, moved.get(crew));
    }
}
