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
import dev.voidcraft.domain.transporter.CommunicatorRegistry;
import dev.voidcraft.domain.transporter.CommunicatorSeal;
import dev.voidcraft.domain.transporter.TransportJournalPort;
import dev.voidcraft.domain.transporter.TransportOperations;
import dev.voidcraft.domain.transporter.TransportPassengerPort;
import dev.voidcraft.domain.transporter.TransportRecallService;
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
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.transporter.TransportAnchor;
import dev.voidcraft.model.transporter.TransportFaultCode;
import dev.voidcraft.model.transporter.TransportJournalEntry;
import dev.voidcraft.model.transporter.TransportOperationId;
import dev.voidcraft.model.transporter.TransportOperationKind;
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
 * ADR-0152 Amendment 8's recall through the real discovery, power and allocation (plan T9): a paired crew member in
 * space is beamed onto a free home pad once; forged, revoked and foreign communicators, the consent matrix, range,
 * a full ship and a holder who moves off are each refused by name.
 */
class TransporterRecallIntegrationTest {

    private static final BlockCell SUPPLY = new BlockCell(0, 9, 0);
    private static final BlockCell CONDUIT = new BlockCell(1, 9, 0);
    private static final BlockCell CORE = new BlockCell(2, 9, 0);
    private static final BlockCell PAD_A = new BlockCell(4, 9, 2);
    private static final BlockCell PAD_B = new BlockCell(4, 9, 5);

