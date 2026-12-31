package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.tractor.TractorLinkHook;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.tractor.TractorFaultCode;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * ADR-0138's capture casts: {@code /voidcraftdev scenario capture cast ...} with ships other than the ones it was
 * written for, from one command to {@code CAPTURE COMPLETE}, in the world {@link CaptureScenarioIntegrationTest}
 * fights it in. Every ship a capture role offers is in at least one cast here.
 */
class CaptureCastIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000136");

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
        "capturer=strake",
        "capturer=strake shielded=endeavour",
        "shielded=halcyon",
        "shielded=strake",
    })
    void theCastCapturesFromOneCommandToItsOutcome(String assignments) {
        ScenarioHarness harness = TowOnTheGroundTest.onTheGround();
        harness.world.integrateRotation(true);
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        HangarService hangars = new HangarService(harness.systems, stage, harness.world.locator(),
                harness.world.proximity(), () -> true, player -> true);
        harness.hangars = hangars;
        harness.tractors.useDocks(hangars);
        ScenarioManager manager = new ScenarioManager(new ScenarioRegistry().register(new CaptureScenario(hangars)),
                harness.systems, stage);
        List<TractorLinkHook.Event> events = new ArrayList<>();
        harness.tractors.addLinkHook(events::add);
        harness.step(null);

        manager.start("capture", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER),
                OptionalInt.empty(), Optional.empty(), TowCastIntegrationTest.cast(assignments)));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 40_000, () -> run.lifecycle().ended());

        String transcript = String.join("\n", stage.announcements());
        System.out.println(assignments + "\n" + transcript);
        assertEquals(ScenarioLifecycle.COMPLETED, run.lifecycle(), run.failure() + "\n" + transcript);
        assertTrue(run.outcome().startsWith("CAPTURE COMPLETE"), run.outcome());
        List<Optional<TractorFaultCode>> ends = events.stream()
                .filter(event -> event.kind() == TractorLinkHook.Kind.ENDED
                        || event.kind() == TractorLinkHook.Kind.REFUSED)
                .map(TractorLinkHook.Event::code)
                .filter(code -> !code.equals(Optional.of(TractorFaultCode.NO_HULL_ON_LINE)))
                .toList();
        // Tractor v2: the light beam re-latches the corvette by itself once (auto re-latch, HOLD) and is torn off
        // again at once, which is "can't hold her", CANT_HOLD.
        assertEquals(List.of(Optional.of(TractorFaultCode.OVERSTRAINED), Optional.of(TractorFaultCode.CANT_HOLD),
                Optional.of(TractorFaultCode.RELEASED_BY_CREW), Optional.of(TractorFaultCode.RELEASED_BY_CREW),
                Optional.of(TractorFaultCode.TARGET_SHIELDED), Optional.of(TractorFaultCode.TARGET_GONE)), ends,
                events.toString());

        List<CrewSeat> seats = run.context().crew().seats();
        manager.stop();
        DogfightScenarioIntegrationTest.assertNothingLeft(harness, stage, seats, PLAYER);
    }
}
