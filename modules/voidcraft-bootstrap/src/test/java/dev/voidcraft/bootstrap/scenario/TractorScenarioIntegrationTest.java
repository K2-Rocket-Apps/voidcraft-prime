package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.time.SimulationClock;
import dev.voidcraft.application.time.SimulationTimescale;
import dev.voidcraft.domain.tractor.TractorLinkHook;
import dev.voidcraft.domain.tractor.TractorViews;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import dev.voidcraft.model.tractor.TractorEmitterSample;
import dev.voidcraft.model.tractor.TractorFaultCode;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #278's in-process proof: {@code /voidcraftdev scenario tow} from one command to its outcome on
 * production systems composed over the fake adapter (ADR-0072), with nothing but the scenario manager
 * driving it — including under the developer timescale, and across a restart.
 *
 * <p>The fake integrates each ship's published actuator frame, so a latch, a pull, a tow under Helm and
 * a push move real (fake) hulls by the tractor's own forces; Valkyrien Skies' motion on a live server is
 * {@code scripts/combat-scenarios-live.sh tow}'s to record.
 */
class TractorScenarioIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000278");

    private static final String[] BEATS = {
        "port beam REFUSED TARGET_SHIELDED",
        "gunner sets the forward beam to 10 % strength",
        "forward beam LATCHED Corvette",
        "forward beam BROKE OVERSTRAINED",
        "Tug: TRACTOR BEAM LOST on the bridge board",
        "stern beam LATCHED Drone",
        "reeled in to the standoff",
        "Tug: at rest after the burn",
        "Drone followed under tow",
        "stern beam LET GO PUSHED_CLEAR",
    };

    @Test
    @DisplayName("the tow from one command: shield refused, corvette overstrained, drone held, pulled, towed, pushed")
    void theTowRunsFromOneCommandToPushedClear() {
        ScenarioHarness harness = towHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(new ScenarioRegistry().register(new TowScenario()),
                harness.systems, stage);
        List<TractorLinkHook.Event> events = new ArrayList<>();
        harness.tractors.addLinkHook(events::add);
        harness.step(null);

        manager.start("tow", request());
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 12_000, () -> run.lifecycle().ended());

        String transcript = String.join("\n", stage.announcements());
        System.out.println(transcript);
        assertEquals(ScenarioLifecycle.COMPLETED, run.lifecycle(), run.failure() + "\n" + transcript);
        assertTrue(run.outcome().startsWith("TOW COMPLETE"), run.outcome());
        DogfightScenarioIntegrationTest.assertBeats(stage, BEATS);

        // The ends are the tractor system's own, by name, in the order the script provoked them.
        List<Optional<TractorFaultCode>> ends = events.stream()
                .filter(event -> event.kind() == TractorLinkHook.Kind.ENDED
                        || event.kind() == TractorLinkHook.Kind.REFUSED)
                .map(TractorLinkHook.Event::code).toList();
        // Tractor v2: the snapped beam re-latches by itself (auto re-latch is on for HOLD), the corvette tears it
        // off again at once, and that second strain-out is "Can't hold her", which nothing re-latches.
        assertEquals(List.of(Optional.of(TractorFaultCode.TARGET_SHIELDED), Optional.of(TractorFaultCode.OVERSTRAINED),
                Optional.of(TractorFaultCode.CANT_HOLD), Optional.of(TractorFaultCode.PUSHED_CLEAR)), ends,
                events.toString());
        assertEquals(0, harness.tractors.linkCount(), "nothing is left held");

        List<CrewSeat> seats = run.context().crew().seats();
        manager.stop();
        DogfightScenarioIntegrationTest.assertNothingLeft(harness, stage, seats, PLAYER);
    }

    @Test
    @DisplayName("at a quarter speed, with hull motion in real time, the tow reaches the same verdict")
    void aQuarterSpeedTowReachesTheSameVerdict() {
        ScenarioHarness harness = towHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(new ScenarioRegistry().register(new TowScenario()),
                harness.systems, stage);
        SimulationClock clock = new SimulationClock();
        clock.set(SimulationTimescale.parse("0.25"));
        harness.step(null);
        manager.start("tow", request());
        ScenarioRun run = manager.active().orElseThrow();
        long serverTicks = 0;
        long steps = 0;
        while (!run.lifecycle().ended() && serverTicks < 60_000) {
            if (harness.serverTick(manager, clock, true)) {
                steps++;
            }
            serverTicks++;
        }

        String transcript = String.join("\n", stage.announcements());
        System.out.printf("tow at 0.25x: %d server ticks, %d steps%n", serverTicks, steps);
        assertEquals(ScenarioLifecycle.COMPLETED, run.lifecycle(), run.failure() + "\n" + transcript);
        assertTrue(run.outcome().startsWith("TOW COMPLETE"), run.outcome());
        DogfightScenarioIntegrationTest.assertBeats(stage, BEATS);
        assertEquals(serverTicks / 4, steps, "exactly one Voidcraft step per four server ticks");
        manager.stop();
    }

    @Test
    @DisplayName("whoever starts the tow watches from plain sight of the Tug, whose three emitters are all still cold")
    void theWatcherSeesTheTugBeforeHerEmittersWake() {
        ScenarioHarness harness = towHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(new ScenarioRegistry().register(new TowScenario()),
                harness.systems, stage);
        harness.step(null);
        manager.start("tow", request());
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 12_000, () -> run.lifecycle().ended() || stage.observerMoved(PLAYER));
        assertTrue(stage.observerMoved(PLAYER), "the watcher was left where they stood: " + run.failure() + "\n"
                + String.join("\n", stage.announcements()));
        ScenarioShip tug = run.context().ship(TowScenario.TUG);
        WorldPoint anchor = new ScenarioReadouts(run.context().systems()).frame(tug).orElseThrow().worldAnchor();
        WorldPoint eye = stage.observerAt(PLAYER).orElseThrow();
        double away = Math.sqrt(Math.pow(eye.x() - anchor.x(), 2) + Math.pow(eye.y() - anchor.y(), 2)
                + Math.pow(eye.z() - anchor.z(), 2));
        assertTrue(away < 64.0, "the watcher is " + away + " m from the Tug");
        List<TractorEmitterSample> emitters = harness.tractors.emitterSamples(tug.key(), harness.tick());
        assertEquals(3, emitters.size(), emitters.toString());
        assertTrue(emitters.stream().allMatch(emitter -> emitter.phase() == TractorEmitterPhase.COLD),
                "nothing has woken yet: " + emitters);
        manager.stop();
    }

    @Test
    @DisplayName("a restart releases the beam: every ship reloading leaves no link and none re-forms")
    void aRestartLeavesNoLink() {
        ScenarioHarness harness = towHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(new ScenarioRegistry().register(new TowScenario()),
                harness.systems, stage);
        List<TractorLinkHook.Event> events = new ArrayList<>();
        harness.tractors.addLinkHook(events::add);
        harness.step(null);
        manager.start("tow", request());
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 12_000, () -> run.lifecycle().ended()
                || run.currentStep().map(step -> step.label().startsWith("tow-")).orElse(false)
                && held(harness, run.context().ship(TowScenario.TUG).key()).isPresent());
        assertTrue(run.currentStep().map(step -> step.label().startsWith("tow-")).orElse(false),
                run.failure() + "\n" + String.join("\n", stage.announcements()));
        ShipKey tug = run.context().ship(TowScenario.TUG).key();
        ShipKey drone = run.context().ship(TowScenario.DRONE).key();
        assertEquals(drone, held(harness, tug).orElseThrow().target(), "the Drone is held before the restart");

        // What a restart does to every loaded ship: it unloads, and comes back. The scenario is not
        // stepped meanwhile — a restarted server has no scenario running either.
        for (ShipKey ship : List.of(tug, drone)) {
            harness.world.suspend(ship);
        }
        harness.step(null);
        for (ShipKey ship : List.of(tug, drone)) {
            harness.world.reload(ship);
        }
        harness.runUntil(null, 40, () -> false);

        assertEquals(0, harness.tractors.linkCount(), "links are not persisted, and none re-forms by itself");
        assertTrue(held(harness, tug).isEmpty());
        assertEquals(Optional.of(TractorFaultCode.SOURCE_LIFECYCLE), events.stream()
                .filter(event -> event.kind() == TractorLinkHook.Kind.ENDED).reduce((a, b) -> b)
                .flatMap(TractorLinkHook.Event::code), "the restart ended the link: " + events);
        assertTrue(harness.propulsion.lastPublishedExternal(drone).isEmpty(),
                "the Drone's frame carries no tractor wrench after the restart");
        manager.stop();
    }

    /**
     * The scenario harness with block inertia: the fake's one-metre-cube default makes the ends of a
     * thirteen-metre hull nearly weightless to a beam, where a Valkyrien Skies hull's tensor comes from
     * its blocks.
     */
    private static ScenarioHarness towHarness() {
        ScenarioHarness harness = new ScenarioHarness();
        harness.blockInertia = true;
        return harness;
    }

    private static Optional<TractorViews.Link> held(ScenarioHarness harness, ShipKey tug) {
        return harness.tractors.emittersOf(tug).stream().flatMap(emitter -> emitter.link().stream()).findFirst();
    }

    private static ScenarioStartRequest request() {
        return new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER));
    }
}
