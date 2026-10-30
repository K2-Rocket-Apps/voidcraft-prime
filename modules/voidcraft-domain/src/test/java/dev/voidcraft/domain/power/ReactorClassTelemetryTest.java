package dev.voidcraft.domain.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.power.PowerBlockRatings;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.ReactorAlarmCause;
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
import dev.voidcraft.model.time.TickStamp;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * What a reactor's {@link ReactorStatus} says, for each class, through the real registry, power
 * topology, allocator and thermal step with the shipped {@link ReactorTuning#defaults()}.
 *
 * <p>The point is the thing Engineering's console shows: a healthy light or capital core delivering
 * every watt it declares makes hundreds or thousands of heat a tick and removes all of it in the same
 * tick, so its <em>stored</em> heat is zero. That is correct physics, not a stuck gauge — this suite
 * pins it from the simulation itself, and pins that the standard class, whose balance is Issue #241
 * and is not changed here, still cannot shed what it makes.
 */
class ReactorClassTelemetryTest {

    private static final ModelVector UP = new ModelVector(0, 1, 0);
    private static final ReactorTuning TUNING = ReactorTuning.defaults();

    private ComponentRegistry registry;
    private PowerNetworkSystem topology;
    private PowerAllocationSystem allocation;
    private ReactorThermalSystem thermal;
    private long tick = 1L;

    @BeforeEach
    void setUp() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        registry = new ComponentRegistry(catalog);
        topology = new PowerNetworkSystem(registry,
                new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        allocation = new PowerAllocationSystem(registry, topology);
        thermal = new ReactorThermalSystem(registry, topology, allocation, TUNING, Optional.empty());
        allocation.governGeneration(thermal);
        registry.addListener(topology);
        registry.addListener(allocation);
        registry.addListener(thermal);
    }

    // ------------------------------------------------------------------ healthy full power

    @Test
    @DisplayName("a healthy light core at full output makes 194 heat a tick, removes it all, and stores none")
    void lightCoreAtFullPowerStoresNoHeat() {
        int declared = PowerBlockRatings.reactorCoreWatts(ComponentGrade.LIGHT);
        ShipKey ship = admit(1);
        ComponentRecord reactor = generator(ship, ComponentGrade.LIGHT, 0, declared);
        consumer(ship, 1, declared);
        ReactorStatus status = status(runTicks(ship, 60), reactor);

        ReactorProfile profile = TUNING.lightCore();
        long made = (long) declared * profile.heatPerHundredWatts() / 100 + profile.idleHeatPerTick();
        assertEquals(384, declared, "the light core's declared output");
        assertEquals(194, made, "the issue's worked example, from the shipped profile");
        assertSame(profile, status.profile());
        assertEquals(ReactorMode.RUNNING, status.state().mode());
        assertEquals(declared, status.utilizedWatts());
        assertEquals(declared, status.state().ceilingWatts());
        assertEquals(made, status.heatIn());
        assertEquals(made, status.heatRemoved(), "everything made is removed in the same tick");
        assertEquals(0, status.state().heat(), "so nothing is stored");
        assertEquals(0, status.heatPermille(2_000));
        assertEquals(profile.coolingRemovalPerTick(), status.coolingCapacity());
        assertEquals(240, status.coolingCapacity());
        assertEquals(240 - made, status.coolingHeadroom());
        assertTrue(status.coolingHeadroom() > 0);
        assertEquals(ThermalAlarmLevel.NOMINAL, status.alarmLevel());
        assertEquals(ReactorAlarmCause.NONE, status.alarmCause());
        assertEquals(1_000, status.coolantPermille());
    }

    @Test
    @DisplayName("a healthy capital core at full output makes 2,056 heat a tick, removes it all, and stores none")
    void capitalCoreAtFullPowerStoresNoHeat() {
        int declared = PowerBlockRatings.reactorCoreWatts(ComponentGrade.CAPITAL);
        ShipKey ship = admit(2);
        ComponentRecord reactor = generator(ship, ComponentGrade.CAPITAL, 0, declared);
        consumer(ship, 1, declared);
        ReactorStatus status = status(runTicks(ship, 60), reactor);

        ReactorProfile profile = TUNING.capitalCore();
        long made = (long) declared * profile.heatPerHundredWatts() / 100 + profile.idleHeatPerTick();
        assertEquals(4_096, declared);
        assertEquals(2_056, made);
        assertSame(profile, status.profile());
        assertEquals(declared, status.utilizedWatts());
        assertEquals(made, status.heatIn());
        assertEquals(made, status.heatRemoved());
        assertEquals(0, status.state().heat());
        assertEquals(2_400, status.coolingCapacity());
        assertEquals(2_400 - made, status.coolingHeadroom());
        assertEquals(ThermalAlarmLevel.NOMINAL, status.alarmLevel());
    }

    @Test
    @DisplayName("a standard core still cannot shed what it makes (Issue #241): the balance is not changed here")
    void standardCoreBalanceIsUntouched() {
        int declared = PowerBlockRatings.reactorCoreWatts(ComponentGrade.STANDARD);
        ShipKey ship = admit(3);
        ComponentRecord reactor = generator(ship, ComponentGrade.STANDARD, 0, declared);
        consumer(ship, 1, declared);
        ReactorStatus first = status(tickShip(ship), reactor);

        ReactorProfile profile = TUNING.warpCore();
        assertEquals(1_024, declared);
        assertSame(profile, first.profile(), "a standard core keeps the capacity-selected warp-core profile");
        assertEquals(772, first.heatIn(), "1,024 W at 75 heat per hundred watts, plus 4 idle");
        assertEquals(400, first.coolingCapacity(), "its cooling rate is exactly what it shipped with");
        assertEquals(400, profile.coolingRemovalPerTick());
        assertEquals(-372, first.coolingHeadroom());
        assertEquals(400, first.heatRemoved());
        assertEquals(372, first.state().heat(), "so heat is stored from the first tick");

        int previous = first.state().heat();
        for (int i = 0; i < 5; i++) {
            ReactorStatus next = status(tickShip(ship), reactor);
            assertTrue(next.state().heat() > previous, "stored heat keeps rising while it runs flat out");
            previous = next.state().heat();
        }
    }

    // ------------------------------------------------------------------ utilised versus available

    @Test
    @DisplayName("what a reactor is drawing is not what it may deliver: the ceiling sits above the load")
    void utilizedIsNotTheCeiling() {
        int declared = PowerBlockRatings.reactorCoreWatts(ComponentGrade.LIGHT);
        ShipKey ship = admit(4);
        ComponentRecord reactor = generator(ship, ComponentGrade.LIGHT, 0, declared);
        consumer(ship, 1, 100);
        ReactorStatus status = status(runTicks(ship, 40), reactor);

        ReactorProfile profile = TUNING.lightCore();
        assertEquals(100, status.utilizedWatts(), "the load is 100 W");
        assertEquals(100 + profile.autoHeadroomWatts(), status.state().ceilingWatts(),
                "on AUTO the ceiling rides a fixed headroom above the load");
        assertTrue(status.state().ceilingWatts() > status.utilizedWatts());
        assertEquals(declared, status.declaredCapacityWatts());
        assertEquals(100L * profile.heatPerHundredWatts() / 100 + profile.idleHeatPerTick(), status.heatIn(),
                "heat follows what is drawn, not what is permitted");
    }

    @Test
    @DisplayName("commanding a higher target raises the ceiling and leaves what is drawn, and the heat, alone")
    void raisingTheTargetMovesOnlyTheCeiling() {
        ShipKey ship = admit(5);
        ComponentRecord reactor = generator(ship, ComponentGrade.LIGHT, 0, 384);
        consumer(ship, 1, 100);
        ReactorStatus before = status(runTicks(ship, 40), reactor);

        thermal.setTarget(handle(ship), reactor.key(), 380).orElseThrow();
        ReactorStatus after = status(runTicks(ship, 40), reactor);

        assertEquals(380, after.state().ceilingWatts());
        assertTrue(after.state().ceilingWatts() > before.state().ceilingWatts());
        assertEquals(before.utilizedWatts(), after.utilizedWatts());
        assertEquals(before.heatIn(), after.heatIn());
        assertEquals(380, after.requestedWatts());
    }

    // ------------------------------------------------------------------ several reactors

    @Test
    @DisplayName("two reactors share one load unevenly, and each status reports only its own share and heat")
    void unequalLoadAcrossTwoReactors() {
        ShipKey ship = admit(6);
        ComponentRecord first = generator(ship, ComponentGrade.LIGHT, 0, 384);
        ComponentRecord second = generator(ship, ComponentGrade.LIGHT, 1, 384);
        consumer(ship, 2, 500);
        ReactorThermalView view = runTicks(ship, 60);
        ReactorStatus a = status(view, first);
        ReactorStatus b = status(view, second);

        ReactorProfile profile = TUNING.lightCore();
        assertEquals(384, a.utilizedWatts(), "the lower node id fills first, to its whole ceiling");
        assertEquals(116, b.utilizedWatts(), "the second takes only what is left");
        assertEquals(500, a.utilizedWatts() + b.utilizedWatts());
        assertEquals(384L * profile.heatPerHundredWatts() / 100 + profile.idleHeatPerTick(), a.heatIn());
        assertEquals(116L * profile.heatPerHundredWatts() / 100 + profile.idleHeatPerTick(), b.heatIn());
        assertTrue(a.heatIn() > b.heatIn(), "the busier reactor makes more heat");
        assertEquals(a.heatIn(), a.heatRemoved());
        assertEquals(b.heatIn(), b.heatRemoved());
        assertTrue(a.state().ceilingWatts() > b.state().ceilingWatts(),
                "their ceilings differ too, so no reading can be borrowed from the other");
        assertEquals(a.coolingCapacity(), b.coolingCapacity(), "two intact light cores cool alike");
        assertTrue(a.coolingHeadroom() < b.coolingHeadroom(), "and the busier one has less spare");
    }

    @Test
    @DisplayName("reactors of different classes in one ship each carry their own profile and capacity")
    void mixedClassesCarryTheirOwnProfiles() {
        ShipKey ship = admit(7);
        ComponentRecord light = generator(ship, ComponentGrade.LIGHT, 0, 384);
        ComponentRecord capital = generator(ship, ComponentGrade.CAPITAL, 1, 4_096);
        consumer(ship, 2, 2_000);
        ReactorThermalView view = runTicks(ship, 5);

        assertSame(TUNING.lightCore(), status(view, light).profile());
        assertSame(TUNING.capitalCore(), status(view, capital).profile());
        assertEquals(240, status(view, light).coolingCapacity());
        assertEquals(2_400, status(view, capital).coolingCapacity());
    }

    @Test
    @DisplayName("a second ship's reactors never appear in, or change, the first ship's view")
    void shipsAreIsolated() {
        ShipKey one = admit(8);
        ShipKey two = admit(9);
        ComponentRecord a = generator(one, ComponentGrade.LIGHT, 0, 384);
        consumer(one, 1, 384);
        generator(two, ComponentGrade.CAPITAL, 0, 4_096);
        consumer(two, 1, 4_096);
        runTicks(one, 5);
        runTicks(two, 5);

        ReactorThermalView viewOne = thermal.last(one).orElseThrow();
        assertEquals(1, viewOne.reactors().size());
        assertSame(TUNING.lightCore(), status(viewOne, a).profile());
        assertEquals(384, status(viewOne, a).utilizedWatts());
        assertEquals(4_096, thermal.last(two).orElseThrow().reactors().values().iterator().next()
                .utilizedWatts());
    }

    // ------------------------------------------------------------------ a surge of load

    @Test
    @DisplayName("a transient surge, as a weapon charge or shield recharge reserves one, lifts the draw to the ceiling")
    void transientLoadRaisesUtilization() {
        ShipKey ship = admit(10);
        ComponentRecord reactor = generator(ship, ComponentGrade.LIGHT, 0, 384);
        ComponentRecord load = consumer(ship, 1, 100);
        ReactorStatus idle = status(runTicks(ship, 30), reactor);
        int headroom = TUNING.lightCore().autoHeadroomWatts();
        assertEquals(100, idle.utilizedWatts());
        assertEquals(100 + headroom, idle.state().ceilingWatts());

        // The same call WeaponSystem and ShieldPowerSystem make for a capacitor or recharge draw.
        allocation.reserveTransient(handle(ship), load.key(), headroom / 2).orElseThrow();
        ReactorStatus small = status(tickShip(ship), reactor);
        assertEquals(100 + headroom / 2, small.utilizedWatts(), "a surge inside the headroom is drawn whole");
        assertTrue(small.heatIn() > idle.heatIn(), "and made into heat this tick");
        assertEquals(small.heatIn(), small.heatRemoved(), "which cooling still removes whole");
        assertEquals(0, small.state().heat());

        // A surge far past the headroom can only draw what the reactor is permitted to deliver, which
        // is why the console must show the ceiling and the draw apart.
        int permitted = small.state().ceilingWatts();
        allocation.reserveTransient(handle(ship), load.key(), 500).orElseThrow();
        ReactorStatus large = status(tickShip(ship), reactor);
        assertEquals(permitted, large.utilizedWatts(), "a big surge is clipped at the ceiling");
        assertTrue(large.utilizedWatts() < 100 + 500);
        assertTrue(large.utilizedWatts() > small.utilizedWatts());

        ReactorStatus after = status(runTicks(ship, 40), reactor);
        assertEquals(100, after.utilizedWatts(), "a transient expires at the next solve");
    }
    // ------------------------------------------------------------------ faults and recovery

    @Test
    @DisplayName("cooling damage shrinks the reported capacity, and a severed loop drops to the passive floor")
    void coolingDamageShrinksCapacity() {
        ShipKey ship = admit(11);
        ComponentRecord reactor = generator(ship, ComponentGrade.LIGHT, 0, 384);
        consumer(ship, 1, 384);
        runTicks(ship, 5);

        thermal.injectCoolingDamage(handle(ship), reactor.key(), 500).orElseThrow();
        ReactorStatus half = status(tickShip(ship), reactor);
        assertEquals(500, half.state().coolingDamagePermille());
        assertEquals(TUNING.lightCore().coolingRemovalPerTick() / 2, half.coolingCapacity());
        assertTrue(half.coolingHeadroom() < 0, "half the cooling cannot take 194 heat a tick");
        assertTrue(half.heatRemoved() < half.heatIn());
        assertTrue(half.state().heat() > 0, "so stored heat now rises");
        assertEquals(ReactorAlarmCause.COOLING_DEGRADED, half.alarmCause());

        thermal.injectCoolingDamage(handle(ship), reactor.key(), 1000).orElseThrow();
        ReactorStatus severed = status(tickShip(ship), reactor);
        assertEquals(TUNING.lightCore().passiveRemovalPerTick(), severed.coolingCapacity());

        thermal.repairCooling(handle(ship), reactor.key()).orElseThrow();
        ReactorStatus repaired = status(runTicks(ship, 2), reactor);
        assertEquals(TUNING.lightCore().coolingRemovalPerTick(), repaired.coolingCapacity());
        assertEquals(0, repaired.state().coolingDamagePermille());
    }

    @Test
    @DisplayName("losing the coolant drops cooling capacity to the passive floor and raises the exhausted alarm")
    void coolantLossDropsCapacity() {
        ShipKey ship = admit(12);
        ComponentRecord reactor = generator(ship, ComponentGrade.LIGHT, 0, 384);
        consumer(ship, 1, 384);
        runTicks(ship, 3);
        PowerNodeId node = PowerNodeId.ofComponent(reactor.key());
        ReactorState running = thermal.last(ship).orElseThrow().reactors().get(node).state();
        ReactorState dry = new ReactorState(running.mode(), running.ceilingWatts(), running.targetWatts(),
                running.heat(), 0, running.coolingDamagePermille(), running.decayHeatPerTick(),
                running.restartTicksRemaining());
        thermal.install(new ReactorPersistState(ship, Map.of(node, dry), Map.of(), Map.of()));

        ReactorStatus status = status(tickShip(ship), reactor);
        assertEquals(TUNING.lightCore().passiveRemovalPerTick(), status.coolingCapacity(),
                "with no coolant only passive removal applies");
        assertTrue(status.coolingHeadroom() < 0);
        assertTrue(status.state().coolant() <= TUNING.lightCore().coolantRegenPerTick(),
                "coolant is empty bar one tick's regeneration");
    }

    @Test
    @DisplayName("a SCRAM drops what is drawn to zero but keeps making decay heat; a restart brings the load back")
    void scramAndRecovery() {
        ShipKey ship = admit(13);
        ComponentRecord reactor = generator(ship, ComponentGrade.LIGHT, 0, 384);
        consumer(ship, 1, 384);
        runTicks(ship, 10);

        assertEquals(ReactorMode.SCRAMMED, thermal.scram(handle(ship), reactor.key()).orElseThrow());
        ReactorStatus scrammed = status(tickShip(ship), reactor);
        assertEquals(ReactorMode.SCRAMMED, scrammed.state().mode());
        assertEquals(0, scrammed.utilizedWatts());
        assertEquals(0, scrammed.state().ceilingWatts());
        assertTrue(scrammed.heatIn() > 0, "decay heat keeps arriving after a scram: " + scrammed.heatIn());
        assertEquals(ReactorAlarmCause.SCRAMMED, scrammed.alarmCause());
        assertTrue(scrammed.coolingCapacity() >= scrammed.heatIn(), "and the loop still sheds it");

        runTicks(ship, 400);
        assertEquals(ReactorMode.RESTARTING, thermal.restart(handle(ship), reactor.key()).orElseThrow(),
                "the reactor has cooled below warning, so the restart is accepted");
        ReactorStatus recovered = status(runTicks(ship, TUNING.lightCore().restartTicks() + 40), reactor);
        assertEquals(ReactorMode.RUNNING, recovered.state().mode());
        assertEquals(384, recovered.utilizedWatts(), "the load is served again");
        assertEquals(0, recovered.state().heat());
        assertEquals(ReactorAlarmCause.NONE, recovered.alarmCause());
    }

    @Test
    @DisplayName("a network drawing past its carrying rating is flagged overloaded in the same thermal view")
    void overloadIsInTheView() {
        ShipKey ship = admit(14);
        generator(ship, ComponentGrade.LIGHT, 0, 384);
        register(ship, PowerTypes.CONDUIT, 1, 0, 32);
        consumer(ship, 2, 200);
        ReactorThermalView view = runTicks(ship, 3);
        assertTrue(view.networks().values().stream().anyMatch(network -> network.overloaded()),
                "200 W through one conduit of rating " + TUNING.conduitRatingWatts());
    }

    // ------------------------------------------------------------------ rig

    private ReactorStatus status(ReactorThermalView view, ComponentRecord reactor) {
        return view.reactors().get(PowerNodeId.ofComponent(reactor.key()));
    }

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

    private ComponentRecord generator(ShipKey ship, ComponentGrade grade, int x, int declared) {
        ComponentRecord record = registry.registerGraded(
                ship, PowerTypes.GENERATOR, grade, new ComponentPlacement(new BlockCell(x, 0, 0), UP),
                grade.freshHealth(), ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(PowerTypes.GENERATOR, declared, declared, true)),
                ComponentCause.FIXTURE, stamp()).orElseThrow();
        settle(ship);
        return record;
    }

    private ComponentRecord consumer(ShipKey ship, int x, int demand) {
        return register(ship, PowerTypes.CONSUMER, x, demand, demand);
    }

    private ComponentRecord register(ShipKey ship, ComponentTypeId type, int x, int declared, int link) {
        ComponentRecord record = registry.register(
                ship, type, new ComponentPlacement(new BlockCell(x, 0, 0), UP),
                new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(type, declared, link, true)),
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
        throw new AssertionError("published view did not converge for " + ship);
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
            topology, allocation, thermal}) {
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
