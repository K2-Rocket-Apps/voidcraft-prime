package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.tractor.TractorLinkHook;
import dev.voidcraft.domain.tractor.TractorViews;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.tractor.TractorBehaviour;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@code /voidcraftdev scenario tow} on the ground, the way the first live run fought it (ADR-0072 D13).
 *
 * <p>The live run's {@code tow-pull} timed out after 2,400 ticks with the stern beam reading
 * {@code HOLD ship#2 at 21.6 m, strain 0.0/20}: the Drone had not moved. {@link TractorScenarioIntegrationTest}
 * passes the same step because its fake hulls move under any force at all — a viscous damping stands in
 * for the pad — where a Valkyrien Skies hull resting on the ground does not move until the force on it
 * exceeds its static friction. This test flies the same script, through the same crews, envelopes,
 * station pipeline and tick order, on a fake world that differs from that test's in the three ways
 * the live one does:
 *
 * <ul>
 *   <li>every hull is weighed as Valkyrien Skies weighs it ({@code vs_mass}: stone 2,500 kg, every
 *       Voidcraft block 1,000 kg), so the Drone is 167.5 t and the Tug 326 t;
 *   <li>every hull rests on the ground ({@code FakeShipWorld.restOnGround}) instead of the viscous
 *       stand-in: the ground bears its weight, holds its attitude, and holds it with Coulomb friction —
 *       stone (0.6) on packed ice (0.02), which the physics engine under Valkyrien Skies averages to
 *       0.31, under 10 m/s²;
 *   <li>three physics steps per server tick, as the engine takes, instead of one.
 * </ul>
 *
 * <p>Before ADR-0072 D13, {@link #theTowCompletesOnTheGround} failed exactly as the live run did —
 * {@code timed out after 2400 ticks ... HOLD ship#2 at 22.0 m, strain 0.0/20} — while
 * {@link #thePullIsAppliedAndTheReelEndsInHold} passed: the command was applied, the reel ran, the hull
 * did not follow. The spring asks at most {@code μω²·(22 − 12) m ≈ 41 t × 10 m/s² ≈ 0.41 MN} of a
 * Drone the ground holds with {@code 0.31 × 10 m/s² × 167.5 t ≈ 0.52 MN}.
 */
class TowOnTheGroundTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000279");

    /** Stone on packed ice, as the engine combines them: the mean of {@code vs_mass}'s 0.6 and 0.02. */
    static final double STONE_ON_PACKED_ICE = (0.6 + 0.02) / 2.0;

    /** Valkyrien Skies' gravity. */
    static final double GRAVITY = 10.0;

    @Test
    @DisplayName("the PULL press is drained APPLIED the tick after it is pressed, and its reel ends in HOLD at the"
            + " standoff: a stern beam reading HOLD is the reel's own end, not a dropped command")
    void thePullIsAppliedAndTheReelEndsInHold() {
        ScenarioHarness harness = onTheGround();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(new ScenarioRegistry().register(new TowScenario()),
                harness.systems, stage);
        List<TractorLinkHook.Event> events = new ArrayList<>();
        harness.tractors.addLinkHook(events::add);
        harness.step(null);
        manager.start("tow", request());
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 12_000, () -> run.lifecycle().ended()
                || run.currentStep().map(step -> step.label().equals("tow-pull")).orElse(false));
        assertTrue(run.currentStep().map(step -> step.label().equals("tow-pull")).orElse(false),
                run.failure() + "\n" + String.join("\n", stage.announcements()));
        // The press is made on the tick the step is entered, after that tick's drain.
        harness.runUntil(manager, 2, () -> false);
        ShipKey tug = run.context().ship(TowScenario.TUG).key();
        CrewSeat gunner = run.context().crew().seats().stream()
                .filter(seat -> seat.ship().equals(tug) && seat.role().equals(StationRoles.TACTICAL))
                .findFirst().orElseThrow();
        List<CommandAcknowledgement> modes = harness.drained.stream()
                .filter(ack -> ack.session().equals(gunner.session()))
                .filter(ack -> ack.kind().equals(StationCommandKinds.TRACTOR_SET_MODE)).toList();
        // Port HOLD, forward HOLD, stern HOLD, stern PULL: every one decided by a drain, and APPLIED.
        assertEquals(4, modes.size(), "every tractor key the gunner pressed was drained: " + modes);
        assertTrue(modes.stream().allMatch(ack -> ack.status() == CommandStatus.APPLIED), modes.toString());
        CommandAcknowledgement pull = modes.get(3);
        List<TractorLinkHook.Event> changes = events.stream()
                .filter(event -> event.kind() == TractorLinkHook.Kind.MODE_CHANGED).toList();
        assertEquals(TractorMode.PULL, changes.get(0).mode(), "the held stern link changed to PULL: " + changes);
        assertEquals(pull.tick(), changes.get(0).tick().tick(), "on the tick the PULL was drained");

        // The reel moves the commanded length at 2 m/s whether or not the hull follows, and a pull whose
        // commanded length reaches the standoff becomes a hold there: 22 m to 12 m is a hundred ticks.
        harness.runUntil(manager, 140, () -> false);
        TractorViews.Link held = link(harness, tug).orElseThrow();
        assertEquals(TractorMode.HOLD, held.mode(), "the reel's own end: " + held);
        assertEquals(TractorBehaviour.DEFAULT.minStandoffMetres(), held.holdLength(), 1e-9, held.toString());
        assertEquals(TractorMode.HOLD, events.stream()
                .filter(event -> event.kind() == TractorLinkHook.Kind.MODE_CHANGED)
                .reduce((first, second) -> second).orElseThrow().mode());
        manager.stop();
    }

    @Test
    @DisplayName("on the ground, the tow is fought to COMPLETED: the Drone is reeled in to the standoff")
    void theTowCompletesOnTheGround() {
        ScenarioHarness harness = onTheGround();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(new ScenarioRegistry().register(new TowScenario()),
                harness.systems, stage);
        harness.step(null);
        manager.start("tow", request());
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 20_000, () -> run.lifecycle().ended());

        String transcript = String.join("\n", stage.announcements());
        System.out.println(transcript);
        assertEquals(ScenarioLifecycle.COMPLETED, run.lifecycle(), run.failure() + "\n" + transcript);
        DogfightScenarioIntegrationTest.assertBeats(stage, "stern beam LATCHED Drone", "reeled in to the standoff",
                "Drone followed under tow", "stern beam LET GO PUSHED_CLEAR");
        manager.stop();
    }

    @Test
    @DisplayName("a step that times out waiting on a press names what became of it: drained, and with what answer")
    void aTimedOutWaitNamesWhatBecameOfItsPress() {
        // Ground no engine can drag a hull over: the Corvette's pilot presses Forward, the pipeline applies
        // it, and the Corvette never moves, so corvette-runs waits out its 1,200 ticks.
        ScenarioHarness harness = onTheGround();
        harness.world.restOnGround(5.0, GRAVITY);
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(new ScenarioRegistry().register(new TowScenario()),
                harness.systems, stage);
        harness.step(null);
        manager.start("tow", request());
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 12_000, () -> run.lifecycle().ended());

        assertEquals(ScenarioLifecycle.FAILED, run.lifecycle());
        assertTrue(run.failure().startsWith("step corvette-runs: timed out"), run.failure());
        assertTrue(run.failure().matches(".*Corvette pilot pressed forward \\(seq \\d+, submitted at tick \\d+\\):"
                + " drained APPLIED at tick \\d+.*"), run.failure());
        assertTrue(run.failure().contains("(commanded 20.0 m), force "), "the held link's reel and pull: "
                + run.failure());

        // The other two answers a press can have: none yet, and refused before anything was submitted.
        ScriptedCrew crew = run.context().crew();
        CrewSeat gunner = crew.seats().stream().filter(seat -> seat.role().equals(StationRoles.TACTICAL))
                .findFirst().orElseThrow();
        CrewAction strength = crew.tractorStrength(gunner, 1, 500);
        assertTrue(crew.drainReport(strength).endsWith(": accepted, no drain answer yet"), crew.drainReport(strength));
        int before = harness.drained.size();
        harness.step(null);
        crew.observe(harness.drained.subList(before, harness.drained.size()));
        assertTrue(crew.drainReport(strength).contains(": drained APPLIED at tick "), crew.drainReport(strength));
        CrewAction noSuchSlot = crew.tractor(gunner, 9, TractorMode.HOLD);
        assertTrue(crew.drainReport(noSuchSlot).endsWith("refused at the console, NO_TRACTOR_EMITTER"),
                crew.drainReport(noSuchSlot));
        assertEquals("no press was made", crew.drainReport(null));
        manager.stop();
    }

    /** The scenario harness with the three differences the class comment names. */
    static ScenarioHarness onTheGround() {
        ScenarioHarness harness = new ScenarioHarness();
        harness.blockInertia = true;
        harness.blockMass = ScenarioHarness.ENGINE_MASSES;
        harness.physicsStepsPerTick = 3;
        harness.world.linearDamping(0.0);
        harness.world.restOnGround(STONE_ON_PACKED_ICE, GRAVITY);
        return harness;
    }

    private static Optional<TractorViews.Link> link(ScenarioHarness harness, ShipKey tug) {
        return harness.tractors.emittersOf(tug).stream().flatMap(emitter -> emitter.link().stream()).findFirst();
    }

    private static ScenarioStartRequest request() {
        return new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER));
    }
}
