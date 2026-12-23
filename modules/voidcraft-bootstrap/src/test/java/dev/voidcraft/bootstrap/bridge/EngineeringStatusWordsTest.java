package dev.voidcraft.bootstrap.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.domain.bridge.BridgeAlertSystem;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.helm.HelmSystem;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.propulsion.PropulsionCommands;
import dev.voidcraft.domain.propulsion.PropulsionSystem;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.power.PowerBlockRatings;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.power.ReactorProfile;
import dev.voidcraft.model.power.ReactorStatus;
import dev.voidcraft.model.power.ReactorTuning;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.KnowledgeBudget;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The words Engineering's physical console syncs for the reactor it has selected, built from the real
 * registry, topology, allocator and thermal step with the shipped tuning. Every expected value is read
 * back from the authoritative {@link ReactorStatus} and the profile its class selects.
 */
class EngineeringStatusWordsTest {

    private static final ModelVector UP = new ModelVector(0, 1, 0);
    private static final ReactorTuning TUNING = ReactorTuning.defaults();

    private ComponentRegistry components;
    private PowerNetworkSystem topology;
    private PowerAllocationSystem allocation;
    private ReactorThermalSystem reactors;
    private BridgeStatusSourceImpl source;
    private long tick = 1L;

    @BeforeEach
    void setUp() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        ThrusterTypes.registerInto(catalog);
        components = new ComponentRegistry(catalog);
        topology = new PowerNetworkSystem(components,
                new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        allocation = new PowerAllocationSystem(components, topology);
        reactors = new ReactorThermalSystem(components, topology, allocation, TUNING, Optional.empty());
        allocation.governGeneration(reactors);
        components.addListener(topology);
        components.addListener(allocation);
        components.addListener(reactors);
        PropulsionSystem propulsion = new PropulsionSystem(components);
        components.addListener(propulsion);
        HelmSystem helm = new HelmSystem(propulsion, new PropulsionCommands(propulsion, components));
        source = new BridgeStatusSourceImpl(reactors, helm, components, new BridgeAlertSystem(reactors),
                new KnowledgeLedger(KnowledgeBudget.PATROL, DecayPolicy.DEFAULT),
                new TargetDesignationRegistry());
    }

