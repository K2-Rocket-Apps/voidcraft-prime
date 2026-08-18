package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.helm.HelmCommands;
import dev.voidcraft.domain.helm.HelmSystem;
import dev.voidcraft.domain.helm.PhysicsResultIngestor;
import dev.voidcraft.domain.propulsion.PropulsionCommands;
import dev.voidcraft.domain.propulsion.PropulsionSystem;
import dev.voidcraft.domain.propulsion.ThrusterExtension;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.station.HelmIntentHandler;
import dev.voidcraft.domain.station.HelmLeaseBridge;
import dev.voidcraft.domain.station.StationCommandBus;
import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.domain.station.StationRegistry;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.helm.AssistFlags;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.propulsion.ActuatorControlState;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationPolicy;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * One Helm Forward, admitted through the real station pipeline, must reach the physics port as a
 * nonzero published wrench — and must keep doing so on the ticks after the press.
 *
 * <p><b>The gap this closes.</b> Before it, two tests proved a nonzero published wrench
 * ({@code PoweredFlightIntegrationTest}, {@code DevFixtureFlightTest}) and both reached
 * {@code HelmCommands.submitIntent} directly, bypassing sessions, leases, and
 * {@code StationCommandBus} entirely. One test drove the station pipeline
 * ({@code StationAuthorityIntegrationTest}) but re-submitted the stick on every single tick and
 * asserted on the fake world's velocity rather than on the frame. Nothing joined the two, so
 * "a station-admitted Forward becomes a published wrench, and stays one" was assumed rather than
 * proved — and a live ship that would not move had no test that should have failed.
 *
 * <p>The two properties are separate on purpose. {@link #oneForwardPressPublishesANonzeroWrench}
 * is the chain; {@link #theWrenchSurvivesTheTicksAfterThePress} is the part a console actually
 * depends on, because a physical console sends <b>one</b> envelope per click and the ship has to
 * keep thrusting until the pilot asks for something else. A pipeline that only thrusts on ticks
 * carrying an envelope passes every per-tick-resubmission test and cannot fly a real console.
 */
class HelmForwardPublishedWrenchTest {

    private static final ModelVector PLUS_Z = new ModelVector(0, 0, 1);
    private static final ActorKey PILOT = new ActorKey(11);
    private static final SessionKey PILOT_SESSION = new SessionKey(100, 1);
    private static final BlockCell HELM_CELL = new BlockCell(8, 6, 8);

    /** Big enough that the plate's 122.5 t answers a full stick rather than saturating on it. */
    private static final double THRUSTER_NEWTONS = 2_000_000.0;

    private FakeShipWorld world;
    private ShipKey key;
    private ShipHandle ship;
    private ComponentRegistry registry;
    private PropulsionSystem propulsion;
    private HelmSystem helm;
    private StationProtocol protocol;
    private StationCommandBus bus;
    private PhysicsResultIngestor ingest;
    private StationDescriptor helmStation;
    private RecordingPhysicsPort physics;
    private TickStamp tick = new TickStamp(300);

    @BeforeEach
    void setUp() {
        world = FakeShipWorld.withOnePlateShip();
        key = world.directory().activeShips().iterator().next().ship();
        ship = world.handleOf(key);
        physics = new RecordingPhysicsPort(world.physics());

        registry = new ComponentRegistry(ThrusterTypes.catalog());
        propulsion = new PropulsionSystem(registry);
        PropulsionCommands propulsionCommands = new PropulsionCommands(propulsion, registry);
        helm = new HelmSystem(propulsion, propulsionCommands);
        HelmCommands helmCommands = new HelmCommands(helm);
        ingest = new PhysicsResultIngestor(propulsion);
        // Deliberately NOT setGains, so nothing here depends on a tuned demand. It is worth being
        // clear about what that does and does not buy: these thrusters are rated well above the
        // ask, so this suite would still pass on a much smaller stick gain. Whether the shipped
        // authority is large enough to fly a hull is DevFixtureFlightTest's assertion, not this
        // one. What this proves is the chain.
        registry.addListener(propulsion);
        world.lifecycle().addLifecycleListener(propulsion);
        world.lifecycle().addLifecycleListener(helm);
        world.integratePublishedWrenches(true);

        stationsAndBus(helmCommands);

        addThruster(new BlockCell(5, 6, 8));
        addThruster(new BlockCell(10, 6, 8));
        helm.bindActiveShips(world.directory(), world.state());
        propulsion.bindActiveShips(world.directory(), world.state());
    }

    private void stationsAndBus(HelmCommands helmCommands) {
        StationRegistry stations = new StationRegistry();
        protocol = new StationProtocol(
                stations, StationPolicy.standard(), StationPermissions.standard(), world.proximity());
        protocol.observe(ship);
        protocol.addLeaseListener(new HelmLeaseBridge(helmCommands, StationRoles.HELM));
        bus = new StationCommandBus(protocol, List.of(StationCommandKinds.HELM_SET_INTENT));
        bus.register(new HelmIntentHandler(helmCommands));
        bus.start();
        helmStation = stations.bind(key, StationRoles.HELM, HELM_CELL, ControlSharing.EXCLUSIVE, tick);
        world.placeActor(key, PILOT, HELM_CELL);
    }

    @Test
    @DisplayName("one station-admitted Forward becomes a nonzero published actuator frame")
    void oneForwardPressPublishesANonzeroWrench() {
        seatAndTakeControl();

        CommandAcknowledgement acknowledgement = pressForward();
        assertEquals(CommandStatus.ACCEPTED, acknowledgement.status(),
                "the submission stage must admit a Forward from the lease holder");
        CommandAcknowledgement applied = drain();
        assertEquals(CommandStatus.APPLIED, applied.status(),
                "the drain stage must apply it: " + applied.reason());

        assertEquals(forwardStick(), helm.intentOf(key),
                "the admitted stick must be the one the console sent");

        solveAndPublish();

        ActuatorFrame frame = physics.last().orElseThrow(
                () -> new AssertionError("P10 published no actuator frame at all"));
        assertEquals(ship, frame.ship());
        assertTrue(frame.wrench().forceNewtons().z() > 0.0,
                "a Forward press must publish forward force, got " + frame.wrench());
        assertEquals(0.0, frame.wrench().forceNewtons().x(), 1e-9);
        assertEquals(0.0, frame.wrench().forceNewtons().y(), 1e-9);
        assertEquals(0.0, frame.wrench().torqueNewtonMetres().length(), 1e-6,
                "a Forward press must not publish spin: " + frame.wrench());
        assertEquals(propulsion.solutionOf(key).orElseThrow().allocation().achieved(), frame.wrench(),
                "P10 must publish the wrench P6 achieved, not a zero it substituted");
    }

    @Test
    @DisplayName("the published wrench survives the ticks after the press, with no resubmission")
    void theWrenchSurvivesTheTicksAfterThePress() {
        seatAndTakeControl();
        pressForward();
        drain();

        // A physical console sends one envelope per click. Everything after this point is what the
        // ship does on its own, and it is the half no previous test covered: every station test
        // resubmitted the stick every tick, which would hide an intent cleared underneath it.
        double previous = 0.0;
        for (int held = 0; held < 20; held++) {
            solveAndPublish();
            ActuatorFrame frame = physics.last().orElseThrow();
            assertTrue(frame.wrench().forceNewtons().z() > 0.0,
                    "tick " + held + " after the press published no forward force: " + frame.wrench());
            double speed = world.state().kinematicsOf(ship).orElseThrow()
                    .linearVelocityMetresPerSecond().length();
            assertTrue(speed > previous,
                    "tick " + held + " after the press did not accelerate the ship: "
                            + previous + " -> " + speed + " m/s");
            previous = speed;
        }
        assertNotEquals(0L, physics.last().orElseThrow().frameVersion());
    }

    @Test
    @DisplayName("the Helm's own velocity line rises, not just the world's")
    void theVelocityLineRises() {
        seatAndTakeControl();
        pressForward();
        drain();

        // The console does NOT read the ship state port. `BridgeStatusSourceImpl.helmStatus` fills
        // HELM_IDX_VEL_* from `HelmSystem.lastSample`, which is only ever written by
        // `recordKinematics` from a frame `PhysicsResultIngestor` accepted at P1 — behind seven
        // rejection rules including R6's actuator-generation check. A ship can therefore be
        // genuinely accelerating while the pilot's velocity line reads 0.0 for ever, which is
        // indistinguishable from the defect this whole branch is about. Assert the line the pilot
        // actually looks at.
        assertEquals(0.0, helmVelocityLine(), 1e-9, "the line starts at rest");
        for (int held = 0; held < 10; held++) {
            solveAndPublish();
            ingestPhysics();
        }
        assertTrue(helmVelocityLine() > 0.0,
                "the Helm's velocity line must leave 0.0 m/s once the ship is under thrust");

        double climbed = helmVelocityLine();
        solveAndPublish();
        ingestPhysics();
        assertTrue(helmVelocityLine() > climbed,
                "and must keep climbing while the thrust is held: "
                        + climbed + " -> " + helmVelocityLine());
    }

    @Test
    @DisplayName("a Forward with no control lease publishes nothing at all")
    void withoutALeaseNothingIsPublished() {
        protocol.openSession(
                PILOT_SESSION, PILOT, ship, helmStation.id(), StationAccessMode.PHYSICAL, tick)
                .orElseThrow();
        // Session but no lease: the negative half of the same chain, so a test that passes because
        // everything publishes a nonzero wrench regardless cannot survive.
        pressForward();
        drain();
        solveAndPublish();

        assertEquals(0.0, physics.last().orElseThrow().wrench().forceNewtons().length(), 1e-9,
                "an unleased Forward must publish nothing");
        assertEquals(0.0, world.state().kinematicsOf(ship).orElseThrow()
                .linearVelocityMetresPerSecond().length(), 1e-9);
    }

    private void seatAndTakeControl() {
        protocol.openSession(
                PILOT_SESSION, PILOT, ship, helmStation.id(), StationAccessMode.PHYSICAL, tick)
                .orElseThrow();
        protocol.acquire(PILOT_SESSION, tick).orElseThrow();
    }

    private CommandAcknowledgement pressForward() {
        return bus.submit(
                new CommandEnvelope(
                        PILOT_SESSION,
                        nextTick().tick(),
                        StationCommandKinds.HELM_SET_INTENT,
                        ship,
                        helmStation.id(),
                        CommandTarget.NONE,
                        new CommandPayload.HelmIntentPayload(forwardStick())),
                tick);
    }

    private CommandAcknowledgement drain() {
        return bus.drain(tick).get(0);
    }

    /** P6, P8, P10 and one physics step, in the composition root's order. */
    private void solveAndPublish() {
        TickStamp solveTick = nextTick();
        helm.bindActiveShips(world.directory(), world.state());
        propulsion.bindActiveShips(world.directory(), world.state());
        helm.solve(world.directory(), solveTick);
        propulsion.solve(world.directory(), solveTick);
        propulsion.commitDemands(solveTick);
        helm.commitAuthority(world.directory(), solveTick);
        propulsion.publish(physics, world.directory(), solveTick);
        world.simulatePhysicsTick(key);
    }

    /** P1, exactly as FlightTickDriver.ingestPhysics runs it. */
    private void ingestPhysics() {
        ingest.ingest(ship, world.directory(), physics);
        ingest.lastAccepted(key).ifPresent(helm::recordKinematics);
    }

    /** What the console's HELM_IDX_VEL_* fields are filled from. */
    private double helmVelocityLine() {
        return helm.lastSample(key)
                .map(sample -> sample.linearVelocityMetresPerSecond().length())
                .orElse(0.0);
    }

    private static HelmIntent forwardStick() {
        // Exactly what HelmManeuvers.forButton(BUTTON_HELM_MANEUVER_BASE) builds for the console's
        // Forward key; HelmManeuversTest pins the two together.
        return new HelmIntent(
                PLUS_Z, ModelVector.ZERO, Optional.empty(), Optional.empty(),
                1.0, AssistFlags.NONE, false);
    }

    private void addThruster(BlockCell cell) {
        registry.register(
                key,
                ThrusterTypes.MANEUVERING_THRUSTER,
                new ComponentPlacement(cell, PLUS_Z),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new ThrusterExtension(
                        ThrusterTypes.MANEUVERING_THRUSTER,
                        THRUSTER_NEWTONS,
                        ActuatorControlState.ENABLED,
                        1.0,
                        0.0,
                        Optional.empty())),
                ComponentCause.EXPLICIT_MUTATION,
                tick).orElseThrow();
    }

    private TickStamp nextTick() {
        tick = new TickStamp(tick.tick() + 1L);
        return tick;
    }
}
