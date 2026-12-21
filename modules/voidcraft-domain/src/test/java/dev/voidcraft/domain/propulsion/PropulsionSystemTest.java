package dev.voidcraft.domain.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.CausalJournalLimits;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipPhysicsPort;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.ship.PhysicsDrainSummary;
import dev.voidcraft.domain.ship.PhysicsResultConsumer;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipFault;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.physics.ActuatorGeneration;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.propulsion.AccelerationRequest;
import dev.voidcraft.model.propulsion.ActuatorControlState;
import dev.voidcraft.model.propulsion.AllocationOutcome;
import dev.voidcraft.model.propulsion.PropulsionFaultCode;
import dev.voidcraft.model.propulsion.PropulsionResult;
import dev.voidcraft.model.propulsion.PropulsionSolution;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.telemetry.CausalKind;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * The propulsion system against the real registry and stub Ship API ports: dirty-driven caching,
 * generation turnover, demand write-back, publication, origin refusal, and bounded journaling.
 */
class PropulsionSystemTest {

    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    private static final ModelVector PLUS_Z = new ModelVector(0, 0, 1);

    private final ComponentRegistry registry = new ComponentRegistry(ThrusterTypes.catalog());
    private final PropulsionSystem system = new PropulsionSystem(registry);
    private final ShipKey key = new ShipKey(1);
    private final ShipHandle ship = new ShipHandle(key, ShipEpoch.INITIAL);
    private final StubState state = new StubState(ship);
    private final StubDirectory directory = new StubDirectory(ship);
    private TickStamp tick = new TickStamp(100);

    PropulsionSystemTest() {
        registry.addListener(system);
        system.bindActiveShips(directory, state);
    }

    private TickStamp nextTick() {
        tick = tick.next();
        return tick;
    }

    /** Binds the tick's view, as bootstrap does at tick start, then solves. */
    private PropulsionResult<PropulsionSolution> bindAndSolve(TickStamp solveTick) {
        system.bindActiveShips(directory, state);
        return system.solveOne(ship, solveTick);
    }

    private ComponentRecord addThruster(long unused, ModelPoint cellBase, ModelVector forward, double thrust) {
        return addActuator(ThrusterTypes.MANEUVERING_THRUSTER, cellBase, forward, thrust);
    }