    @Test
    @DisplayName("every reactor word is inside the status array and inside a signed short; indices are distinct")
    void layoutFitsAndIsDisjoint() {
        int[] indices = {
            BridgeStationBlockEntity.IDX_PRESENT, BridgeStationBlockEntity.ENG_IDX_MODE,
            BridgeStationBlockEntity.ENG_IDX_CEILING, BridgeStationBlockEntity.ENG_IDX_TARGET,
            BridgeStationBlockEntity.ENG_IDX_HEAT_PERMILLE, BridgeStationBlockEntity.ENG_IDX_COOLANT_PERMILLE,
            BridgeStationBlockEntity.ENG_IDX_ALARM, BridgeStationBlockEntity.ENG_IDX_SHIP_ALERT,
            BridgeStationBlockEntity.ENG_IDX_NETWORK_OVERLOADED, BridgeStationBlockEntity.ENG_IDX_QUEUED_TRIPS,
            BridgeStationBlockEntity.ENG_IDX_SELECTED, BridgeStationBlockEntity.ENG_IDX_COUNT,
            BridgeStationBlockEntity.ENG_IDX_APPLY_ALL, BridgeStationBlockEntity.ENG_IDX_UTILIZED,
            BridgeStationBlockEntity.ENG_IDX_DECLARED, BridgeStationBlockEntity.ENG_IDX_HEAT_IN,
            BridgeStationBlockEntity.ENG_IDX_HEAT_REMOVED, BridgeStationBlockEntity.ENG_IDX_COOLING_CAPACITY,
            BridgeStationBlockEntity.ENG_IDX_COOLING_DAMAGE_PERMILLE,
            BridgeStationBlockEntity.ENG_IDX_HEAT_WARNING_PERMILLE,
            BridgeStationBlockEntity.ENG_IDX_HEAT_CRITICAL_PERMILLE, BridgeStationBlockEntity.ENG_IDX_ALARM_CAUSE,
            BridgeStationBlockEntity.ENG_IDX_EMERGENCY_MODE, BridgeStationBlockEntity.ENG_IDX_EMERGENCY_PHASE,
            BridgeStationBlockEntity.ENG_IDX_EMERGENCY_OPERATIONS, BridgeStationBlockEntity.ENG_IDX_EMERGENCY_STARVED,
            BridgeStationBlockEntity.ENG_IDX_EMERGENCY_CLOSED, BridgeStationBlockEntity.ENG_IDX_EMERGENCY_OVERRIDES,
            BridgeStationBlockEntity.ENG_IDX_EMERGENCY_NETWORKS, BridgeStationBlockEntity.ENG_IDX_EMERGENCY_CANDIDATES,
        };
        // ADR-0180: the environment words follow, one block.
        int own = indices.length;
        indices = java.util.Arrays.copyOf(indices, own + dev.voidcraft.model.environment.EnvironmentReadout.WORDS);
        for (int word = 0; word < dev.voidcraft.model.environment.EnvironmentReadout.WORDS; word++) {
            indices[own + word] = BridgeStationBlockEntity.ENG_IDX_ENVIRONMENT + word;
        }
        assertEquals(indices.length, java.util.Arrays.stream(indices).distinct().count(), "no two words collide");
        assertEquals(BridgeStationBlockEntity.ENGINEERING_STATUS_SIZE, indices.length);
        for (int index : indices) {
            assertTrue(index >= 0 && index < BridgeStationBlockEntity.ENGINEERING_STATUS_SIZE, "index " + index);
        }
        assertTrue(BridgeStationBlockEntity.ENGINEERING_STATUS_SIZE <= BridgeStationBlockEntity.STATUS_SIZE);
        assertEquals(13, BridgeStationBlockEntity.ENG_IDX_UTILIZED,
                "the original thirteen words keep their places; the new ones only append");
    }

    @Test
    @DisplayName("a healthy light core: output is what is drawn, heat made equals heat removed, stored heat reads 0")
    void healthyLightCoreWords() {
        int declared = PowerBlockRatings.reactorCoreWatts(ComponentGrade.LIGHT);
        ShipKey ship = admit(1);
        ComponentRecord reactor = generator(ship, ComponentGrade.LIGHT, 0, declared);
        consumer(ship, 1, declared);
        run(ship, 60);

        int[] words = source.engineeringStatus(ship, reactor.key().value()).orElseThrow();
        ReactorStatus status = status(ship, reactor);
        ReactorProfile profile = TUNING.profileFor(declared, ComponentGrade.LIGHT);

        assertEquals(1, words[BridgeStationBlockEntity.IDX_PRESENT]);
        assertEquals(ReactorMode.RUNNING.ordinal(), words[BridgeStationBlockEntity.ENG_IDX_MODE]);
        assertEquals(declared, words[BridgeStationBlockEntity.ENG_IDX_UTILIZED]);
        assertEquals(declared, words[BridgeStationBlockEntity.ENG_IDX_CEILING]);
        assertEquals(declared, words[BridgeStationBlockEntity.ENG_IDX_DECLARED]);
        assertEquals(0, words[BridgeStationBlockEntity.ENG_IDX_HEAT_PERMILLE], "stored heat is zero");
        assertEquals(1_000, words[BridgeStationBlockEntity.ENG_IDX_COOLANT_PERMILLE]);
        assertEquals(194, words[BridgeStationBlockEntity.ENG_IDX_HEAT_IN]);
        assertEquals(194, words[BridgeStationBlockEntity.ENG_IDX_HEAT_REMOVED]);
        assertEquals(240, words[BridgeStationBlockEntity.ENG_IDX_COOLING_CAPACITY]);
        assertEquals(0, words[BridgeStationBlockEntity.ENG_IDX_COOLING_DAMAGE_PERMILLE]);
        assertEquals(status.warningHeatPermille(), words[BridgeStationBlockEntity.ENG_IDX_HEAT_WARNING_PERMILLE]);
        assertEquals(status.criticalHeatPermille(), words[BridgeStationBlockEntity.ENG_IDX_HEAT_CRITICAL_PERMILLE]);
        assertEquals(profile.warningHeat() * 1_000 / profile.damageHeat(),
                words[BridgeStationBlockEntity.ENG_IDX_HEAT_WARNING_PERMILLE]);
    }

