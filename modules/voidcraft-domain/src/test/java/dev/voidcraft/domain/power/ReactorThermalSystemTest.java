package dev.voidcraft.domain.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.CausalJournalLimits;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.power.NetworkLoadStatus;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerFaultCode;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.PowerResult;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.power.ReactorProfile;
import dev.voidcraft.model.power.ReactorState;
import dev.voidcraft.model.power.ReactorStatus;
import dev.voidcraft.model.power.ReactorThermalView;
import dev.voidcraft.model.power.ReactorTuning;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.telemetry.CausalKind;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #17: reactor ramping, heat/coolant response, overload trips, engineering recovery, and
 * causal provenance, integrated with the published view and the P5 allocation.
 */
class ReactorThermalSystemTest {

    private static final ModelVector UP = new ModelVector(0, 1, 0);
    private static final ActorKey CHIEF = new ActorKey(7L);

    private ComponentRegistry registry;
    private PowerNetworkSystem topology;
    private PowerAllocationSystem allocation;
    private ReactorThermalSystem thermal;
    private ReactorCommands commands;
    private BoundedCausalJournal journal;
    private long tick = 1L;

    @BeforeEach
    void setUp() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        registry = new ComponentRegistry(catalog);
        topology = new PowerNetworkSystem(
                registry, new PowerTopologyScheduler(
                        PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        journal = new BoundedCausalJournal(CausalJournalLimits.patrol());
        allocation = new PowerAllocationSystem(registry, topology, Optional.of(journal));
        thermal = new ReactorThermalSystem(
                registry, topology, allocation, testTuning(), Optional.of(journal));
        allocation.governGeneration(thermal);
        commands = new ReactorCommands(thermal, (actor, ship) -> actor.equals(CHIEF));
        registry.addListener(topology);
        registry.addListener(allocation);
        registry.addListener(thermal);
    }

    /** Small thresholds and a short restart so scenarios converge in a few ticks. */
    static ReactorTuning testTuning() {
        ReactorProfile auxiliary = new ReactorProfile(
                8, 16, 50, 1, 100, 1, 24, 2, 100, 0, 5, 20, 25,
                30, 60, 90, true, 3, 16, 5);
        ReactorProfile warpCore = ReactorTuning.defaults().warpCore();
        return new ReactorTuning(auxiliary, warpCore, 512, 32, 64, 250, 1_000, 2, 3, 10);
    }

    @Test
    @DisplayName("output ramps down toward load and the allocation sees the ramped ceiling")
    void outputRampsTowardLoad() {
        ShipKey ship = admit(1);
        register(ship, PowerTypes.GENERATOR, cell(0), 64, 16);
        ComponentRecord consumer = register(ship, PowerTypes.CONSUMER, cell(1), 8, 16);
        drain(ship);

        ReactorThermalView first = tickShip(ship);
        ReactorStatus status = first.reactors().values().iterator().next();
        assertEquals(64, status.utilizedWatts() + unused(ship));
        assertEquals(8 + 16, status.requestedWatts());

        ReactorThermalView later = runTicks(ship, 4);
        ReactorStatus settled = later.reactors().values().iterator().next();
        assertEquals(24, settled.state().ceilingWatts());
        assertEquals(24, lastFlow(ship).generation());
        assertEquals(8, lastView(ship).consumers()
                .get(PowerNodeId.ofComponent(consumer.key())).served());
    }

    @Test
    @DisplayName("scram cuts generation to zero and a cool reactor restarts through the sequence")
    void scramThenRestartRecovers() {
        ShipKey ship = admit(2);
        ComponentRecord reactor = register(ship, PowerTypes.GENERATOR, cell(0), 64, 16);
        register(ship, PowerTypes.CONSUMER, cell(1), 8, 16);
        drain(ship);
        tickShip(ship);

        assertEquals(ReactorMode.SCRAMMED,
                thermal.scram(handle(ship), reactor.key()).orElseThrow());
        tickShip(ship);
        assertEquals(0, lastFlow(ship).generation());

        assertEquals(ReactorMode.RESTARTING,
                thermal.restart(handle(ship), reactor.key()).orElseThrow());
        runTicks(ship, 3);
        ReactorStatus status = lastThermal(ship).reactors().values().iterator().next();
        assertEquals(ReactorMode.RUNNING, status.state().mode());
        ReactorThermalView recovered = runTicks(ship, 4);
        assertTrue(recovered.reactors().values().iterator().next()
                .state().ceilingWatts() >= 8);
        assertTrue(lastFlow(ship).generation() >= 8);
    }

    @Test
    @DisplayName("restart is refused while the reactor is hot or not parked")
    void restartBlockedWhileHotOrRunning() {
        ShipKey ship = admit(3);
        ComponentRecord reactor = register(ship, PowerTypes.GENERATOR, cell(0), 64, 16);
        register(ship, PowerTypes.CONSUMER, cell(1), 60, 16);
        drain(ship);
        tickShip(ship);

        PowerResult<ReactorMode> running = thermal.restart(handle(ship), reactor.key());
        assertEquals(PowerFaultCode.RESTART_BLOCKED, running.fault().orElseThrow().code());

        forceHeat(ship, reactor.key(), 40);
        thermal.scram(handle(ship), reactor.key()).orElseThrow();
        PowerResult<ReactorMode> hot = thermal.restart(handle(ship), reactor.key());
        assertEquals(PowerFaultCode.RESTART_BLOCKED, hot.fault().orElseThrow().code());
    }

    @Test
    @DisplayName("cooling loss overheats the reactor through warning to an automatic scram")
    void coolingLossOverheatsAndAutoScrams() {
        ShipKey ship = admit(4);
        ComponentRecord reactor = register(ship, PowerTypes.GENERATOR, cell(0), 64, 16);
        register(ship, PowerTypes.CONSUMER, cell(1), 60, 16);
        drain(ship);
        thermal.injectCoolingDamage(handle(ship), reactor.key(), 1000).orElseThrow();

        boolean sawWarning = false;
        ReactorStatus status = null;
        for (int i = 0; i < 12; i++) {
            ReactorThermalView view = tickShip(ship);
            status = view.reactors().values().iterator().next();
            if (status.alarmLevel() == ThermalAlarmLevel.WARNING) {
                sawWarning = true;
            }
            if (status.state().mode() == ReactorMode.SCRAMMED) {
                break;
            }
        }
        assertTrue(sawWarning, "warning stage must precede the scram");
        assertEquals(ReactorMode.SCRAMMED, status.state().mode());
        assertTrue(journal.details(ship).stream()
                .anyMatch(entry -> entry.kind() == CausalKind.REACTOR_THERMAL));
    }

    @Test
    @DisplayName("combat cooling damage never heals a worse existing fault and physical repair clears it")
    void combatCoolingDamageAndRepairAreMonotonicUntilRepair() {
        ShipKey ship = admit(41);
        ComponentRecord reactor = register(ship, PowerTypes.GENERATOR, cell(0), 64, 16);
        drain(ship);

        thermal.injectCoolingDamage(handle(ship), reactor.key(), 800).orElseThrow();
        thermal.damageCooling(handle(ship), reactor.key(), 500).orElseThrow();

        assertTrue(thermal.coolingDamaged(handle(ship), reactor.key()));
        assertEquals(800, tickShip(ship).reactors()
                .get(PowerNodeId.ofComponent(reactor.key())).state().coolingDamagePermille());
        thermal.repairCooling(handle(ship), reactor.key()).orElseThrow();
        assertFalse(thermal.coolingDamaged(handle(ship), reactor.key()));
        assertEquals(0, tickShip(ship).reactors()
                .get(PowerNodeId.ofComponent(reactor.key())).state().coolingDamagePermille());
    }

    @Test
    @DisplayName("a coolant flush removes a burst of heat and consumes coolant")
    void flushRemovesHeatAndConsumesCoolant() {
        ShipKey ship = admit(5);
        ComponentRecord reactor = register(ship, PowerTypes.GENERATOR, cell(0), 64, 16);
        register(ship, PowerTypes.CONSUMER, cell(1), 20, 16);
        drain(ship);
        forceHeat(ship, reactor.key(), 25);
        int heatBefore = state(ship, reactor.key()).heat();
        int coolantBefore = state(ship, reactor.key()).coolant();

        thermal.flushCoolant(handle(ship), reactor.key()).orElseThrow();
        ReactorThermalView view = tickShip(ship);
        ReactorStatus status = view.reactors().values().iterator().next();
        assertTrue(status.heatFlushed() > 0);
        assertTrue(status.conservesHeat(heatBefore));
        assertTrue(status.state().heat() < heatBefore);
        assertEquals(coolantBefore - 25, status.state().coolant());
    }

    @Test
    @DisplayName("a flush without enough coolant is refused with a named fault")
    void flushWithoutCoolantIsRefused() {
        ShipKey ship = admit(6);
        ComponentRecord reactor = register(ship, PowerTypes.GENERATOR, cell(0), 64, 16);
        register(ship, PowerTypes.CONSUMER, cell(1), 60, 16);
        drain(ship);
        tickShip(ship);
        drainCoolant(ship, reactor.key());

        PowerResult<ReactorMode> refused = thermal.flushCoolant(handle(ship), reactor.key());
        assertEquals(PowerFaultCode.FLUSH_UNAVAILABLE, refused.fault().orElseThrow().code());
    }

    @Test
    @DisplayName("a sustained over-rating load stresses and trips the breaker, isolating by real topology")
    void overloadTripsBreakerAndCascadesThroughTopology() {
        ShipKey ship = admit(7);
        ComponentRecord generator = register(ship, PowerTypes.GENERATOR, cell(0), 2_000, 16);
        register(ship, PowerTypes.CONDUIT, cell(1), 0, 16);
        ComponentRecord breaker = register(ship, PowerTypes.BREAKER, cell(2), 0, 16);
        ComponentRecord consumer = register(ship, PowerTypes.CONSUMER, cell(3), 200, 16);
        drain(ship);

        ReactorThermalView view = tickShip(ship);
        NetworkLoadStatus network = view.networks().values().iterator().next();
        assertEquals(200, network.loadWatts());
        assertEquals(32 + 64, network.ratingWatts());
        assertTrue(network.overloaded());
        assertEquals(1, view.queuedTripCount());

        drain(ship);
        runTicks(ship, 3);
        PowerPublishedView published = drain(ship);
        assertFalse(((PowerLinkExtension) registry.get(breaker.key(), ship)
                .orElseThrow().extension().orElseThrow()).closed());
        assertTrue(!published.networkOf(PowerNodeId.ofComponent(consumer.key()))
                        .equals(published.networkOf(PowerNodeId.ofComponent(generator.key()))),
                "the tripped breaker must split the consumer from the generator");
        tickShip(ship);
        assertEquals(0, lastView(ship).consumers()
                .get(PowerNodeId.ofComponent(consumer.key())).served());
        assertTrue(journal.details(ship).stream()
                .anyMatch(entry -> entry.kind() == CausalKind.POWER_OVERLOAD));
    }

    @Test
    @DisplayName("trips per tick are bounded by the cascade budget")
    void cascadeTripsAreBudgeted() {
        ShipKey ship = admit(8);
        register(ship, PowerTypes.GENERATOR, cell(0), 2_000, 16);
        for (int i = 1; i <= 4; i++) {
            register(ship, PowerTypes.BREAKER, cell(i), 0, 16);
        }
        register(ship, PowerTypes.CONSUMER, cell(5), 1_500, 16);
        drain(ship);

        topology.pumpTopology();
        allocation.solve(handle(ship), stamp());
        thermal.step(handle(ship), stamp());
        int committed = thermal.commitQueued(handle(ship), stamp());
        assertEquals(2, committed, "the cascade budget is two trips per tick");
    }

    @Test
    @DisplayName("an overloaded network with no breaker damages its conduit after the deadline")
    void unprotectedOverloadDamagesConduit() {
        ShipKey ship = admit(9);
        register(ship, PowerTypes.GENERATOR, cell(0), 2_000, 16);
        ComponentRecord conduit = register(ship, PowerTypes.CONDUIT, cell(1), 0, 16);
        register(ship, PowerTypes.CONSUMER, cell(2), 200, 16);
        drain(ship);

        int healthBefore = registry.get(conduit.key(), ship).orElseThrow().health().current();
        runTicks(ship, 3);
        int healthAfter = registry.get(conduit.key(), ship).orElseThrow().health().current();
        assertEquals(healthBefore - 10, healthAfter,
                "the third overloaded tick damages the unprotected conduit");
    }

    @Test
    @DisplayName("a trunkless generator-consumer pair is exempt from overload")
    void trunklessNetworkIsExempt() {
        ShipKey ship = admit(10);
        register(ship, PowerTypes.GENERATOR, cell(0), 2_000, 16);
        register(ship, PowerTypes.CONSUMER, cell(1), 200, 16);
        drain(ship);

        ReactorThermalView view = runTicks(ship, 5);
        NetworkLoadStatus network = view.networks().values().iterator().next();
        assertFalse(network.evaluated());
        assertFalse(network.overloaded());
        assertEquals(0, view.queuedTripCount());
    }

    @Test
    @DisplayName("engineering commands demand authority, fresh sequences, and the rate budget")
    void commandsDemandAuthoritySequenceAndBudget() {
        ShipKey ship = admit(11);
        ComponentRecord reactor = register(ship, PowerTypes.GENERATOR, cell(0), 64, 16);
        drain(ship);
        tickShip(ship);
        ActorKey rival = new ActorKey(8L);

        assertEquals(PowerFaultCode.UNAUTHORIZED_ORIGIN, commands.scram(
                PowerCommandOrigin.CLIENT, handle(ship), rival, reactor.key(), 1L, stamp())
                .fault().orElseThrow().code());
        assertEquals(ReactorMode.SCRAMMED, commands.scram(
                PowerCommandOrigin.CLIENT, handle(ship), CHIEF, reactor.key(), 1L, stamp())
                .orElseThrow());
        assertEquals(PowerFaultCode.STALE_SEQUENCE, commands.restart(
                PowerCommandOrigin.CLIENT, handle(ship), CHIEF, reactor.key(), 1L, stamp())
                .fault().orElseThrow().code());

        TickStamp sameTick = stamp();
        long sequence = 2L;
        for (int i = 0; i < ReactorCommands.MAX_COMMANDS_PER_TICK; i++) {
            commands.setTarget(
                    PowerCommandOrigin.CLIENT, handle(ship), CHIEF, reactor.key(),
                    16 + i, sequence++, sameTick).orElseThrow();
        }
        assertEquals(PowerFaultCode.RATE_LIMITED, commands.setTarget(
                PowerCommandOrigin.CLIENT, handle(ship), CHIEF, reactor.key(),
                40, sequence, sameTick).fault().orElseThrow().code());

        assertEquals(PowerFaultCode.UNAUTHORIZED_ORIGIN, commands.injectCoolingDamage(
                PowerCommandOrigin.CLIENT, handle(ship), reactor.key(), 500)
                .fault().orElseThrow().code());
        assertEquals(ReactorMode.SCRAMMED, commands.injectCoolingDamage(
                PowerCommandOrigin.SERVER, handle(ship), reactor.key(), 500).orElseThrow());
    }

    @Test
    @DisplayName("a non-generator component has no reactor state")
    void nonGeneratorIsNotAReactor() {
        ShipKey ship = admit(12);
        ComponentRecord conduit = register(ship, PowerTypes.CONDUIT, cell(0), 0, 16);
        drain(ship);

        assertEquals(PowerFaultCode.NOT_A_REACTOR,
                thermal.scram(handle(ship), conduit.key()).fault().orElseThrow().code());
    }

    @Test
    @DisplayName("reactor stocks, stress, and counters survive a persistence round trip")
    void persistenceRoundTripPreservesHotState() {
        ShipKey ship = admit(13);
        ComponentRecord reactor = register(ship, PowerTypes.GENERATOR, cell(0), 2_000, 16);
        register(ship, PowerTypes.CONDUIT, cell(1), 0, 16);
        register(ship, PowerTypes.BREAKER, cell(2), 0, 16);
        register(ship, PowerTypes.CONSUMER, cell(3), 200, 16);
        drain(ship);
        thermal.injectCoolingDamage(handle(ship), reactor.key(), 700).orElseThrow();
        runTicks(ship, 2);
        thermal.scram(handle(ship), reactor.key()).orElseThrow();
        tickShip(ship);

        var snapshots = thermal.snapshotDirty();
        assertEquals(1, snapshots.size());
        ReactorPersistState decoded = ReactorCodec.decode(ReactorCodec.encode(snapshots.get(0)));
        assertEquals(snapshots.get(0), decoded);
        assertEquals(ReactorMode.SCRAMMED,
                decoded.reactors().get(PowerNodeId.ofComponent(reactor.key())).mode());

        ReactorThermalSystem successor = new ReactorThermalSystem(
                registry, topology, allocation, testTuning(), Optional.empty());
        successor.install(decoded);
        admitInto(successor, ship);
        assertEquals(java.util.Map.of(PowerNodeId.ofComponent(reactor.key()), 0),
                successor.generationCeilings(ship),
                "the restored scrammed reactor holds a zero ceiling, not a fresh full one");
        thermal.acknowledge(snapshots);
        assertTrue(thermal.snapshotDirty().isEmpty());
    }

    @Test
    @DisplayName("every tick of a long steady run conserves heat and keeps queues bounded")
    void longRunConservesAndStaysBounded() {
        ShipKey ship = admit(14);
        // A breaker in the trunk makes the trip-queue bound structurally reachable, and the
        // 46 W load sits exactly at the cooling balance point (heatIn 24 == removal 24), so
        // any numeric drift in either direction fails an assertion.
        ComponentRecord reactor = register(ship, PowerTypes.GENERATOR, cell(0), 64, 16);
        register(ship, PowerTypes.CONDUIT, cell(1), 0, 16);
        register(ship, PowerTypes.BREAKER, cell(2), 0, 16);
        register(ship, PowerTypes.CONSUMER, cell(3), 46, 16);
        drain(ship);

        int heatBefore = 0;
        for (int i = 0; i < 2_000; i++) {
            ReactorThermalView view = tickShip(ship);
            ReactorStatus status = view.reactors()
                    .get(PowerNodeId.ofComponent(reactor.key()));
            assertTrue(status.conservesHeat(heatBefore), "identity failed at tick " + i);
            heatBefore = status.state().heat();
            assertTrue(view.queuedTripCount() <= 4, "trip queue grew unbounded");
            assertEquals(0, status.state().heat(),
                    "the balanced load must not drift heat at tick " + i);
            NetworkLoadStatus network = view.networks().values().iterator().next();
            assertFalse(network.overloaded(), "a 46W load under a 96W rating overloaded");
            assertEquals(0, network.maxBreakerStress(), "stress drifted on a nominal trunk");
        }
        assertEquals(ReactorMode.RUNNING,
                lastThermal(ship).reactors().values().iterator().next().state().mode());
        assertEquals(testTuning().auxiliary().coolantMax(),
                lastThermal(ship).reactors().values().iterator().next().state().coolant(),
                "coolant drifted on a nominal run");
    }

    @Test
    @DisplayName("a malformed target below AUTO is refused with a named fault, never a throw")
    void malformedTargetIsRefusedNotThrown() {
        ShipKey ship = admit(15);
        ComponentRecord reactor = register(ship, PowerTypes.GENERATOR, cell(0), 64, 16);
        drain(ship);
        tickShip(ship);

        assertEquals(PowerFaultCode.INVALID_TARGET, commands.setTarget(
                PowerCommandOrigin.CLIENT, handle(ship), CHIEF, reactor.key(),
                -2, 1L, stamp()).fault().orElseThrow().code());
        assertEquals(PowerFaultCode.INVALID_TARGET,
                thermal.setTarget(handle(ship), reactor.key(), -2)
                        .fault().orElseThrow().code());
    }

    private void admitInto(ReactorThermalSystem system, ShipKey shipKey) {
        ShipHandle untracked = new ShipHandle(shipKey, ShipEpoch.INITIAL);
        ShipHandle discovered = new ShipHandle(shipKey, untracked.epoch().next());
        ShipHandle active = new ShipHandle(shipKey, discovered.epoch().next());
        system.onLifecycleTransition(new ShipLifecycleTransition(
                untracked, discovered, ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED,
                LifecycleReason.APPEARED_IN_LOADED_SET, stamp()));
        system.onLifecycleTransition(new ShipLifecycleTransition(
                discovered, active, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED, stamp()));
    }

    /** One P4 → P5 → P8 tick for a ship. */
    private ReactorThermalView tickShip(ShipKey ship) {
        topology.pumpTopology();
        TickStamp stamp = stamp();
        allocation.solve(handle(ship), stamp);
        ReactorThermalView view = thermal.step(handle(ship), stamp).orElseThrow();
        thermal.commitQueued(handle(ship), stamp);
        return view;
    }

    private ReactorThermalView runTicks(ShipKey ship, int ticks) {
        ReactorThermalView view = null;
        for (int i = 0; i < ticks; i++) {
            view = tickShip(ship);
        }
        return view;
    }

    private ReactorThermalView lastThermal(ShipKey ship) {
        return thermal.last(ship).orElseThrow();
    }

    private PowerAllocationView lastView(ShipKey ship) {
        return allocation.last(ship).orElseThrow();
    }

    private dev.voidcraft.model.power.PowerNetworkFlow lastFlow(ShipKey ship) {
        return lastView(ship).flows().values().iterator().next();
    }

    private int unused(ShipKey ship) {
        return lastFlow(ship).unused();
    }

    private ReactorState state(ShipKey ship, ComponentKey key) {
        return lastThermal(ship).reactors()
                .get(PowerNodeId.ofComponent(key)).state();
    }

    /** Drives heat into a reactor through real utilized load with cooling severed. */
    private void forceHeat(ShipKey ship, ComponentKey reactor, int atLeast) {
        thermal.injectCoolingDamage(handle(ship), reactor, 1000).orElseThrow();
        for (int i = 0; i < 200; i++) {
            ReactorThermalView view = tickShip(ship);
            ReactorStatus status = view.reactors().get(PowerNodeId.ofComponent(reactor));
            if (status.state().heat() >= atLeast) {
                return;
            }
        }
        throw new AssertionError("reactor never reached " + atLeast + " heat");
    }

    /** Boils coolant off through real above-warning heat until none remains. */
    private void drainCoolant(ShipKey ship, ComponentKey reactor) {
        thermal.injectCoolingDamage(handle(ship), reactor, 1000).orElseThrow();
        for (int i = 0; i < 500; i++) {
            if (state(ship, reactor).coolant() < testTuning().auxiliary().flushCoolantCost()) {
                return;
            }
            tickShip(ship);
        }
        throw new AssertionError("coolant never drained");
    }

    @Test
    void cleanThermalCaptureIsInvalidatedByEngineeringCommandsAndBySimulation() {
        ShipKey ship = admit(39);
        var reactor = register(ship, PowerTypes.GENERATOR, cell(0), 64, 16);
        assertTrue(thermal.captureForPersist(ship).isEmpty(), "no published thermal state yet");
        drain(ship);
        tickShip(ship);
        thermal.acknowledge(thermal.snapshotDirty());
        var captured = thermal.captureForPersist(ship).orElseThrow();
        assertTrue(captured.valid());
        assertEquals(1, captured.next(128).reactors().size());
        thermal.setTarget(handle(ship), reactor.key(), 0).orElseThrow();
        assertFalse(captured.valid());
        assertThrows(IllegalStateException.class, () -> captured.next(1));
        var next = thermal.captureForPersist(ship).orElseThrow();
        tickShip(ship);
        assertFalse(next.valid(), "later thermal simulation invalidates even a completed cursor");
    }

    @Test
    void recoveredCleanStocksStressAndCountersAreAllCapturedAndDropCannotReviveAnOldCursor() {
        ShipKey ship = new ShipKey(39);
        var node = new PowerNodeId(5);
        var state = ReactorState.initialRunning(64, testTuning().auxiliary());
        thermal.install(new ReactorPersistState(ship, Map.of(node, state), Map.of(node, 7), Map.of(2L, 9)));
        assertTrue(thermal.captureForPersist(ship).isEmpty(), "staged state is not live state");
        admit(39);
        var capture = thermal.captureForPersist(ship).orElseThrow();
        assertEquals(3, capture.size());
        var page = capture.next(128);
        assertEquals(Map.of(node, state), page.reactors());
        assertEquals(Map.of(node, 7), page.breakerStress());
        assertEquals(Map.of(2L, 9), page.unprotectedTicks());
        thermal.uninstall(ship);
        assertFalse(capture.valid());
        assertTrue(thermal.captureForPersist(ship).isEmpty(), "uninstalled memory is not an empty checkpoint");
        thermal.install(new ReactorPersistState(ship, Map.of(node, state), Map.of(node, 7), Map.of(2L, 9)));
        assertFalse(capture.valid(), "equal replacement must not restore a captured generation");
        assertTrue(thermal.captureForPersist(ship).isEmpty(), "pending installation must settle first");
    }

    @Test
    void acceptedCoolantFlushMustSettleBeforeThermalCapture() {
        ShipKey ship = admit(39);
        var reactor = register(ship, PowerTypes.GENERATOR, cell(0), 64, 16);
        drain(ship);
        tickShip(ship);
        var captured = thermal.captureForPersist(ship).orElseThrow();
        thermal.flushCoolant(handle(ship), reactor.key()).orElseThrow();
        assertFalse(captured.valid());
        assertTrue(thermal.captureForPersist(ship).isEmpty(), "accepted flush intent is not in durable stocks yet");
        tickShip(ship);
        assertTrue(thermal.captureForPersist(ship).isPresent());
    }

    @Test
    void componentRemovalAndEpochChangeInvalidateCleanThermalCursors() {
        ShipKey ship = admit(39);
        var reactor = register(ship, PowerTypes.GENERATOR, cell(0), 64, 16);
        drain(ship);
        tickShip(ship);
        thermal.acknowledge(thermal.snapshotDirty());
        var removed = thermal.captureForPersist(ship).orElseThrow();
        registry.remove(reactor.key(), ship, reactor.revision(), ComponentCause.DAMAGE, stamp()).orElseThrow();
        assertFalse(removed.valid());
        var changedEpoch = thermal.captureForPersist(ship).orElseThrow();
        ShipHandle before = handle(ship);
        thermal.onLifecycleTransition(new ShipLifecycleTransition(before,
                new ShipHandle(ship, before.epoch().next()), ShipLifecycleState.ACTIVE, ShipLifecycleState.RECONCILING,
                LifecycleReason.DIMENSION_CHANGED, stamp()));
        assertFalse(changedEpoch.valid());
        assertTrue(thermal.captureForPersist(ship).isPresent(), "the lifecycle fence keeps the actual durable stocks");
    }

    private ShipKey admit(long key) {
        ShipKey ship = new ShipKey(key);
        ShipHandle untracked = new ShipHandle(ship, ShipEpoch.INITIAL);
        ShipHandle discovered = new ShipHandle(ship, untracked.epoch().next());
        ShipHandle active = new ShipHandle(ship, discovered.epoch().next());
        ShipLifecycleTransition appear = new ShipLifecycleTransition(
                untracked, discovered, ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED,
                LifecycleReason.APPEARED_IN_LOADED_SET, stamp());
        ShipLifecycleTransition activate = new ShipLifecycleTransition(
                discovered, active, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED, stamp());
        topology.onLifecycleTransition(appear);
        topology.onLifecycleTransition(activate);
        allocation.onLifecycleTransition(appear);
        allocation.onLifecycleTransition(activate);
        thermal.onLifecycleTransition(appear);
        thermal.onLifecycleTransition(activate);
        return ship;
    }

    private ComponentRecord register(
            ShipKey ship, ComponentTypeId type, BlockCell cell, int declared, int link) {
        return registry.register(
                ship,
                type,
                new ComponentPlacement(cell, UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(type, declared, link, true)),
                ComponentCause.FIXTURE,
                stamp()).orElseThrow();
    }

    private PowerPublishedView drain(ShipKey ship) {
        for (int i = 0; i < 1_000; i++) {
            PowerPublishedView view = topology.published(ship).orElse(null);
            if (view != null && !view.dirty() && !topology.dirty(ship)) {
                return view;
            }
            topology.pumpTopology();
        }
        throw new AssertionError("published view did not converge for " + ship);
    }

    private ShipHandle handle(ShipKey ship) {
        return new ShipHandle(ship, topology.scheduler().epoch(ship));
    }

    private TickStamp stamp() {
        return new TickStamp(tick++);
    }

    private static BlockCell cell(int x) {
        return new BlockCell(x, 0, 0);
    }
}
