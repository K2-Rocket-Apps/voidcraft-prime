package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.tractor.TractorGroupEvent;
import dev.voidcraft.domain.tractor.TractorLinkHook;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorGroupEventKind;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Tractor v2's three movie scenarios from one command each to their outcome, on production systems over the fake
 * adapter (plan section 9.2, tests 11b and 11c): the beats come from the tractor system, never from a clock.
 */
class TractorFilmScenarioIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000530");

    @Test
    @DisplayName("tow line: one beam holds the running corvette, the group calls the second, two hold her, reel, warm")
    void towLine() {
        Run run = run(TractorFilmScenario.Film.TOWLINE);
        DogfightScenarioIntegrationTest.assertBeats(run.stage, new String[] {
            "tractors at AUTO GROUP",
            "E1 beam LATCHED Corvette",
            "pilot presses FORWARD",
            "the group calls E2 in to help",
            "E1 and E2 HOLD Corvette together",
            "pilot cuts her engine",
            "2 beams reeled in to 30 m",
            "2 beams holding her close",
            "2 beams WARM",
        });
        // Plan 3.3 step 3 calls help at strain 10 or when the need passes 0.8 of the linked cap, whichever comes
        // first; with the latch ramp no longer counted as strain (TractorLatchRampTest) the need comes first here, so
        // the second beam is called before the first warns. Either way the group must not give her up.
        assertTrue(run.groups.stream().noneMatch(event -> event.reason().filter(TractorFaultCode.CANT_HOLD::equals)
                .isPresent()), "the two beams held her; the group never gave up: " + run.groups);
        assertTrue(run.groups.stream().filter(event -> event.kind() == TractorGroupEventKind.LATCH
                || event.kind() == TractorGroupEventKind.SYNC_LATCH).count() >= 2,
                "two beams latched on her: " + run.groups);
    }

    @Test
    @DisplayName("push off: held, reeled in, pushed clear, warm, and not grabbed back")
    void pushOff() {
        Run run = run(TractorFilmScenario.Film.PUSHOFF);
        DogfightScenarioIntegrationTest.assertBeats(run.stage, new String[] {
            "E1 beam LATCHED Drone",
            "reeled in to the standoff",
            "E1 beam LET GO PUSHED_CLEAR",
            "E1 WARM after the push",
            "no beam went back to her",
        });
        List<Optional<TractorFaultCode>> ends = run.links.stream()
                .filter(event -> event.kind() == TractorLinkHook.Kind.ENDED).map(TractorLinkHook.Event::code).toList();
        assertEquals(List.of(Optional.of(TractorFaultCode.PUSHED_CLEAR)), ends, run.links.toString());
    }

    @Test
    @DisplayName("bringing her in: caught from cold, reeled in, carried, let go, warm, closed and cold")
    void bringingHerIn() {
        Run run = run(TractorFilmScenario.Film.BRINGIN);
        DogfightScenarioIntegrationTest.assertBeats(run.stage, new String[] {
            "E1 beam LATCHED Drone",
            "reeled in to the standoff",
            "beams WARM",
            "E1 closed and COLD",
        });
    }

    @Test
    @DisplayName("the film picker's start: whoever started it watches from above the Tug, and the film plays the same")
    void theWatchingStartPutsItsStarterAboveTheTug() {
        Run run = run(TractorFilmScenario.Film.PUSHOFF, true);
        assertTrue(run.watched, "the starter was put where they can watch");
        DogfightScenarioIntegrationTest.assertBeats(run.stage, new String[] {
            "E1 beam LATCHED Drone",
            "E1 beam LET GO PUSHED_CLEAR",
        });
        assertTrue(!run(TractorFilmScenario.Film.PUSHOFF).watched,
                "the plain start leaves its starter where they stand");
    }

    private record Run(FakeScenarioStage stage, List<TractorLinkHook.Event> links, List<TractorGroupEvent> groups,
            boolean watched) {
    }

    private static Run run(TractorFilmScenario.Film film) {
        return run(film, false);
    }

    private static Run run(TractorFilmScenario.Film film, boolean watch) {
        ScenarioHarness harness = new ScenarioHarness();
        harness.blockInertia = true;
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new TractorFilmScenario(film, watch)), harness.systems, stage);
        List<TractorLinkHook.Event> links = new ArrayList<>();
        List<TractorGroupEvent> groups = new ArrayList<>();
        harness.tractors.addLinkHook(links::add);
        harness.tractors.addGroupHook(groups::add);
        harness.step(null);
        manager.start(film.id() + (watch ? "-watch" : ""), new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER)));
        ScenarioRun run = manager.active().orElseThrow();
        boolean[] watched = {false};
        harness.runUntil(manager, 12_000, () -> {
            watched[0] |= stage.observerMoved(PLAYER);
            return run.lifecycle().ended();
        });
        String transcript = String.join("\n", stage.announcements());
        System.out.println(transcript);
        links.stream().filter(event -> event.kind() == TractorLinkHook.Kind.ENDED)
                .forEach(event -> System.out.println("LINK-ENDED " + event));
        assertEquals(ScenarioLifecycle.COMPLETED, run.lifecycle(), run.failure() + "\n" + transcript + "\nlinks: "
                + links.stream().filter(event -> event.kind() != TractorLinkHook.Kind.MODE_CHANGED).toList());
        assertTrue(run.outcome().startsWith(film.id().toUpperCase(java.util.Locale.ROOT) + " COMPLETE"),
                run.outcome());
        assertEquals(0, harness.tractors.linkCount(), "nothing is left held");
        return new Run(stage, links, groups, watched[0]);
    }
}
