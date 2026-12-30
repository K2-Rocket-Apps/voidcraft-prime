package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.tractor.TractorLinkHook;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.tractor.TractorFaultCode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * ADR-0138's tow casts: {@code /voidcraftdev scenario tow cast ...} with ships other than the ones it was written
 * for, from one command to {@code TOW COMPLETE}, on the ground as {@link TowOnTheGroundTest} fights it — every hull
 * weighed as Valkyrien Skies weighs it and held by the pad's friction.
 *
 * <p>Every ship a tow role offers is in at least one cast here, so an option the picker shows is one this test has
 * seen finish.
 */
class TowCastIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000136");

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
        "tower=endeavour",
        "runner=endeavour",
        "tower=endeavour runner=endeavour shielded=strake",
        "shielded=halcyon",
        "shielded=endeavour",
        "shielded=strake",
    })
    void theCastTowsFromOneCommandToPushedClear(String assignments) {
        ScenarioHarness harness = TowOnTheGroundTest.onTheGround();
        harness.world.integrateRotation(true);
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(new ScenarioRegistry().register(new TowScenario()),
                harness.systems, stage);
        List<TractorLinkHook.Event> events = new ArrayList<>();
        harness.tractors.addLinkHook(events::add);
        harness.step(null);

        manager.start("tow", request(cast(assignments)));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 20_000, () -> run.lifecycle().ended());

        String transcript = String.join("\n", stage.announcements());
        System.out.println(assignments + "\n" + transcript);
        assertEquals(ScenarioLifecycle.COMPLETED, run.lifecycle(), run.failure() + "\n" + transcript);
        assertTrue(run.outcome().startsWith("TOW COMPLETE"), run.outcome());
        List<Optional<TractorFaultCode>> ends = events.stream()
                .filter(event -> event.kind() == TractorLinkHook.Kind.ENDED
                        || event.kind() == TractorLinkHook.Kind.REFUSED)
                .map(TractorLinkHook.Event::code).toList();
        // Tractor v2: the snapped beam re-latches by itself (auto re-latch is on for HOLD), the corvette tears it
        // off again at once, and that second strain-out is "Can't hold her", which nothing re-latches.
        assertEquals(List.of(Optional.of(TractorFaultCode.TARGET_SHIELDED), Optional.of(TractorFaultCode.OVERSTRAINED),
                Optional.of(TractorFaultCode.CANT_HOLD), Optional.of(TractorFaultCode.PUSHED_CLEAR)), ends,
                events.toString());

        List<CrewSeat> seats = run.context().crew().seats();
        manager.stop();
        DogfightScenarioIntegrationTest.assertNothingLeft(harness, stage, seats, PLAYER);
    }

    static Map<String, String> cast(String assignments) {
        Map<String, String> cast = new LinkedHashMap<>();
        for (String each : assignments.split(" ")) {
            String[] pair = each.split("=");
            cast.put(pair[0], pair[1]);
        }
        return cast;
    }

    private static ScenarioStartRequest request(Map<String, String> cast) {
        return new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER),
                OptionalInt.empty(), Optional.empty(), cast);
    }
}
