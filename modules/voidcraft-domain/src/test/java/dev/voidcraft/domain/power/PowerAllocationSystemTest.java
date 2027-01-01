package dev.voidcraft.domain.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.CausalJournalLimits;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.propulsion.ThrusterExtension;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.viewscreen.HullCameraTypes;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.launcher.LauncherExtension;
import dev.voidcraft.model.launcher.LauncherState;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerFaultCode;
import dev.voidcraft.model.power.PowerNetworkFlow;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.PowerResult;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.propulsion.ActuatorControlState;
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
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #16: P5 allocation against a published topology view, with storage, priorities,
 * transients, and actuator power fractions.
 */
class PowerAllocationSystemTest {

    private static final ModelVector UP = new ModelVector(0, 1, 0);
    private static final ActorKey CHIEF = new ActorKey(7L);

    private ComponentRegistry registry;
    private PowerNetworkSystem topology;
    private PowerAllocationSystem allocation;
    private PowerAllocationCommands commands;
    private BoundedCausalJournal journal;
    private long tick = 1L;

    @BeforeEach
    void setUp() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        dev.voidcraft.domain.atmosphere.AtmosphereTypes.registerInto(catalog);
        ThrusterTypes.registerInto(catalog);
        LauncherTypes.registerInto(catalog);
        HullCameraTypes.registerInto(catalog);
        dev.voidcraft.domain.tractor.TractorTypes.registerInto(catalog);
        dev.voidcraft.domain.sensor.WarpScannerTypes.registerInto(catalog);
        registry = new ComponentRegistry(catalog);
        topology = new PowerNetworkSystem(
                registry, new PowerTopologyScheduler(
                        PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        journal = new BoundedCausalJournal(CausalJournalLimits.patrol());
        allocation = new PowerAllocationSystem(registry, topology, Optional.of(journal));
        commands = new PowerAllocationCommands(allocation, (actor, ship) -> actor.equals(CHIEF));
        registry.addListener(topology);
        registry.addListener(allocation);
    }

    @Test
    @DisplayName("a generator feeds a consumer and the leftover charges storage")
    void generatorFeedsConsumerAndChargesStorage() {
        ShipKey ship = admit(1);
        register(ship, PowerTypes.GENERATOR, cell(0), 64, 16);
        register(ship, PowerTypes.STORAGE, cell(1), 32, 16);
        register(ship, PowerTypes.CONSUMER, cell(2), 8, 16);
        drain(ship);

        PowerAllocationView view = allocation.solve(handle(ship), stamp()).orElseThrow();
        assertTrue(view.conserves());
        PowerNetworkFlow flow = view.flows().values().iterator().next();
        assertEquals(64, flow.generation());
        assertEquals(8, flow.consumption());
        assertEquals(32, flow.storageCharge());
        assertEquals(24, flow.unused());
        PowerAllocationView again = allocation.solve(handle(ship), stamp()).orElseThrow();
        assertEquals(32, again.storedEnergy().values().iterator().next());
        assertEquals(0, again.flows().values().iterator().next().storageCharge());
        assertEquals(56, again.flows().values().iterator().next().unused());
    }

    @Test
    void droneBayUsesItsOwnServedGraphWattsAndAccountsForConcurrentLoads() {
        ShipKey ship = admit(1);
        register(ship, PowerTypes.GENERATOR, cell(0), 32, 64);
        var feed = register(ship, PowerTypes.CONSUMER, cell(1), 2, 64);
        drain(ship);
        var bay = new dev.voidcraft.model.drone.DroneBaySite(new dev.voidcraft.model.drone.DroneBayId(1),
                dev.voidcraft.model.component.ComponentGrade.CAPITAL, cell(1), cell(2), Optional.of(feed.key()));
        var drive = new dev.voidcraft.domain.drone.DroneBayPower(allocation);
        TickStamp tick = stamp();
        allocation.solve(handle(ship), tick);
        assertTrue(drive.draw(ship, bay, 2, tick));
        assertFalse(drive.draw(ship, bay, 20, tick));
        drive.declareDemand(handle(ship));
        tick = stamp();
        allocation.solve(handle(ship), tick);
        assertTrue(drive.draw(ship, bay, 20, tick));
        assertFalse(drive.draw(ship, bay, 15, tick), "one 20 W share may not fund two operations");
        drive.declareDemand(handle(ship));
        tick = stamp();
        var result = allocation.solve(handle(ship), tick).orElseThrow();
        var share = result.consumers().get(dev.voidcraft.model.power.PowerNodeId.ofComponent(feed.key()));
        assertEquals(35, share.demand());
        assertTrue(share.served() <= 32);
        assertFalse(drive.draw(ship, bay, 35, tick));
    }

    @Test
    @DisplayName("engineering priority sheds the lower band first")
    void priorityCommandShedsLowerBand() {
        ShipKey ship = admit(2);
        register(ship, PowerTypes.GENERATOR, cell(0), 10, 16);
        ComponentRecord high = register(ship, PowerTypes.CONSUMER, cell(1), 8, 16);
        ComponentRecord low = register(ship, PowerTypes.CONSUMER, cell(2), 8, 16);
        drain(ship);
        commands.setPriority(
                PowerCommandOrigin.CLIENT, handle(ship), CHIEF, high.key(),
                PowerPriority.HIGH, 1L, stamp()).orElseThrow();
        commands.setPriority(
                PowerCommandOrigin.CLIENT, handle(ship), CHIEF, low.key(),
                PowerPriority.LOW, 2L, stamp()).orElseThrow();

        PowerAllocationView view = allocation.solve(handle(ship), stamp()).orElseThrow();
        assertEquals(8, view.consumers().get(node(high.key())).served());
        assertEquals(2, view.consumers().get(node(low.key())).served());
        assertEquals(PowerShedReason.PRIORITY, view.consumers().get(node(low.key())).reason());
    }

    @Test
    @DisplayName("an unauthorized actor cannot set priority")
    void unauthorizedPriorityIsRefused() {
        ShipKey ship = admit(3);
        ComponentRecord consumer = register(ship, PowerTypes.CONSUMER, cell(0), 8, 16);
        drain(ship);
        PowerResult<PowerPriority> refused = commands.setPriority(
                PowerCommandOrigin.CLIENT,
                handle(ship),
                new ActorKey(99L),
                consumer.key(),
                PowerPriority.CRITICAL,
                1L,
                stamp());
        assertFalse(refused.isAvailable());
        assertEquals(PowerFaultCode.UNAUTHORIZED_ORIGIN, refused.fault().orElseThrow().code());
    }

    @Test
    @DisplayName("a client cannot invent a transient load")
    void clientTransientIsRefused() {
        ShipKey ship = admit(4);
        ComponentRecord consumer = register(ship, PowerTypes.CONSUMER, cell(0), 8, 16);
        drain(ship);
        PowerResult<Integer> refused = commands.reserveTransient(
                PowerCommandOrigin.CLIENT, handle(ship), consumer.key(), 16);
        assertEquals(PowerFaultCode.UNAUTHORIZED_ORIGIN, refused.fault().orElseThrow().code());
    }

    @Test
    @DisplayName("a same-tick transient sheds lower priority and expires after the solve")
    void transientShedsThenExpires() {
        ShipKey ship = admit(5);
        register(ship, PowerTypes.GENERATOR, cell(0), 10, 16);
        ComponentRecord weapons = register(ship, PowerTypes.CONSUMER, cell(1), 4, 16);
        ComponentRecord lights = register(ship, PowerTypes.CONSUMER, cell(2), 4, 16);
        drain(ship);
        allocation.setPriority(handle(ship), weapons.key(), PowerPriority.HIGH);
        allocation.setPriority(handle(ship), lights.key(), PowerPriority.LOW);
        commands.reserveTransient(
                PowerCommandOrigin.SERVER, handle(ship), weapons.key(), 8).orElseThrow();

        PowerAllocationView spiked = allocation.solve(handle(ship), stamp()).orElseThrow();
        assertEquals(10, spiked.consumers().get(node(weapons.key())).served());
        assertEquals(0, spiked.consumers().get(node(lights.key())).served());

        PowerAllocationView next = allocation.solve(handle(ship), stamp()).orElseThrow();
        assertEquals(4, next.consumers().get(node(weapons.key())).served());
        assertEquals(4, next.consumers().get(node(lights.key())).served());
    }

    @Test
    @DisplayName("an adjacent thruster receives a power fraction; a disconnected one is starved")
    void adjacentThrusterIsPoweredAndGapIsStarved() {
        ShipKey ship = admit(6);
        register(ship, PowerTypes.GENERATOR, cell(0), 8, 16);
        register(ship, PowerTypes.CONDUIT, cell(1), 0, 16);
        ComponentRecord powered = addThruster(ship, cell(2), 1.0);
        ComponentRecord starved = addThruster(ship, new BlockCell(10, 0, 0), 1.0);
        drain(ship);

        PowerAllocationView view = allocation.solve(handle(ship), stamp()).orElseThrow();
        assertEquals(1.0, view.attachedFraction(powered.key()).orElseThrow());
        assertEquals(0.0, view.attachedFraction(starved.key()).orElseThrow());
        ThrusterExtension live = (ThrusterExtension)
                registry.get(powered.key(), ship).orElseThrow().extension().orElseThrow();
        ThrusterExtension dead = (ThrusterExtension)
                registry.get(starved.key(), ship).orElseThrow().extension().orElseThrow();
        assertEquals(1.0, live.powerFraction());
        assertEquals(0.0, dead.powerFraction());
    }

    @Test
    @DisplayName("a dirty published view degrades rather than inventing a path")
    void dirtyViewDegrades() {
        ShipKey ship = admit(7);
        register(ship, PowerTypes.GENERATOR, cell(0), 64, 16);
        register(ship, PowerTypes.CONSUMER, cell(1), 8, 16);
        drain(ship);
        allocation.solve(handle(ship), stamp()).orElseThrow();
        register(ship, PowerTypes.CONDUIT, cell(2), 0, 16);
        PowerAllocationView degraded = allocation.solve(handle(ship), stamp()).orElseThrow();
        assertFalse(degraded.solvable());
        assertEquals(8, degraded.isolatedDemand());
    }

    @Test
    @DisplayName("material allocation transitions journal once, not every idle tick")
    void allocationJournalsTransitionsOnly() {
        ShipKey ship = admit(8);
        register(ship, PowerTypes.GENERATOR, cell(0), 16, 16);
        register(ship, PowerTypes.CONSUMER, cell(1), 8, 16);
        drain(ship);
        allocation.solve(handle(ship), stamp()).orElseThrow();
        long first = journal.details(ship).stream()
                .filter(entry -> entry.kind() == CausalKind.POWER_ALLOCATION)
                .count();
        allocation.solve(handle(ship), stamp()).orElseThrow();
        allocation.solve(handle(ship), stamp()).orElseThrow();
        long later = journal.details(ship).stream()
                .filter(entry -> entry.kind() == CausalKind.POWER_ALLOCATION)
                .count();
        assertEquals(1L, first);
        assertEquals(1L, later);
    }

    @Test
    @DisplayName("setting priority on a conduit is refused")
    void conduitIsNotAConsumer() {
        ShipKey ship = admit(9);
        ComponentRecord conduit = register(ship, PowerTypes.CONDUIT, cell(0), 0, 16);
        drain(ship);
        PowerResult<PowerPriority> refused =
                allocation.setPriority(handle(ship), conduit.key(), PowerPriority.HIGH);
        assertEquals(PowerFaultCode.NOT_A_CONSUMER, refused.fault().orElseThrow().code());
    }

    @Test
    @DisplayName("the ninth distinct priority command in one tick is rate limited")
    void ninthPriorityCommandIsRateLimited() {
        ShipKey ship = admit(10);
        ComponentRecord consumer = register(ship, PowerTypes.CONSUMER, cell(0), 8, 16);
        drain(ship);
        TickStamp sameTick = stamp();
        for (int i = 0; i < PowerAllocationCommands.MAX_COMMANDS_PER_TICK; i++) {
            assertTrue(commands.setPriority(
                    PowerCommandOrigin.CLIENT, handle(ship), CHIEF, consumer.key(),
                    PowerPriority.HIGH, i + 1L, sameTick).isAvailable());
        }
        PowerResult<PowerPriority> ninth = commands.setPriority(
                PowerCommandOrigin.CLIENT, handle(ship), CHIEF, consumer.key(),
                PowerPriority.LOW, 9L, sameTick);
        assertEquals(PowerFaultCode.RATE_LIMITED, ninth.fault().orElseThrow().code());
        PowerResult<PowerPriority> nextTick = commands.setPriority(
                PowerCommandOrigin.CLIENT, handle(ship), CHIEF, consumer.key(),
                PowerPriority.LOW, 10L, stamp());
        assertTrue(nextTick.isAvailable(), "a later tick resets the budget");
    }

    @Test
    @DisplayName("failing priority commands consume the same per-tick budget as successful ones")
    void failingPriorityCommandsConsumeBudget() {
        ShipKey ship = admit(11);
        register(ship, PowerTypes.CONSUMER, cell(0), 8, 16);
        drain(ship);
        TickStamp sameTick = stamp();
        for (int i = 0; i < PowerAllocationCommands.MAX_COMMANDS_PER_TICK; i++) {
            PowerResult<PowerPriority> refused = commands.setPriority(
                    PowerCommandOrigin.CLIENT, handle(ship), CHIEF, new ComponentKey(555L),
                    PowerPriority.HIGH, i + 1L, sameTick);
            assertEquals(PowerFaultCode.COMPONENT_UNKNOWN, refused.fault().orElseThrow().code());
        }
        PowerResult<PowerPriority> ninth = commands.setPriority(
                PowerCommandOrigin.CLIENT, handle(ship), CHIEF, new ComponentKey(555L),
                PowerPriority.HIGH, 9L, sameTick);
        assertEquals(PowerFaultCode.RATE_LIMITED, ninth.fault().orElseThrow().code(),
                "an actor cannot spend unbounded validation work on doomed commands");
    }

    @Test
    @DisplayName("stale and replayed priority sequences fail closed")
    void stalePrioritySequenceIsRefused() {
        ShipKey ship = admit(12);
        ComponentRecord consumer = register(ship, PowerTypes.CONSUMER, cell(0), 8, 16);
        drain(ship);
        assertTrue(commands.setPriority(
                PowerCommandOrigin.CLIENT, handle(ship), CHIEF, consumer.key(),
                PowerPriority.HIGH, 5L, stamp()).isAvailable());
        PowerResult<PowerPriority> replay = commands.setPriority(
                PowerCommandOrigin.CLIENT, handle(ship), CHIEF, consumer.key(),
                PowerPriority.LOW, 5L, stamp());
        assertEquals(PowerFaultCode.STALE_SEQUENCE, replay.fault().orElseThrow().code());
        PowerResult<PowerPriority> older = commands.setPriority(
                PowerCommandOrigin.CLIENT, handle(ship), CHIEF, consumer.key(),
                PowerPriority.LOW, 4L, stamp());
        assertEquals(PowerFaultCode.STALE_SEQUENCE, older.fault().orElseThrow().code());
        PowerResult<PowerPriority> zero = commands.setPriority(
                PowerCommandOrigin.CLIENT, handle(ship), CHIEF, consumer.key(),
                PowerPriority.LOW, 0L, stamp());
        assertEquals(PowerFaultCode.STALE_SEQUENCE, zero.fault().orElseThrow().code());
        PowerAllocationView view = allocation.solve(handle(ship), stamp()).orElseThrow();
        assertEquals(PowerPriority.HIGH, view.consumers().get(node(consumer.key())).priority());
    }

    @Test
    @DisplayName("a refused priority command may be corrected at the same sequence")
    void refusedPriorityMayRetrySameSequence() {
        ShipKey ship = admit(13);
        ComponentRecord consumer = register(ship, PowerTypes.CONSUMER, cell(0), 8, 16);
        drain(ship);
        TickStamp sameTick = stamp();
        PowerResult<PowerPriority> missing = commands.setPriority(
                PowerCommandOrigin.CLIENT, handle(ship), CHIEF, new ComponentKey(555L),
                PowerPriority.HIGH, 1L, sameTick);
        assertEquals(PowerFaultCode.COMPONENT_UNKNOWN, missing.fault().orElseThrow().code());
        PowerResult<PowerPriority> retry = commands.setPriority(
                PowerCommandOrigin.CLIENT, handle(ship), CHIEF, consumer.key(),
                PowerPriority.HIGH, 1L, sameTick);
        assertTrue(retry.isAvailable(), "Issue #15 sequence policy: a refusal may be corrected");
    }

    @Test
    @DisplayName("ADR-0098: the engines' pips scale an actuator's draw; below balanced a lift engine's is untouched")
    void enginePipsScaleActuatorDraw() {
        ShipKey ship = admit(41);
        register(ship, PowerTypes.GENERATOR, cell(0), 1_000_000, 1_000_000);
        ComponentRecord thruster = addActuator(ship, ThrusterTypes.MANEUVERING_THRUSTER, cell(1));
        ComponentRecord lift = addActuator(ship, ThrusterTypes.LIFT_ENGINE, cell(2));
        drain(ship);
        dev.voidcraft.model.power.PowerDistribution[] held = {dev.voidcraft.model.power.PowerDistribution.BALANCED};
        allocation.useDistribution(any -> held[0]);

        PowerAllocationView balanced = allocation.solve(handle(ship), stamp()).orElseThrow();
        int thrusterRated = balanced.attached().get(thruster.key()).demand();
        int liftRated = balanced.attached().get(lift.key()).demand();
        assertTrue(thrusterRated > 0 && liftRated > 0, "both actuators draw at a balanced share");

        held[0] = new dev.voidcraft.model.power.PowerDistribution(8, 2, 2);
        PowerAllocationView eight = allocation.solve(handle(ship), stamp()).orElseThrow();
        assertEquals(thrusterRated * 2, eight.attached().get(thruster.key()).demand(), "eight pips: double");
        assertEquals(liftRated * 2, eight.attached().get(lift.key()).demand(), "and a lift engine too");

        held[0] = new dev.voidcraft.model.power.PowerDistribution(2, 5, 5);
        PowerAllocationView two = allocation.solve(handle(ship), stamp()).orElseThrow();
        assertEquals(Math.round(thrusterRated * 0.5), two.attached().get(thruster.key()).demand(),
                "two pips: a thruster draws half");
        assertEquals(liftRated, two.attached().get(lift.key()).demand(),
                "a lift engine still draws, and delivers, in full");
    }

    @Test
    @DisplayName("a missing published view starves actuators rather than leaving a stale fraction")
    void missingPublishedViewStarvesActuators() {
        ShipKey ship = admit(14);
        ComponentRecord thruster = addThruster(ship, cell(0), 1.0);
        PowerAllocationView view = allocation.solve(handle(ship), stamp()).orElseThrow();
        assertEquals(0.0, view.attachedFraction(thruster.key()).orElseThrow());
        ThrusterExtension live = (ThrusterExtension)
                registry.get(thruster.key(), ship).orElseThrow().extension().orElseThrow();
        assertEquals(0.0, live.powerFraction());
    }

    @Test
    @DisplayName("an actuator that stopped drawing loses its fraction instead of keeping a stale one")
    void anActuatorThatCannotDrawIsDrivenToZero() {
        ShipKey ship = admit(15);
        register(ship, PowerTypes.GENERATOR, cell(0), 64, 16);
        ComponentRecord thruster = addThruster(ship, cell(1), 0.0);
        drain(ship);
        allocation.solve(handle(ship), stamp()).orElseThrow();
        assertEquals(1.0, fractionOf(ship, thruster.key()), "the served fraction is written first");

        // Destroyed actuators are not loads: nothing about them appears in the allocation view, so
        // an earlier revision left them holding the last fraction they were served. Feasibility
        // scales an actuator's authority by that number the moment its operating state recovers —
        // repair commits in P8, after this P5 write — so a stale 1.0 is thrust on power no network
        // delivered.
        ComponentRecord live = registry.get(thruster.key(), ship).orElseThrow();
        registry.update(
                live.key(),
                ship,
                live.revision(),
                new ComponentHealth(0, 100),
                ComponentOperatingState.DESTROYED,
                live.extension(),
                ComponentCause.EXPLICIT_MUTATION,
                stamp());
        PowerAllocationView view = allocation.solve(handle(ship), stamp()).orElseThrow();
        assertFalse(view.attached().containsKey(thruster.key()));
        assertEquals(0.0, fractionOf(ship, thruster.key()));
    }

    @Test
    @DisplayName("a launcher mount with transient demand appears as an attached load")
    void launcherMountWithTransientDemandIsAttached() {
        ShipKey ship = admit(16);
        register(ship, PowerTypes.GENERATOR, cell(0), 64, 16);
        ComponentRecord launcher = registerLauncher(ship, cell(1));
        drain(ship);
        allocation.reserveTransient(handle(ship), launcher.key(), 12).orElseThrow();

        PowerAllocationView view = allocation.solve(handle(ship), stamp()).orElseThrow();

        assertTrue(view.attached().containsKey(launcher.key()),
                "a launcher mount with non-zero transient demand this tick must appear as an "
                        + "attached load");
    }

    @Test
    @DisplayName("tractor v2: a cold emitter with nothing to do stands by on 5% of its draw; a reservation replaces it")
    void aColdTractorEmitterIsAStandingLoad() {
        ShipKey ship = admit(18);
        register(ship, PowerTypes.GENERATOR, cell(0), 64, 16);
        ComponentRecord emitter = registry.register(
                ship,
                dev.voidcraft.domain.tractor.TractorTypes.EMITTER,
                new ComponentPlacement(cell(1), UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(dev.voidcraft.model.tractor.TractorEmitterExtension.initial(
                        dev.voidcraft.domain.tractor.TractorTypes.EMITTER)),
                ComponentCause.FIXTURE,
                stamp()).orElseThrow();
        drain(ship);
        int standby = dev.voidcraft.model.tractor.TractorTuning.STANDARD
                .phaseDrawWatts(dev.voidcraft.model.tractor.TractorEmitterPhase.COLD);
        assertEquals(12, standby, "5% of the standard emitter's 240 W");

        PowerAllocationView idle = allocation.solve(handle(ship), stamp()).orElseThrow();
        assertEquals(standby, idle.attached().get(emitter.key()).demand());

        allocation.reserveTransient(handle(ship), emitter.key(), 120).orElseThrow();
        PowerAllocationView booting = allocation.solve(handle(ship), stamp()).orElseThrow();
        assertEquals(120, booting.attached().get(emitter.key()).demand(),
                "a phase's own reservation already holds the standby share; it is not added twice");

        registry.update(emitter.key(), ship, registry.get(emitter.key(), ship).orElseThrow().revision(),
                new ComponentHealth(100, 100), ComponentOperatingState.INOPERATIVE, emitter.extension(),
                ComponentCause.EXPLICIT_MUTATION, stamp()).orElseThrow();
        PowerAllocationView off = allocation.solve(handle(ship), stamp()).orElseThrow();
        assertFalse(off.attached().containsKey(emitter.key()), "an emitter switched off draws nothing");
    }

    @Test
    @DisplayName("a powered hull camera is a continuous attached view load")
    void hullCameraDrawsContinuousAttachedPower() {
        ShipKey ship = admit(17);
        register(ship, PowerTypes.GENERATOR, cell(0), 64, 16);
        ComponentRecord camera = registry.register(
                ship,
                HullCameraTypes.HULL_CAMERA,
                new ComponentPlacement(cell(1), UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.empty(),
                ComponentCause.FIXTURE,
                stamp()).orElseThrow();
        assertEquals(java.util.List.of(camera),
                registry.byCapability(ship, HullCameraTypes.HULL_CAMERA_CAPABILITY));
        assertEquals(HullCameraTypes.TUNING, HullCameraTypes.tuningOf(camera.typeId()).orElseThrow());
        drain(ship);

        PowerAllocationView view = allocation.solve(handle(ship), stamp()).orElseThrow();

        assertEquals(HullCameraTypes.TUNING.powerDrawWatts(),
                view.attached().get(camera.key()).demand());
        assertEquals(HullCameraTypes.TUNING.powerDrawWatts(),
                view.attached().get(camera.key()).served());
    }

    /** ADR-0186: a warp scanner listens all the time, so it is a continuous load of its class's draw. */
    @Test
    void aWarpScannerIsAContinuousLoadOfItsClass() {
        ShipKey ship = admit(18);
        register(ship, PowerTypes.GENERATOR, cell(0), 2_000, 16);
        ComponentRecord scanner = registry.registerGraded(ship,
                dev.voidcraft.domain.sensor.WarpScannerTypes.WARP_SCANNER,
                dev.voidcraft.model.component.ComponentGrade.SUPERCAPITAL, new ComponentPlacement(cell(1), UP),
                new ComponentHealth(600, 600), ComponentOperatingState.OPERATIONAL, Optional.empty(),
                ComponentCause.FIXTURE, stamp()).orElseThrow();
        drain(ship);

        PowerAllocationView view = allocation.solve(handle(ship), stamp()).orElseThrow();

        assertEquals(480, view.attached().get(scanner.key()).demand());
        assertEquals(480, view.attached().get(scanner.key()).served());
    }

    @Test
    void aDeadPlantReservesBatteryPowerForAirRatherThanWeapons() {
        ShipKey ship = admit(55);
        var battery = register(ship, PowerTypes.STORAGE, cell(0), 102_400, 64);
        register(ship, PowerTypes.CONDUIT, cell(1), 0, 64);
        var tube = registerLauncher(ship, cell(2));
        var air = registerLifeSupport(ship, cell(-1));
        var batteryNode = PowerNodeId.ofComponent(battery.key());
        allocation.install(new PowerAllocationPersistState(ship, Map.of(batteryNode, 102_400), Map.of()));
        drain(ship);
        allocation.reserveTransient(handle(ship), tube.key(), 80).orElseThrow();
        allocation.reserveTransient(handle(ship), air.key(), 24).orElseThrow();
        var solved = allocation.solve(handle(ship), stamp()).orElseThrow();
        assertEquals(24, solved.attached().get(air.key()).served());
        assertEquals(0, solved.attached().get(tube.key()).served());
        assertEquals(102_376, solved.stored(batteryNode).orElseThrow());
    }

    /** Full rooms draw nothing; the lock must not drop and let a gun spend the battery until the air asks again. */
    @Test
    void anIdleLifeSupportUnitStillHoldsTheLock() {
        ShipKey ship = admit(59);
        var battery = register(ship, PowerTypes.STORAGE, cell(0), 102_400, 64);
        register(ship, PowerTypes.CONDUIT, cell(1), 0, 64);
        var tube = registerLauncher(ship, cell(2));
        registerLifeSupport(ship, cell(-1));
        var batteryNode = PowerNodeId.ofComponent(battery.key());
        allocation.install(new PowerAllocationPersistState(ship, Map.of(batteryNode, 102_400), Map.of()));
        drain(ship);
        allocation.reserveTransient(handle(ship), tube.key(), 80).orElseThrow();
        var solved = allocation.solve(handle(ship), stamp()).orElseThrow();
        assertTrue(allocation.lifeSupportStatus(ship).active(), "an idle unit still marks the network as air");
        assertEquals(0, solved.attached().get(tube.key()).served());
        assertEquals(102_400, solved.stored(batteryNode).orElseThrow());
    }

    /** A battery side with no life support on it is not locked: the launcher may use it. */
    @Test
    void aBatteryOnlySideWithoutAirIsNotLocked() {
        ShipKey ship = admit(60);
        var battery = register(ship, PowerTypes.STORAGE, cell(0), 102_400, 64);
        register(ship, PowerTypes.CONDUIT, cell(1), 0, 64);
        var tube = registerLauncher(ship, cell(2));
        allocation.install(new PowerAllocationPersistState(ship,
                Map.of(PowerNodeId.ofComponent(battery.key()), 102_400), Map.of()));
        drain(ship);
        allocation.reserveTransient(handle(ship), tube.key(), 80).orElseThrow();
        var solved = allocation.solve(handle(ship), stamp()).orElseThrow();
        assertFalse(allocation.lifeSupportStatus(ship).active());
        assertEquals(80, solved.attached().get(tube.key()).served());
    }

    /** A charging battery changes every tick; its energy is written at most once per 100 ticks, not 20 a second. */
    @Test
    void chargingWritesAtMostTenSnapshotsInFiftySeconds() {
        ShipKey ship = admit(56);
        register(ship, PowerTypes.GENERATOR, cell(0), 1_024, 2_048);
        var battery = register(ship, PowerTypes.STORAGE, cell(1), 102_400, 2_048);
        drain(ship);
        int writes = 0;
        for (int i = 0; i < 1_000; i++) {
            allocation.solve(handle(ship), stamp()).orElseThrow();
            var dirty = allocation.snapshotDirty();
            if (!dirty.isEmpty()) {
                writes++;
                allocation.acknowledge(dirty);
            }
        }
        var stored = allocation.last(ship).orElseThrow().stored(node(battery.key())).orElseThrow();
        assertEquals(102_000, stored, "102 W for 1,000 ticks");
        assertTrue(writes >= 1 && writes <= 10, "writes in 1,000 ticks of charge: " + writes);
    }

    /** A flush (shutdown, unload) writes the exact stored energy even inside the 100-tick window. */
    @Test
    void aFlushWritesTheExactStoredEnergy() {
        ShipKey ship = admit(57);
        register(ship, PowerTypes.GENERATOR, cell(0), 1_024, 2_048);
        var battery = register(ship, PowerTypes.STORAGE, cell(1), 102_400, 2_048);
        drain(ship);
        for (int i = 0; i < 3; i++) {
            allocation.solve(handle(ship), stamp()).orElseThrow();
        }
        assertTrue(allocation.snapshotDirty().isEmpty(), "three ticks of charge wait for the window");
        allocation.flushAll();
        var dirty = allocation.snapshotDirty();
        assertEquals(1, dirty.size());
        assertEquals(306, dirty.get(0).storedEnergy().get(node(battery.key())));
        allocation.acknowledge(dirty);
        allocation.flushAll();
        assertTrue(allocation.snapshotDirty().isEmpty(), "nothing unsaved is left to flush");
    }

    /** A priority order is still written in the tick it was made. */
    @Test
    void aPriorityChangeIsWrittenAtOnce() {
        ShipKey ship = admit(58);
        register(ship, PowerTypes.GENERATOR, cell(0), 64, 64);
        var load = register(ship, PowerTypes.CONSUMER, cell(1), 8, 64);
        drain(ship);
        allocation.solve(handle(ship), stamp()).orElseThrow();
        allocation.acknowledge(allocation.snapshotDirty());
        allocation.setPriority(handle(ship), load.key(), PowerPriority.HIGH);
        assertEquals(1, allocation.snapshotDirty().size());
    }

    private ComponentRecord registerLifeSupport(ShipKey ship, BlockCell cell) {
        var unit = dev.voidcraft.domain.atmosphere.AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK;
        var catalog = new dev.voidcraft.domain.component.ComponentDiscoveryCatalog();
        dev.voidcraft.domain.atmosphere.AtmosphereDiscoveryRules.registerInto(catalog);
        var discovered = catalog.find(unit).orElseThrow().rule().discover(
                new dev.voidcraft.model.block.BlockSample(cell, unit, true, Optional.empty())).orElseThrow();
        return registry.registerGraded(ship, discovered.typeId(), discovered.grade(), discovered.placement(),
                discovered.health(), discovered.operatingState(), discovered.extension(), ComponentCause.FIXTURE,
                stamp()).orElseThrow();
    }

    private ComponentRecord registerLauncher(ShipKey ship, BlockCell cell) {
        LauncherExtension extension = new LauncherExtension(
                LauncherTypes.LAUNCHER_MOUNT, MunitionKind.MISSILE, LauncherState.initial());
        return registry.register(
                ship,
                LauncherTypes.LAUNCHER_MOUNT,
                new ComponentPlacement(cell, UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(extension),
                ComponentCause.FIXTURE,
                stamp()).orElseThrow();
    }

    private double fractionOf(ShipKey ship, ComponentKey actuator) {
        ThrusterExtension extension = (ThrusterExtension)
                registry.get(actuator, ship).orElseThrow().extension().orElseThrow();
        return extension.powerFraction();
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

    private ComponentRecord addThruster(ShipKey ship, BlockCell cell, double power) {
        return addActuator(ship, ThrusterTypes.MANEUVERING_THRUSTER, cell, power);
    }

    private ComponentRecord addActuator(ShipKey ship, ComponentTypeId type, BlockCell cell) {
        return addActuator(ship, type, cell, 1.0);
    }

    private ComponentRecord addActuator(ShipKey ship, ComponentTypeId type, BlockCell cell, double power) {
        return registry.register(
                ship,
                type,
                new ComponentPlacement(cell, new ModelVector(0, 0, 1)),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new ThrusterExtension(
                        type,
                        100.0,
                        ActuatorControlState.ENABLED,
                        power,
                        0.0,
                        Optional.empty())),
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

    private static dev.voidcraft.model.power.PowerNodeId node(ComponentKey key) {
        return dev.voidcraft.model.power.PowerNodeId.ofComponent(key);
    }
}