    @Test
    @DisplayName("a capital core's heat and coolant words use the capital profile, not the capacity-only one")
    void capitalCoreWordsUseItsClassProfile() {
        int declared = PowerBlockRatings.reactorCoreWatts(ComponentGrade.CAPITAL);
        ShipKey ship = admit(2);
        ComponentRecord reactor = generator(ship, ComponentGrade.CAPITAL, 0, declared);
        consumer(ship, 1, declared);
        run(ship, 4);
        reactors.injectCoolingDamage(handle(ship), reactor.key(), 1_000).orElseThrow();
        int ticks = 0;
        while (status(ship, reactor).state().heat() < TUNING.capitalCore().damageHeat() / 2) {
            run(ship, 1);
            assertTrue(++ticks < 60);
        }
        ReactorStatus status = status(ship, reactor);
        int[] words = source.engineeringStatus(ship, reactor.key().value()).orElseThrow();

        int own = (int) Math.min(2_000L, (long) status.state().heat() * 1_000
                / TUNING.capitalCore().damageHeat());
        int old = (int) Math.min(2_000L, (long) status.state().heat() * 1_000
                / TUNING.profileFor(declared).damageHeat());
        assertTrue(old > own, "the capacity-only lookup over-read: " + old + " vs " + own);
        assertEquals(own, words[BridgeStationBlockEntity.ENG_IDX_HEAT_PERMILLE]);
        assertEquals((int) ((long) status.state().coolant() * 1_000 / TUNING.capitalCore().coolantMax()),
                words[BridgeStationBlockEntity.ENG_IDX_COOLANT_PERMILLE]);
        assertEquals(status.state().coolingDamagePermille(),
                words[BridgeStationBlockEntity.ENG_IDX_COOLING_DAMAGE_PERMILLE]);
        assertEquals(status.heatRemoved(), words[BridgeStationBlockEntity.ENG_IDX_HEAT_REMOVED]);
        assertEquals(status.coolingCapacity(), words[BridgeStationBlockEntity.ENG_IDX_COOLING_CAPACITY]);
    }

    @Test
    @DisplayName("selecting another reactor changes every reading together, and none is borrowed from the first")
    void switchingTheSelectedReactorChangesEveryReading() {
        ShipKey ship = admit(3);
        ComponentRecord light = generator(ship, ComponentGrade.LIGHT, 0, 384);
        ComponentRecord capital = generator(ship, ComponentGrade.CAPITAL, 1, 4_096);
        consumer(ship, 2, 500);
        run(ship, 60);

        int[] a = source.engineeringStatus(ship, light.key().value()).orElseThrow();
        int[] b = source.engineeringStatus(ship, capital.key().value()).orElseThrow();
        for (int index : new int[] {
            BridgeStationBlockEntity.ENG_IDX_CEILING, BridgeStationBlockEntity.ENG_IDX_DECLARED,
            BridgeStationBlockEntity.ENG_IDX_COOLING_CAPACITY,
        }) {
            assertTrue(a[index] != b[index], "word " + index + " must follow the selection: " + a[index]);
        }
        assertEquals(384, a[BridgeStationBlockEntity.ENG_IDX_DECLARED]);
        assertEquals(4_096, b[BridgeStationBlockEntity.ENG_IDX_DECLARED]);
        assertEquals(240, a[BridgeStationBlockEntity.ENG_IDX_COOLING_CAPACITY]);
        assertEquals(2_400, b[BridgeStationBlockEntity.ENG_IDX_COOLING_CAPACITY]);
        assertEquals(status(ship, light).utilizedWatts(), a[BridgeStationBlockEntity.ENG_IDX_UTILIZED]);
        assertEquals(status(ship, capital).utilizedWatts(), b[BridgeStationBlockEntity.ENG_IDX_UTILIZED]);
        assertEquals(500, a[BridgeStationBlockEntity.ENG_IDX_UTILIZED] + b[BridgeStationBlockEntity.ENG_IDX_UTILIZED],
                "the one load is split between them, not counted twice");
        assertEquals(List.of(light.key().value(), capital.key().value()),
                source.reactorComponentKeys(ship).stream().sorted().toList());
    }