    private FakeShipWorld world;
    private ShipKey ship;
    private ComponentRegistry registry;
    private PowerNetworkSystem power;
    private PowerAllocationSystem allocation;
    private IncrementalComponentDiscovery discovery;
    private TransportOperations operations;
    private CommunicatorRegistry communicators;
    private TransportRecallService recalls;
    private final Map<UUID, ModelPoint> aboard = new LinkedHashMap<>();
    private final Map<UUID, WorldPoint> away = new LinkedHashMap<>();
    private final Map<UUID, Double> health = new HashMap<>();
    private final Map<UUID, Integer> moved = new HashMap<>();
    private final List<TransportJournalEntry> journal = new ArrayList<>();
    private final List<TransportRecallService.Prompt> prompts = new ArrayList<>();
    private long nextPlan = 3_500L;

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
                java.util.Optional.of(world.directory()), new Passengers(), move -> {
                    away.remove(move.actor());
                    aboard.put(move.actor(), ((TransportAnchor.Ship) move.to()).feet());
                    moved.merge(move.actor(), 1, Integer::sum);
                }, new Journal(), java.util.Optional.empty(),
                dev.voidcraft.domain.transporter.TransportAffiliation.EVERYONE));
        communicators = new CommunicatorRegistry();
        byte[] secret = new byte[CommunicatorSeal.SECRET_BYTES];
        secret[0] = 7;
        recalls = new TransportRecallService(communicators, new CommunicatorSeal(secret), operations,
                world.directory(), new Passengers(), prompts::add);
        world.lifecycle().addLifecycleListener(transition -> {
            if (transition.to() == dev.voidcraft.model.ship.ShipLifecycleState.RETIRED) {
                recalls.shipRetired(transition.after().ship());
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

    /** A crew member floating 30 m off the hull, with a communicator paired to her. */
    private UUID spacewalker(double offset) {
        UUID crew = UUID.randomUUID();
        WorldPoint pad = frame().toWorld(new ModelPoint(PAD_A.x() + 0.5, PAD_A.y() + 1.0, PAD_A.z() + 0.5));
        away.put(crew, new WorldPoint(pad.x() + offset, pad.y(), pad.z()));
        return crew;
    }

    private TransportRecallService.ItemCopy pair(UUID crew) {
        return recalls.copyOf(communicators.pair(crew, ship).orElseThrow());
    }

    @Test
    @DisplayName("a recall from space lands the holder on the first free home pad once, journalled as a RECALL")
    void recallFromSpace() {
        UUID crew = spacewalker(30);
        assertEquals(Optional.empty(), recalls.recall(crew, pair(crew), now()));
        runUntil(() -> moved.containsKey(crew), 600);
        assertTrue(standing(PAD_A, aboard.get(crew)), "on the first pad: " + aboard.get(crew));
        runUntil(() -> view().stage().isEmpty(), 200);
        assertEquals(1, moved.get(crew), "exactly once");
        TransportJournalEntry.Intent intent = (TransportJournalEntry.Intent) journal.get(0);
        assertEquals(TransportOperationKind.RECALL, intent.kind());
        assertTrue(intent.moves().get(0).from() instanceof TransportAnchor.World, "from where she floated");
        assertEquals(TransportJournalEntry.Outcome.COMPLETED,
                ((TransportJournalEntry.Settled) journal.get(journal.size() - 1)).outcome());
    }

    @Test
    @DisplayName("a forged, a revoked, a re-paired and another player's communicator name nothing")
    void forgedAndRevoked() {
        UUID crew = spacewalker(30);
        TransportRecallService.ItemCopy item = pair(crew);
        TransportRecallService.ItemCopy forged = new TransportRecallService.ItemCopy(item.id(), item.epoch(),
                item.home(), "00" + item.seal().substring(2));
        assertEquals(Optional.of(TransportFaultCode.COMMUNICATOR_UNPAIRED), recalls.recall(crew, forged, now()));
        UUID thief = spacewalker(31);
        assertEquals(Optional.of(TransportFaultCode.COMMUNICATOR_UNPAIRED), recalls.recall(thief, item, now()),
                "someone else's communicator");
        communicators.revoke(item.id());
        assertEquals(Optional.of(TransportFaultCode.COMMUNICATOR_UNPAIRED), recalls.recall(crew, item, now()));
        TransportRecallService.ItemCopy again = recalls.copyOf(communicators.repair(item.id(), crew, ship)
                .orElseThrow());
        assertEquals(Optional.of(TransportFaultCode.COMMUNICATOR_UNPAIRED), recalls.recall(crew, item, now()),
                "the copy from before the revocation");
        assertEquals(Optional.empty(), recalls.recall(crew, again, now()));
        assertTrue(moved.isEmpty());
    }

    @Test
    @DisplayName("an operator's beam-up asks first; a refusal or a lapsed prompt moves nobody; standing consent goes")
    void consent() {
        UUID crew = spacewalker(30);
        TransportRecallService.ItemCopy item = pair(crew);
        assertEquals(Optional.of(TransportFaultCode.CONSENT_REQUIRED), recalls.beamUp(ship, item.id(), false,
                now()));
        assertEquals(1, prompts.size());
        assertEquals(Optional.of(TransportFaultCode.STALE_OPERATION),
                recalls.answer(UUID.randomUUID(), prompts.get(0).request(), true, now()), "only the holder answers");
        assertEquals(Optional.of(TransportFaultCode.CONSENT_DENIED),
                recalls.answer(crew, prompts.get(0).request(), false, now()));
        assertEquals(Optional.of(TransportFaultCode.CONSENT_REQUIRED), recalls.beamUp(ship, item.id(), false,
                now()));
        TransportRecallService.Prompt lapsing = prompts.get(1);
        assertEquals(Optional.of(TransportFaultCode.CONSENT_DENIED),
                recalls.answer(crew, lapsing.request(), true, lapsing.expires() + 1), "too late");
        assertTrue(moved.isEmpty());
        assertEquals(Optional.of(TransportFaultCode.COMMUNICATOR_UNPAIRED),
                recalls.beamUp(new ShipKey(ship.value() + 1), item.id(), false, now()), "another ship's operator");
        communicators.setConsent(item.id(), true, true);
        assertEquals(Optional.empty(), recalls.beamUp(ship, item.id(), false, now()));
        runUntil(() -> moved.containsKey(crew), 600);
        assertEquals(TransportOperationKind.REMOTE_BEAM_UP, ((TransportJournalEntry.Intent) journal.get(0)).kind());
    }

    @Test
    @DisplayName("an emergency extraction needs an emergency, and a pattern buffer")
    void emergency() {
        UUID crew = spacewalker(30);
        TransportRecallService.ItemCopy item = pair(crew);
        assertEquals(Optional.of(TransportFaultCode.NO_EMERGENCY), recalls.beamUp(ship, item.id(), true, now()));
        health.put(crew, 0.2);
        assertTrue(recalls.inEmergency(crew, now()));
        assertEquals(Optional.of(TransportFaultCode.BUFFER_REQUIRED), recalls.beamUp(ship, item.id(), true, now()),
                "this LIGHT core has no pattern buffer");
        health.put(crew, 1.0);
        assertEquals(Optional.empty(), recalls.distress(crew, item, now()));
        assertTrue(recalls.inEmergency(crew, now()), "a distress call counts for a minute");
        recalls.tick(now() + TransportRecallService.DISTRESS_TICKS + 1);
        assertFalse(recalls.inEmergency(crew, now() + TransportRecallService.DISTRESS_TICKS + 1));
    }

    @Test
    @DisplayName("out of range, a full ship and a holder who moves off are refused, and nobody is moved")
    void refusals() {
        UUID far = spacewalker(5_000);
        assertEquals(Optional.of(TransportFaultCode.OUT_OF_RANGE), recalls.recall(far, pair(far), now()));
        UUID first = UUID.randomUUID();
        aboard.put(first, new ModelPoint(PAD_A.x() + 0.5, PAD_A.y() + 1.0, PAD_A.z() + 0.5));
        UUID second = UUID.randomUUID();
        aboard.put(second, new ModelPoint(PAD_B.x() + 0.5, PAD_B.y() + 1.0, PAD_B.z() + 0.5));
        UUID crew = spacewalker(30);
        TransportRecallService.ItemCopy item = pair(crew);
        assertEquals(Optional.of(TransportFaultCode.NO_PAD_FREE), recalls.recall(crew, item, now()));
        aboard.remove(first);
        aboard.remove(second);
        assertEquals(Optional.empty(), recalls.recall(crew, item, now()));
        assertEquals(Optional.of(TransportFaultCode.OPERATION_IN_PROGRESS), recalls.recall(crew, item, now()),
                "one recall a holder at a time");
        runUntil(() -> view().stage().orElse(null) == TransportStage.ENERGIZING, 600);
        WorldPoint at = away.get(crew);
        away.put(crew, new WorldPoint(at.x() + 5, at.y(), at.z()));
        runUntil(() -> view().stage().orElse(TransportStage.TARGETING) == TransportStage.TARGETING
                || view().stage().isEmpty(), 100);
        assertTrue(moved.isEmpty(), "she moved off");
        assertEquals(TransportJournalEntry.Outcome.CANCELLED,
                ((TransportJournalEntry.Settled) journal.get(journal.size() - 1)).outcome());
    }

    @Test
    @DisplayName("a destroyed home ship answers TARGET_DESTROYED and orphans her communicators")
    void destroyedHome() {
        UUID crew = spacewalker(30);
        TransportRecallService.ItemCopy item = pair(crew);
        world.retire(ship);
        assertEquals(Optional.of(TransportFaultCode.TARGET_DESTROYED), recalls.recall(crew, item, now()));
        assertTrue(communicators.find(item.id()).orElseThrow().orphaned());
    }

    @Test
    @DisplayName("review: an ABORT before ENERGIZE clears a recall, so the holder can be recalled again")
    void abortClearsARecall() {
        UUID crew = spacewalker(30);
        TransportRecallService.ItemCopy item = pair(crew);
        assertEquals(Optional.empty(), recalls.recall(crew, item, now()));
        tick();
        operations.abort(handle(), core(), now());
        tick();
        assertEquals(Optional.empty(), recalls.recall(crew, item, now()), "not OPERATION_IN_PROGRESS for ever");
        runUntil(() -> moved.containsKey(crew), 600);
    }

    @Test
    @DisplayName("review: only crew may pair, and a holder no longer crew is not beamed home")
    void onlyCrew() {
        UUID crew = spacewalker(30);
        TransportRecallService.ItemCopy item = pair(crew);
        recalls.useCrew((player, ship) -> false);
        assertFalse(recalls.mayPair(crew, ship));
        assertEquals(Optional.of(TransportFaultCode.NOT_CREW), recalls.recall(crew, item, now()));
        assertTrue(moved.isEmpty());
    }

    @Test
    @DisplayName("review: a prompt answered after its communicator was paired again moves nobody")
    void promptBoundToItsPairing() {
        UUID crew = spacewalker(30);
        TransportRecallService.ItemCopy item = pair(crew);
        assertEquals(Optional.of(TransportFaultCode.CONSENT_REQUIRED), recalls.beamUp(ship, item.id(), false,
                now()));
        communicators.repair(item.id(), crew, ship);
        assertEquals(Optional.of(TransportFaultCode.COMMUNICATOR_UNPAIRED),
                recalls.answer(crew, prompts.get(0).request(), true, now()));
        assertTrue(moved.isEmpty());
    }

    @Test
    @DisplayName("Amendment 15: a beam-up locks on the communicator's signal: left behind, or its cell empty,"
            + " it is refused")
    void theCommunicatorsSignal() {
        UUID crew = spacewalker(30);
        TransportRecallService.ItemCopy item = pair(crew);
        communicators.setConsent(item.id(), true, true);
        Map<Long, dev.voidcraft.domain.transporter.CommunicatorCells.Cell> carried = new HashMap<>();
        recalls.useCells((holder, communicator) -> carried.getOrDefault(communicator,
                dev.voidcraft.domain.transporter.CommunicatorCells.Cell.NOT_CARRIED));
        assertEquals(Optional.of(TransportFaultCode.COMMUNICATOR_NOT_CARRIED),
                recalls.beamUp(ship, item.id(), false, now()));
        carried.put(item.id(), dev.voidcraft.domain.transporter.CommunicatorCells.Cell.EMPTY);
        assertEquals(Optional.of(TransportFaultCode.COMMUNICATOR_DEPLETED),
                recalls.beamUp(ship, item.id(), false, now()));
        assertTrue(moved.isEmpty());
        carried.put(item.id(), dev.voidcraft.domain.transporter.CommunicatorCells.Cell.CHARGED);
        assertEquals(Optional.empty(), recalls.beamUp(ship, item.id(), false, now()));
        runUntil(() -> moved.containsKey(crew), 600);
    }

    @Test
    @DisplayName("Amendment 15: the console revokes, the holder unpairs, sets consent and cancels; none moves anyone")
    void revokeUnpairConsentCancel() {
        UUID crew = spacewalker(30);
        TransportRecallService.ItemCopy item = pair(crew);
        assertEquals(Optional.of(TransportFaultCode.COMMUNICATOR_UNPAIRED),
                recalls.revoke(new ShipKey(ship.value() + 1), item.id()), "only her own ship's console");
        assertEquals(Optional.empty(), recalls.consent(crew, item, true, false));
        assertTrue(communicators.find(item.id()).orElseThrow().standingConsent());
        assertFalse(communicators.find(item.id()).orElseThrow().emergencyConsent());
        assertEquals(Optional.empty(), recalls.recall(crew, item, now()));
        tick();
        assertTrue(operations.recalling(ship, crew));
        assertEquals(Optional.empty(), recalls.cancel(crew, item, now()));
        tick();
        assertFalse(operations.recalling(ship, crew), "cancelled before it energized");
        assertEquals(Optional.of(TransportFaultCode.NO_TARGET), recalls.cancel(crew, item, now()),
                "nothing left to cancel");
        assertEquals(Optional.empty(), recalls.revoke(ship, item.id()));
        assertEquals(Optional.of(TransportFaultCode.COMMUNICATOR_UNPAIRED), recalls.recall(crew, item, now()));
        TransportRecallService.ItemCopy again = pair(crew);
        assertEquals(Optional.empty(), recalls.unpair(crew, again));
        assertEquals(Optional.of(TransportFaultCode.COMMUNICATOR_UNPAIRED), recalls.recall(crew, again, now()));
        assertTrue(moved.isEmpty());
    }

    @Test
    @DisplayName("Amendment 15: a holder no longer her crew has their communicator revoked within a second")
    void leavingTheCrewRevokes() {
        UUID crew = spacewalker(30);
        TransportRecallService.ItemCopy item = pair(crew);
        recalls.useCrew((player, home) -> !player.equals(crew));
        long at = now() - now() % TransportRecallService.CREW_CHECK_TICKS + TransportRecallService.CREW_CHECK_TICKS;
        recalls.tick(at);
        assertFalse(communicators.find(item.id()).orElseThrow().active());
    }

    @Test
    @DisplayName("Amendment 15: an emergency extraction energizes on an unstable lock (D-14); a recall there gives up")
    void emergencyOnAnUnstableLock() {
        commit(BlockMutation.SetBlock.oriented(new BlockCell(2, 9, 1), TransporterTypes.BUFFER_BLOCK,
                BlockFacing.WEST));
        drainDiscovery();
        tick();
        assertTrue(view().stage().isEmpty() || view().stage().get() == TransportStage.TARGETING);
        double range = dev.voidcraft.model.transporter.TransporterTuning.of(
                dev.voidcraft.model.component.ComponentGrade.LIGHT).rangeMetres();
        UUID crew = spacewalker(0.70 * range);
        TransportRecallService.ItemCopy item = pair(crew);
        assertEquals(Optional.empty(), recalls.recall(crew, item, now()), "within a stable lock's reach");
        runUntil(() -> !operations.recalling(ship, crew), 600);
        assertTrue(moved.isEmpty(), "an unstable lock never energizes a recall");
        health.put(crew, 0.2);
        assertEquals(Optional.empty(), recalls.beamUp(ship, item.id(), true, now()));
        runUntil(() -> moved.containsKey(crew), 600);
        TransportJournalEntry.Intent intent = journal.stream().filter(TransportJournalEntry.Intent.class::isInstance)
                .map(TransportJournalEntry.Intent.class::cast).reduce((first, second) -> second).orElseThrow();
        assertEquals(TransportOperationKind.EMERGENCY_RECALL, intent.kind());
    }

    private ShipFrame frame() {
        return world.state().frameOf(handle()).orElseThrow();
    }

    private TransportOperations.OperationView view() {
        return operations.viewOf(ship, core(), now()).orElseThrow();
    }

    private ComponentKey core() {
        return registry.byCapability(ship, TransporterTypes.CONTROL).get(0).key();
    }

    private ShipHandle handle() {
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
        for (int attempts = 0; attempts < 1_000 && (power.published(ship).isEmpty() || power.dirty(ship));
                attempts++) {
            power.pumpTopology();
        }
        long now = now();
        recalls.tick(now);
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
            aboard.forEach((actor, at) -> {
                if (standing(pad, at)) {
                    found.add(new Passenger(actor, at, 0.0));
                }
            });
            return found;
        }

        @Override
        public Optional<Passenger> find(UUID actor, ShipHandle on) {
            ModelPoint at = aboard.get(actor);
            return at == null ? Optional.empty() : Optional.of(new Passenger(actor, at, 0.0));
        }

        @Override
        public Optional<Presence> locate(UUID actor) {
            double hp = health.getOrDefault(actor, 1.0);
            if (away.containsKey(actor)) {
                return Optional.of(new Presence(actor, frame().dimension(), away.get(actor), 0.0, Optional.empty(), hp,
                        -1, false));
            }
            ModelPoint at = aboard.get(actor);
            return at == null ? Optional.empty() : Optional.of(new Presence(actor, frame().dimension(),
                    frame().toWorld(at), 0.0, Optional.of(ship), hp, -1, false));
        }
    }

    private final class Journal implements TransportJournalPort {
        @Override
        public void append(TransportJournalEntry entry) {
            journal.add(entry);
        }

        @Override
        public boolean durable(TransportOperationId operation) {
            return true;
        }

        @Override
        public long serverEpoch() {
            return 1;
        }
    }
}