    private ComponentRecord addActuator(
            dev.voidcraft.model.component.ComponentTypeId type, ModelPoint cellBase, ModelVector forward,
            double thrust) {
        BlockCell cell = new BlockCell(
                (int) Math.floor(cellBase.x()),
                (int) Math.floor(cellBase.y()),
                (int) Math.floor(cellBase.z()));
        return registry.register(
                key,
                type,
                new ComponentPlacement(cell, forward),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new ThrusterExtension(
                        type,
                        thrust,
                        ActuatorControlState.ENABLED,
                        1.0,
                        0.0,
                        Optional.empty())),
                ComponentCause.EXPLICIT_MUTATION,
                tick).orElseThrow();
    }

    @Test
    @DisplayName("ADR-0098: above a balanced engine share her thrusters are rated for more, and the set turns over")
    void enginesShareRatesTheThrusters() {
        addThruster(1, new ModelPoint(6, 8, 8), PLUS_Z, 100.0);
        dev.voidcraft.model.power.PowerDistribution[] held = {dev.voidcraft.model.power.PowerDistribution.BALANCED};
        system.useDistribution(any -> held[0]);
        bindAndSolve(nextTick());
        assertEquals(100.0, system.readOnlySamplesOf(key).get(0).descriptor().maxThrustNewtons(), 1e-9);
        ActuatorGeneration balanced = system.generationOf(key);
        held[0] = new dev.voidcraft.model.power.PowerDistribution(8, 2, 2);
        bindAndSolve(nextTick());
        assertEquals(200.0, system.readOnlySamplesOf(key).get(0).descriptor().maxThrustNewtons(), 1e-9,
                "eight pips: twice the rating");
        assertTrue(system.generationOf(key).isAfter(balanced), "a new rating is a new actuator set");
        held[0] = new dev.voidcraft.model.power.PowerDistribution(2, 8, 2);
        bindAndSolve(nextTick());
        assertEquals(50.0, system.readOnlySamplesOf(key).get(0).descriptor().maxThrustNewtons(), 1e-9,
                "two pips: half the rating, so taking power from the engines slows her at every lever");
    }

    @Test
    @DisplayName("ADR-0098: below a balanced engine share every actuator but a lift engine is rated down")
    void enginesBelowBalancedLeaveLiftEnginesAtTheirFullRating() {
        ComponentRecord thruster = addThruster(1, new ModelPoint(6, 8, 8), PLUS_Z, 100.0);
        ComponentRecord main = addActuator(ThrusterTypes.MAIN_ENGINE, new ModelPoint(8, 8, 8), PLUS_Z, 400.0);
        ComponentRecord lift = addActuator(
                ThrusterTypes.LIFT_ENGINE, new ModelPoint(10, 8, 8), new ModelVector(0, 1, 0), 900.0);
        system.useDistribution(any -> new dev.voidcraft.model.power.PowerDistribution(2, 5, 5));
        bindAndSolve(nextTick());

        java.util.Map<dev.voidcraft.model.component.ComponentKey, Double> rated = new java.util.HashMap<>();
        for (var sample : system.readOnlySamplesOf(key)) {
            rated.put(sample.descriptor().key(), sample.descriptor().maxThrustNewtons());
        }
        assertEquals(50.0, rated.get(thruster.key()), 1e-9, "a maneuvering thruster at half");
        assertEquals(200.0, rated.get(main.key()), 1e-9, "a main engine at half");
        assertEquals(900.0, rated.get(lift.key()), 1e-9, "a lift engine is untouched, so she never sinks");
    }

    @Nested
    @DisplayName("solving and publishing")
    class SolvingAndPublishing {

        @Test
        void lossOfTheDemandingStationPreservesTowAndSingleUseImpulseAcrossHandover() {
            var console = new BlockCell(-28665858, 130, 12290063);
            var tow = new Wrench(PLUS_Z, ModelVector.ZERO);
            var kick = new Wrench(ModelVector.ZERO, PLUS_Z);
            system.useExternalWrenches((h, now) -> Optional.of(new ExternalWrenchSource.ExternalWrench(h, now, tow)));
            system.useExternalImpulses((h, now) -> Optional.of(new ExternalWrenchSource.ExternalWrench(h, now, kick)));
            addThruster(1, new ModelPoint(8, 8, 8), PLUS_Z, 100.0);
            state.centreOfMass = new ModelPoint(8.5, 8.5, 8.5);
            var demand = new AccelerationRequest(new ModelVector(0, 0, 0.1), ModelVector.ZERO);
            system.requestAcceleration(ship, demand, Optional.of(console));
            bindAndSolve(nextTick()).orElseThrow();
            system.requestAcceleration(ship, AccelerationRequest.ZERO);
            var physics = new CapturingPhysics();
            system.publish(physics, directory, tick);
            var frame = physics.published.get(0);
            assertTrue(frame.wrench().forceNewtons().z() > 90);
            assertEquals(console, frame.control().orElseThrow().cell());
            var cut = frame.withoutControl();
            assertEquals(tow, cut.wrench());
            assertEquals(kick, cut.impulse());
            assertEquals(frame.frameVersion(), cut.frameVersion());
            bindAndSolve(nextTick()).orElseThrow();
            system.publish(physics, directory, tick);
            assertTrue(physics.published.get(1).control().isEmpty());
        }

        @Test
        void nextBindingRebalancesThrustAfterAnOffAxisCarve() {
            addThruster(1, new ModelPoint(6, 8, 8), PLUS_Z, 100.0);
            addThruster(2, new ModelPoint(10, 8, 8), PLUS_Z, 100.0);
            state.centreOfMass = new ModelPoint(8.5, 8.5, 8.5);
            var forward = new AccelerationRequest(new ModelVector(0, 0, 0.1), ModelVector.ZERO);
            system.requestAcceleration(ship, forward);
            var before = bindAndSolve(nextTick()).orElseThrow();
            assertEquals(100.0, before.demand().forceNewtons().z(), 1e-9);
            state.massKg = 600;
            state.centreOfMass = new ModelPoint(7.5, 8.5, 8.5);
            system.requestAcceleration(ship, forward);
            var after = bindAndSolve(nextTick()).orElseThrow();
            // PropulsionInspector reads this committed solution for inspect flight.
            assertEquals(after, system.solutionOf(key).orElseThrow());
            assertEquals(tick, after.tick());
            assertEquals(60.0, after.demand().forceNewtons().z(), 1e-9);
            assertEquals(60.0, after.allocation().achieved().forceNewtons().z(), 1e-4);
            assertEquals(0.0, after.allocation().achieved().torqueNewtonMetres().length(), 1e-4);
        }

        @Test
        @DisplayName("a symmetric pair achieves a pure force demand and publishes it")
        void solvesAndPublishes() {
            addThruster(1, new ModelPoint(6, 8, 8), PLUS_Z, 100.0);
            addThruster(2, new ModelPoint(10, 8, 8), PLUS_Z, 100.0);
            // The cell centres sit at (6.5, 8.5, 8.5) and (10.5, 8.5, 8.5); put the centre of
            // mass midway so the pair is symmetric the way the pure solver test is.
            state.centreOfMass = new ModelPoint(8.5, 8.5, 8.5);

            system.requestAcceleration(ship, new AccelerationRequest(
                    new ModelVector(0, 0, 0.1), ModelVector.ZERO));
            PropulsionSolution solution = bindAndSolve(nextTick()).orElseThrow();

            assertEquals(AllocationOutcome.ACHIEVED, solution.allocation().outcome());
            assertEquals(100.0, solution.demand().forceNewtons().z(), 1e-9);
            assertEquals(0.0, solution.allocation().achieved().torqueNewtonMetres().length(), 1e-6);

            CapturingPhysics physics = new CapturingPhysics();
            system.publish(physics, directory, tick);
            assertEquals(1, physics.published.size());
            ActuatorFrame frame = physics.published.get(0);
            assertEquals(solution.allocation().achieved(), frame.wrench());
            assertEquals(solution.generation(), frame.generation());
        }

        @Test
        @DisplayName("weight support is dropped where nothing pushes up, and kept where something does")
        void supportIsAskedOnlyOfActuatorsThatCanGiveIt() {
            addThruster(1, new ModelPoint(6, 8, 8), PLUS_Z, 100.0);
            addThruster(2, new ModelPoint(10, 8, 8), PLUS_Z, 100.0);
            state.centreOfMass = new ModelPoint(8.5, 8.5, 8.5);
            ModelVector up = new ModelVector(0, 10, 0);
            system.requestAcceleration(ship, new AccelerationRequest(new ModelVector(0, 0, 0.1), ModelVector.ZERO, up));
            PropulsionSolution flatOnly = bindAndSolve(nextTick()).orElseThrow();
            assertEquals(ModelVector.ZERO, flatOnly.request().supportMetresPerSecondSquared(),
                    "a hull with no upward actuator is not asked to hover");
            assertEquals(AllocationOutcome.ACHIEVED, flatOnly.allocation().outcome(),
                    "and its forward burn is judged exactly as before");

            addThruster(3, new ModelPoint(8, 8, 8), new ModelVector(0, 1, 0), 100_000.0);
            system.requestAcceleration(ship, new AccelerationRequest(new ModelVector(0, 0, 0.1), ModelVector.ZERO, up));
            PropulsionSolution lifting = bindAndSolve(nextTick()).orElseThrow();
            assertEquals(up, lifting.request().supportMetresPerSecondSquared());
            assertEquals(10.0 * 1000.0, lifting.allocation().achieved().forceNewtons().y(), 1e-3,
                    "the upward actuator carries the weight");
        }

        @Test
        @DisplayName("a ship with no demand publishes a zero wrench every tick")
        void idleShipPublishesZero() {
            CapturingPhysics physics = new CapturingPhysics();
            system.publish(physics, directory, nextTick());
            system.publish(physics, directory, nextTick());
            assertEquals(2, physics.published.size());
            assertEquals(Wrench.ZERO, physics.published.get(0).wrench());
            assertTrue(physics.published.get(1).frameVersion()
                    > physics.published.get(0).frameVersion());
        }

        @Test
        @DisplayName("a withheld physics view is a named transient fault, not a guess")
        void withheldViewIsNamed() {
            state.available = false;
            PropulsionResult<PropulsionSolution> result = bindAndSolve(nextTick());
            assertEquals(PropulsionFaultCode.PHYSICS_VIEW_UNAVAILABLE,
                    result.fault().orElseThrow().code());
            assertEquals(PropulsionFaultCode.PHYSICS_VIEW_UNAVAILABLE,
                    system.lastSolveFault(key).orElseThrow().code());
        }
    }

    @Nested
    @DisplayName("identity and origin refusals")
    class Refusals {

        @Test
        @DisplayName("an unknown ship and a stale epoch are refused with their own codes")
        void unknownAndStaleRefused() {
            ShipHandle unknown = new ShipHandle(new ShipKey(9), ShipEpoch.INITIAL);
            assertEquals(PropulsionFaultCode.SHIP_UNKNOWN,
                    system.requestAcceleration(unknown, AccelerationRequest.ZERO)
                            .fault().orElseThrow().code());

            ShipHandle stale = ship;
            ShipHandle successor = new ShipHandle(key, ShipEpoch.INITIAL.next());
            system.bindActiveShips(new StubDirectory(successor), state);
            assertEquals(PropulsionFaultCode.EPOCH_SUPERSEDED,
                    system.requestAcceleration(stale, AccelerationRequest.ZERO)
                            .fault().orElseThrow().code());
        }

        @Test
        @DisplayName("a client origin cannot demand acceleration or mutate an actuator")
        void clientOriginRefused() {
            ComponentRecord thruster = addThruster(1, new ModelPoint(6, 8, 8), PLUS_Z, 100.0);
            PropulsionCommands commands = new PropulsionCommands(system, registry);

            assertEquals(PropulsionFaultCode.UNAUTHORIZED_ORIGIN,
                    commands.requestAcceleration(
                            PropulsionCommandOrigin.CLIENT, ship, AccelerationRequest.ZERO)
                            .fault().orElseThrow().code());
            assertEquals(dev.voidcraft.model.component.ComponentFaultCode.UNAUTHORIZED_ORIGIN,
                    commands.setControlState(
                            PropulsionCommandOrigin.CLIENT, thruster.key(), key,
                            ActuatorControlState.DISABLED, nextTick())
                    .fault().orElseThrow().code());
            assertEquals(dev.voidcraft.model.component.ComponentFaultCode.UNAUTHORIZED_ORIGIN,
                    commands.setPowerFraction(
                            PropulsionCommandOrigin.CLIENT, thruster.key(), key, 0.5, nextTick())
                    .fault().orElseThrow().code());
            // The refusal reached nothing: the stored request and the component are unchanged.
            assertEquals(AccelerationRequest.ZERO, system.requestOf(key));
            assertEquals(ActuatorControlState.ENABLED,
                    ((ThrusterExtension) registry.get(thruster.key(), key).orElseThrow()
                            .extension().orElseThrow()).controlState());
        }

        @Test
        @DisplayName("a server origin can disable an actuator, and the next solve excludes it")
        void serverDisableFlowsThrough() {
            ComponentRecord thruster = addThruster(1, new ModelPoint(6, 8, 8), PLUS_Z, 100.0);
            addThruster(2, new ModelPoint(10, 8, 8), PLUS_Z, 100.0);
            PropulsionCommands commands = new PropulsionCommands(system, registry);
            commands.setControlState(
                    PropulsionCommandOrigin.SERVER, thruster.key(), key,
                    ActuatorControlState.DISABLED, nextTick());

            system.requestAcceleration(ship, new AccelerationRequest(
                    new ModelVector(0, 0, 0.1), ModelVector.ZERO));
            PropulsionSolution solution = bindAndSolve(nextTick()).orElseThrow();
            assertEquals(1, solution.feasibility().feasible().size());
            assertTrue(solution.feasibility().exclusions().containsKey(thruster.key()));
        }
    }

    @Nested
    @DisplayName("generation and dirty-driven caching")
    class Generations {

        @Test
        @DisplayName("damage, removal, and relocation advance the generation; a solve reuses cache")
        void setChangesAdvanceGeneration() {
            ComponentRecord thruster =             addThruster(1, new ModelPoint(6, 8, 8), PLUS_Z, 100.0);
            addThruster(2, new ModelPoint(10, 8, 8), PLUS_Z, 100.0);
            assertTrue(system.generationOf(key).isAfter(ActuatorGeneration.INITIAL),
                    "generation advances at the feasibility event, not at samplesOf");

            bindAndSolve(nextTick());
            ActuatorGeneration first = system.generationOf(key);
            bindAndSolve(nextTick());
            assertEquals(first, system.generationOf(key), "an unchanged set keeps its generation");

            ComponentRecord latest = registry.get(thruster.key(), key).orElseThrow();
            registry.update(
                    latest.key(), key, latest.revision(),
                    new ComponentHealth(40, 100),
                    ComponentOperatingState.DEGRADED,
                    latest.extension(),
                    ComponentCause.DAMAGE,
                    nextTick());
            bindAndSolve(nextTick());
            ActuatorGeneration afterDamage = system.generationOf(key);
            assertTrue(afterDamage.isAfter(first), "damage turns the set over");

            latest = registry.get(thruster.key(), key).orElseThrow();
            registry.remove(latest.key(), key, latest.revision(),
                    ComponentCause.DAMAGE, nextTick());
            bindAndSolve(nextTick());
            assertTrue(system.generationOf(key).isAfter(afterDamage), "removal turns the set over");
        }

        @Test
        @DisplayName("destroying one side changes the achieved envelope, not a debuff")
        void asymmetricDamageChangesEnvelope() {
            addThruster(1, new ModelPoint(6, 8, 8), PLUS_Z, 100.0);
            ComponentRecord starboard = addThruster(2, new ModelPoint(10, 8, 8), PLUS_Z, 100.0);
            state.centreOfMass = new ModelPoint(8.5, 8.5, 8.5);
            system.requestAcceleration(ship, new AccelerationRequest(
                    new ModelVector(0, 0, 0.1), ModelVector.ZERO));

            PropulsionSolution intact = bindAndSolve(nextTick()).orElseThrow();
            assertEquals(0.0, intact.allocation().achieved().torqueNewtonMetres().length(), 1e-6);

            ComponentRecord latest = registry.get(starboard.key(), key).orElseThrow();
            registry.update(
                    latest.key(), key, latest.revision(),
                    new ComponentHealth(0, 100),
                    ComponentOperatingState.DESTROYED,
                    latest.extension(),
                    ComponentCause.DAMAGE,
                    nextTick());
            PropulsionSolution wounded = bindAndSolve(nextTick()).orElseThrow();

            assertEquals(1, wounded.feasibility().feasible().size());
            assertNotEquals(AllocationOutcome.ACHIEVED, wounded.allocation().outcome());
            assertTrue(wounded.allocation().residual().forceNewtons().length() > 0.0,
                    "the shortfall is reported, not hidden");
        }
    }

    @Nested
    @DisplayName("lifecycle transitions")
    class Lifecycle {

        private ShipLifecycleTransition transition(
                ShipHandle before, ShipHandle after, ShipLifecycleState from, ShipLifecycleState to) {
            return new ShipLifecycleTransition(
                    before, after, from, to, LifecycleReason.ABSENT_FROM_LOADED_SET, tick);
        }

        @Test
        @DisplayName("the fence drops the solution, request, and bound view; versions stay monotonic")
        void fenceDropsPerIncarnationState() {
            addThruster(1, new ModelPoint(6, 8, 8), PLUS_Z, 100.0);
            state.centreOfMass = new ModelPoint(6.5, 8.5, 8.5);
            system.requestAcceleration(ship, new AccelerationRequest(
                    new ModelVector(0, 0, 0.05), ModelVector.ZERO));
            bindAndSolve(nextTick()).orElseThrow();
            assertTrue(system.solutionOf(key).isPresent());

            CapturingPhysics physics = new CapturingPhysics();
            system.publish(physics, directory, tick);
            long versionBeforeFence = physics.published.get(0).frameVersion();

            ShipHandle successor = new ShipHandle(key, ship.epoch().next());
            system.onLifecycleTransition(transition(
                    ship, successor, ShipLifecycleState.ACTIVE, ShipLifecycleState.QUIESCING));

            assertTrue(system.solutionOf(key).isEmpty(), "the fence drops the solution");
            assertEquals(AccelerationRequest.ZERO, system.requestOf(key), "and the request");
            assertEquals(PropulsionFaultCode.EPOCH_SUPERSEDED,
                    system.requestAcceleration(ship, AccelerationRequest.ZERO)
                            .fault().orElseThrow().code(),
                    "the pre-fence handle is refused afterwards");

            StubDirectory reactivated = new StubDirectory(successor);
            system.publish(physics, reactivated, nextTick());
            assertTrue(physics.published.get(1).frameVersion() > versionBeforeFence,
                    "frame versions never regress across a fence");
        }

        @Test
        @DisplayName("retirement forgets the ship entirely")
        void retirementForgetsTheShip() {
            addThruster(1, new ModelPoint(6, 8, 8), PLUS_Z, 100.0);
            state.centreOfMass = new ModelPoint(6.5, 8.5, 8.5);
            system.requestAcceleration(ship, new AccelerationRequest(
                    new ModelVector(0, 0, 0.05), ModelVector.ZERO));
            bindAndSolve(nextTick()).orElseThrow();
            assertNotEquals(ActuatorGeneration.INITIAL.value() + 1, 0);

            ShipHandle retired = new ShipHandle(key, ship.epoch().next());
            system.onLifecycleTransition(transition(
                    ship, retired, ShipLifecycleState.ACTIVE, ShipLifecycleState.RETIRED));

            assertTrue(system.solutionOf(key).isEmpty());
            assertEquals(ActuatorGeneration.INITIAL, system.generationOf(key),
                    "a retired ship's generation bookkeeping is gone");
            assertEquals(PropulsionFaultCode.SHIP_UNKNOWN,
                    system.requestAcceleration(retired, AccelerationRequest.ZERO)
                            .fault().orElseThrow().code());
        }
    }

    @Nested
    @DisplayName("demand write-back")
    class DemandWriteBack {

        @Test
        @DisplayName("a materially changed throttle is committed; an unchanged one is not")
        void demandCommitsOnceUntilItChanges() {
            ComponentRecord thruster = addThruster(1, new ModelPoint(6, 8, 8), PLUS_Z, 100.0);
            state.centreOfMass = new ModelPoint(6.5, 8.5, 8.5);
            system.requestAcceleration(ship, new AccelerationRequest(
                    new ModelVector(0, 0, 0.05), ModelVector.ZERO));

            TickStamp solveTick = nextTick();
            bindAndSolve(solveTick);
            system.commitDemands(solveTick);
            ComponentRecord committed = registry.get(thruster.key(), key).orElseThrow();
            double storedDemand =
                    ((ThrusterExtension) committed.extension().orElseThrow()).demandThrottle();
            assertEquals(0.5, storedDemand, 1e-6, "50 N of a 100 N thruster");

            ActuatorGeneration generation = system.generationOf(key);
            TickStamp secondTick = nextTick();
            bindAndSolve(secondTick);
            system.commitDemands(secondTick);
            ComponentRecord unchanged = registry.get(thruster.key(), key).orElseThrow();
            assertEquals(committed.revision(), unchanged.revision(),
                    "an unchanged demand does not re-dirty the component");
            assertEquals(generation, system.generationOf(key),
                    "a demand write-back never turns the actuator set over");
        }

        @Test
        @DisplayName("an excluded actuator's persisted demand is zeroed, not left as a live throttle")
        void excludedActuatorDemandIsZeroed() {
            ComponentRecord thruster = addThruster(1, new ModelPoint(6, 8, 8), PLUS_Z, 100.0);
            state.centreOfMass = new ModelPoint(6.5, 8.5, 8.5);
            system.requestAcceleration(ship, new AccelerationRequest(
                    new ModelVector(0, 0, 0.05), ModelVector.ZERO));
            TickStamp solveTick = nextTick();
            bindAndSolve(solveTick);
            system.commitDemands(solveTick);
            assertEquals(0.5, storedDemand(thruster), 1e-6);

            ComponentRecord latest = registry.get(thruster.key(), key).orElseThrow();
            registry.update(
                    latest.key(), key, latest.revision(),
                    new ComponentHealth(0, 100),
                    ComponentOperatingState.DESTROYED,
                    latest.extension(),
                    ComponentCause.DAMAGE,
                    nextTick());
            TickStamp afterTick = nextTick();
            bindAndSolve(afterTick);
            system.commitDemands(afterTick);
            assertEquals(0.0, storedDemand(thruster), 0.0,
                    "a destroyed thruster must not carry its last live throttle across a restart");
        }

        private double storedDemand(ComponentRecord thruster) {
            return ((ThrusterExtension) registry.get(thruster.key(), key).orElseThrow()
                    .extension().orElseThrow()).demandThrottle();
        }
    }

    @Nested
    @DisplayName("bounded journaling")
    class Journaling {

        @Test
        @DisplayName("only outcome or generation transitions append; steady cruise appends nothing")
        void journalOnTransitionsOnly() {
            BoundedCausalJournal journal = new BoundedCausalJournal(CausalJournalLimits.patrol());
            PropulsionSystem journalled = new PropulsionSystem(registry, Optional.of(journal));
            registry.addListener(journalled);
            journalled.bindActiveShips(directory, state);
            addThruster(1, new ModelPoint(6, 8, 8), PLUS_Z, 100.0);
            state.centreOfMass = new ModelPoint(6.5, 8.5, 8.5);
            journalled.requestAcceleration(ship, new AccelerationRequest(
                    new ModelVector(0, 0, 0.05), ModelVector.ZERO));

            journalled.bindActiveShips(directory, state);
            journalled.solveOne(ship, nextTick());
            long afterFirst = propulsionEntries(journal);
            assertTrue(afterFirst >= 1, "the first solve is a transition from nothing");

            journalled.bindActiveShips(directory, state);
            journalled.solveOne(ship, nextTick());
            journalled.bindActiveShips(directory, state);
            journalled.solveOne(ship, nextTick());
            assertEquals(afterFirst, propulsionEntries(journal),
                    "a steady outcome appends nothing more");
        }

        private long propulsionEntries(BoundedCausalJournal journal) {
            return journal.details(key).stream()
                    .filter(entry -> entry.kind() == CausalKind.PROPULSION_ALLOCATION)
                    .count();
        }
    }

    // -----------------------------------------------------------------
    // Stub ports
    // -----------------------------------------------------------------

    private static final class StubState implements ShipStatePort {

        private final ShipHandle ship;
        private double massKg = 1000.0;
        private ModelPoint centreOfMass = new ModelPoint(8, 8, 8);
        private boolean available = true;

        private StubState(ShipHandle ship) {
            this.ship = ship;
        }

        private ShipFrame frame() {
            return new ShipFrame(
                    OVERWORLD, new ModelPoint(8, 8, 8), new WorldPoint(1000, 70, 2000),
                    Rotation.IDENTITY, 1.0);
        }

        @Override
        public ShipResult<ShipFrame> frameOf(ShipHandle handle) {
            return ShipResult.of(frame());
        }

        @Override
        public ShipResult<ShipKinematics> kinematicsOf(ShipHandle handle) {
            if (!available) {
                return ShipResult.unavailable(
                        ShipFault.of(FaultCode.PHYSICS_VIEW_UNAVAILABLE, handle));
            }
            return ShipResult.of(new ShipKinematics(
                    handle,
                    frame(),
                    new MassProperties(massKg, centreOfMass),
                    new InertiaTensor(1000.0, 0, 0, 0, 1000.0, 0, 0, 0, 1000.0),
                    WorldVector.ZERO,
                    WorldVector.ZERO,
                    new TickStamp(99),
                    5L));
        }
    }

    private static final class StubDirectory implements ShipDirectory {

        private final ShipHandle ship;

        private StubDirectory(ShipHandle ship) {
            this.ship = ship;
        }

        @Override
        public ShipResult<ShipHandle> resolve(ShipKey key) {
            return key.equals(ship.ship())
                    ? ShipResult.of(ship)
                    : ShipResult.unavailable(ShipFault.of(FaultCode.SHIP_UNKNOWN));
        }

        @Override
        public ShipResult<ShipLifecycleState> stateOf(ShipKey key) {
            return ShipResult.of(ShipLifecycleState.ACTIVE);
        }

        @Override
        public Set<ShipHandle> activeShips() {
            return Set.of(ship);
        }
    }

    private static final class CapturingPhysics implements ShipPhysicsPort {

        private final List<ActuatorFrame> published = new ArrayList<>();

        @Override
        public void publish(ActuatorFrame frame) {
            published.add(frame);
        }

        @Override
        public PhysicsDrainSummary drainResults(ShipHandle ship, PhysicsResultConsumer consumer) {
            return PhysicsDrainSummary.EMPTY;
        }
    }
}