    @Test
    @DisplayName("cooling damage and a SCRAM show up in the words: smaller capacity, no draw, a named cause")
    void faultsAndRecoveryAreVisible() {
        ShipKey ship = admit(4);
        ComponentRecord reactor = generator(ship, ComponentGrade.LIGHT, 0, 384);
        consumer(ship, 1, 384);
        run(ship, 5);

        reactors.injectCoolingDamage(handle(ship), reactor.key(), 500).orElseThrow();
        run(ship, 1);
        int[] damaged = source.engineeringStatus(ship, reactor.key().value()).orElseThrow();
        assertEquals(500, damaged[BridgeStationBlockEntity.ENG_IDX_COOLING_DAMAGE_PERMILLE]);
        assertEquals(120, damaged[BridgeStationBlockEntity.ENG_IDX_COOLING_CAPACITY]);
        assertTrue(damaged[BridgeStationBlockEntity.ENG_IDX_HEAT_IN]
                > damaged[BridgeStationBlockEntity.ENG_IDX_COOLING_CAPACITY]);
        assertTrue(damaged[BridgeStationBlockEntity.ENG_IDX_HEAT_PERMILLE] > 0);

        reactors.repairCooling(handle(ship), reactor.key()).orElseThrow();
        reactors.scram(handle(ship), reactor.key()).orElseThrow();
        run(ship, 1);
        int[] scrammed = source.engineeringStatus(ship, reactor.key().value()).orElseThrow();
        assertEquals(ReactorMode.SCRAMMED.ordinal(), scrammed[BridgeStationBlockEntity.ENG_IDX_MODE]);
        assertEquals(0, scrammed[BridgeStationBlockEntity.ENG_IDX_UTILIZED]);
        assertEquals(0, scrammed[BridgeStationBlockEntity.ENG_IDX_CEILING]);
        assertTrue(scrammed[BridgeStationBlockEntity.ENG_IDX_ALARM_CAUSE] >= 0);
    }

    @Test
    @DisplayName("a hull with no reactor still shows her alert level beside the environment words")
    void reactorlessHullKeepsHerAlertLight() {
        ShipKey ship = admit(7);
        run(ship, 1);
        dev.voidcraft.adapter.fabric.bridge.BridgeStationBridge.installEnvironmentViews(key -> Optional.of(
                new dev.voidcraft.model.environment.EnvironmentReadout(1.0, 1.0, 1_000, 20.0, 12.0, 0L, false,
                        29.0, 24.0, 0, 0, dev.voidcraft.model.environment.ThermalBand.WARM,
                        dev.voidcraft.model.environment.RadiationBand.CLEAR, Optional.empty())));
        try {
            PropulsionSystem propulsion = new PropulsionSystem(components);
            BridgeStatusSourceImpl alerted = new BridgeStatusSourceImpl(reactors,
                    new HelmSystem(propulsion, new PropulsionCommands(propulsion, components)), components,
                    new BridgeAlertSystem(reactors)
                            .withConditionLevel(key -> dev.voidcraft.model.bridge.AlertLevel.CRITICAL),
                    new KnowledgeLedger(KnowledgeBudget.PATROL, DecayPolicy.DEFAULT),
                    new TargetDesignationRegistry());
            int[] words = alerted.engineeringStatus(ship).orElseThrow();
            assertEquals(1, words[BridgeStationBlockEntity.ENG_IDX_ENVIRONMENT]);
            assertEquals(dev.voidcraft.model.bridge.AlertLevel.CRITICAL.ordinal(),
                    words[BridgeStationBlockEntity.ENG_IDX_SHIP_ALERT]);
        } finally {
            dev.voidcraft.adapter.fabric.bridge.BridgeStationBridge.uninstall();
        }
    }

    @Test
    @DisplayName("an unknown reactor, a ship with none, and a ship never stepped answer nothing, not zeros")
    void missingDataAnswersEmpty() {
        ShipKey ship = admit(5);
        assertTrue(source.engineeringStatus(ship).isEmpty(), "never stepped");
        ComponentRecord reactor = generator(ship, ComponentGrade.LIGHT, 0, 384);
        consumer(ship, 1, 100);
        run(ship, 3);
        assertTrue(source.engineeringStatus(ship, reactor.key().value() + 999).isEmpty(), "no such reactor");
        assertTrue(source.engineeringStatus(ship).isPresent());

        ShipKey other = admit(6);
        run(other, 1);
        assertTrue(source.engineeringStatus(other).isEmpty(), "a hull with no reactor");
        assertFalse(source.engineeringStatus(ship, reactor.key().value()).isEmpty(),
                "another ship's state never leaks into this one");
        assertTrue(source.engineeringStatus(other, reactor.key().value()).isEmpty(),
                "and a reactor key is only valid on its own ship");
        reactors.uninstall(ship);
        assertTrue(source.engineeringStatus(ship, reactor.key().value()).isEmpty(), "stale state is dropped");
    }

    // ------------------------------------------------------------------ rig

    private ReactorStatus status(ShipKey ship, ComponentRecord reactor) {
        return reactors.last(ship).orElseThrow().reactors()
                .get(dev.voidcraft.model.power.PowerNodeId.ofComponent(reactor.key()));
    }

    private void run(ShipKey ship, int ticks) {
        for (int i = 0; i < ticks; i++) {
            topology.pumpTopology();
            TickStamp stamp = stamp();
            allocation.solve(handle(ship), stamp);
            reactors.step(handle(ship), stamp);
            reactors.commitQueued(handle(ship), stamp);
        }
    }

    private ComponentRecord generator(ShipKey ship, ComponentGrade grade, int x, int declared) {
        ComponentRecord record = components.registerGraded(
                ship, PowerTypes.GENERATOR, grade, new ComponentPlacement(new BlockCell(x, 0, 0), UP),
                grade.freshHealth(), ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(PowerTypes.GENERATOR, declared, declared, true)),
                ComponentCause.FIXTURE, stamp()).orElseThrow();
        settle(ship);
        return record;
    }

    private ComponentRecord consumer(ShipKey ship, int x, int demand) {
        ComponentTypeId type = PowerTypes.CONSUMER;
        ComponentRecord record = components.register(
                ship, type, new ComponentPlacement(new BlockCell(x, 0, 0), UP),
                ComponentGrade.STANDARD.freshHealth(), ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(type, demand, demand, true)),
                ComponentCause.FIXTURE, stamp()).orElseThrow();
        settle(ship);
        return record;
    }

    private void settle(ShipKey ship) {
        for (int i = 0; i < 1_000; i++) {
            var view = topology.published(ship).orElse(null);
            if (view != null && !view.dirty() && !topology.dirty(ship)) {
                return;
            }
            topology.pumpTopology();
        }
        throw new AssertionError("published view did not converge");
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
        for (var listener : new dev.voidcraft.domain.ship.ShipLifecycleListener[] {
            topology, allocation, reactors}) {
            listener.onLifecycleTransition(appear);
            listener.onLifecycleTransition(activate);
        }
        return ship;
    }

    private ShipHandle handle(ShipKey ship) {
        return new ShipHandle(ship, topology.scheduler().epoch(ship));
    }

    private TickStamp stamp() {
        return new TickStamp(tick++);
    }
}
