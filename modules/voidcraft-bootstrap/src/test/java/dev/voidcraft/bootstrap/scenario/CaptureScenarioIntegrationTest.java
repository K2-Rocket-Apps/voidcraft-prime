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
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #289's in-process proof: {@code /voidcraftdev scenario capture} from one command to its outcome on
 * production systems composed over the fake adapter (ADR-0081), with nothing but the scenario manager driving
 * it, at 1.0 and at a quarter speed, and across a restart.
 *
 * <p>The world is the one {@link TowOnTheGroundTest} fights the tow in, so a thrust rating or a beam's force
 * means what it means live: every hull weighed as Valkyrien Skies weighs it, three physics steps a tick, and
 * every hull resting on the ground with stone-on-ice friction — the corvette the capital beam drags against
 * its own engine, the Tender whose bay beam's reaction the ground takes, and the shuttle it leads home. The
 * Endeavour lifts off her pad on her lift engines, and from then on flies: gravity pulls her, nothing bears or
 * brakes her, and she turns ({@link FakeShipWorld#restOnGround}).
 */
class CaptureScenarioIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000289");

    /** Beats a camera harness keys on, in the order the script provokes them. */
    static final String[] BEATS = {
        "Endeavour: pilot presses GO TO",
        "Endeavour: hovering over the Corvette",
        "Endeavour: light beam LATCHED Corvette",
        "Corvette: pilot presses FORWARD and runs",
        "Endeavour: light beam BROKE OVERSTRAINED",
        "Endeavour: capital beam TOW LATCHED the running Corvette",
        "Endeavour: second capital beam TOW LATCHED the running Corvette",
        "Endeavour: two capital beams on the Corvette, forces ADD",
        "second capital beam LET GO RELEASED_BY_CREW; the capital beam holds the Corvette alone",
        "she turns round with the Corvette in tow",
        "Endeavour: the Corvette is held on a",
        "Endeavour: TURNED",
        "Endeavour: CARRIED the Corvette",
        "- capital beam LET GO RELEASED_BY_CREW; the Corvette is free",
        "Endeavour: hovering over the Bastion",
        "Endeavour: capital beam REFUSED TARGET_SHIELDED",
        "Tender: shuttle LAUNCHED",
        "Tender: gunner presses DOCK on the bay's beam",
        "Tender: bay beam DOCK LATCHED the shuttle",
        "Tender: shuttle DOCKED in the Shuttle Bay",
        "Tender: RECOVER pressed with the shuttle held DOCKED in the bay's beam",
        "Tender: shuttle RECOVERED into her bay; the bay's beam lets go TARGET_GONE",
    };

    @Test
    @DisplayName("the capture from one command: a light beam breaks, two capital beams tow a running corvette through"
            + " a turn and a carry, a shield refuses a capital beam, and the Tender docks and recovers her shuttle")
    void theCaptureRunsFromOneCommandToItsOutcome() {
        Rig rig = new Rig();
        List<TractorLinkHook.Event> events = new ArrayList<>();
        rig.harness.tractors.addLinkHook(events::add);
        ScenarioRun run = rig.start();
        rig.harness.runUntil(rig.manager, 40_000, () -> run.lifecycle().ended());

        String transcript = String.join("\n", rig.stage.announcements());
        System.out.println(transcript);
        assertEquals(ScenarioLifecycle.COMPLETED, run.lifecycle(), run.failure() + "\n" + transcript);
        assertTrue(run.outcome().startsWith("CAPTURE COMPLETE"), run.outcome());
        DogfightScenarioIntegrationTest.assertBeats(rig.stage, BEATS);

        // The ends are the tractor system's own, by name, in the order the script provoked them.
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
        assertEquals(0, rig.harness.tractors.linkCount(), "nothing is left held");

        List<CrewSeat> seats = run.context().crew().seats();
        rig.manager.stop();
        DogfightScenarioIntegrationTest.assertNothingLeft(rig.harness, rig.stage, seats, PLAYER);
    }

    @Test
    @DisplayName("Issue #664: the capture's DOCK grants a controlled approach for its pair only, its TOW grants"
            + " nothing, and nothing is left granted once the beams let go")
    void theCapturesDockAloneIsAControlledContact() {
        dev.voidcraft.domain.collision.ContactEpisodeBook book =
                new dev.voidcraft.domain.collision.ContactEpisodeBook(1, java.util.Set.of());
        Rig rig = new Rig();
        java.util.function.LongSupplier now = () -> rig.harness.systems.now().tick();
        dev.voidcraft.bootstrap.collision.SoftContactGrants.install(() -> Optional.of(book), now);
        try {
            var grants = book.authorizations();
            List<String> seen = new ArrayList<>();
            // The production hook first, then a witness of what it granted at that very transition.
            rig.harness.tractors.addLinkHook(dev.voidcraft.bootstrap.collision.SoftContactGrants::onTractorEvent);
            rig.harness.tractors.addLinkHook(event -> {
                if (event.target().isEmpty() || event.kind() != TractorLinkHook.Kind.LATCHED
                        && event.kind() != TractorLinkHook.Kind.MODE_CHANGED) {
                    return;
                }
                ShipKey target = event.target().get();
                boolean docked = grants.grantsOf(event.source(), now.getAsLong()).stream().anyMatch(grant ->
                        grant.cause() == dev.voidcraft.model.collision.ContactAuthorization.Cause.TRACTOR_DOCK
                                && grant.scope().covers(Optional.of(target)));
                var slow = grants.classify(event.source(), Optional.of(target), 2.0,
                        java.util.OptionalDouble.of(0.0), now.getAsLong()).kind();
                var ram = grants.classify(event.source(), Optional.of(target), 60.0,
                        java.util.OptionalDouble.of(0.0), now.getAsLong()).kind();
                seen.add(event.mode() + " granted=" + docked + " slow=" + slow + " ram=" + ram);
            });
            ScenarioRun run = rig.start();
            rig.harness.runUntil(rig.manager, 40_000, () -> run.lifecycle().ended());
            assertEquals(ScenarioLifecycle.COMPLETED, run.lifecycle(), run.failure());

            assertTrue(seen.contains("DOCK granted=true slow=CONTROLLED ram=IMPACT"), seen.toString());
            assertTrue(seen.stream().filter(line -> line.startsWith("TOW"))
                    .allMatch(line -> line.equals("TOW granted=false slow=IMPACT ram=IMPACT")), seen.toString());
            assertTrue(seen.stream().anyMatch(line -> line.startsWith("TOW")), "the tow was seen: " + seen);
            for (ShipKey ship : grants.ships()) {
                assertTrue(grants.grantsOf(ship, now.getAsLong()).stream().noneMatch(grant -> grant.cause()
                        == dev.voidcraft.model.collision.ContactAuthorization.Cause.TRACTOR_DOCK),
                        "a DOCK grant outlived its link: " + grants.grantsOf(ship, now.getAsLong()));
            }
        } finally {
            dev.voidcraft.bootstrap.collision.SoftContactGrants.install(Optional::empty, () -> 0);
        }
    }

    @Test
    @org.junit.jupiter.api.Disabled("Tractor v2 owner decision: a beam's charge is simulation time (ADR-0059"
            + " slows every cooldown) while Valkyrien Skies hull motion is not slowed, so at 0.25x the running"
            + " corvette has four times as long, in real time, to run before a capital beam can fire. It is at"
            + " 22 m/s by then and tears the TOW off a tick after it latches (CANT_HOLD). Either the cycle runs on"
            + " the server's clock under slow motion, or this run stays off; see the tractor v2 build report")
    @DisplayName("at a quarter speed, with hull motion in real time, the capture reaches the same verdict")
    void aQuarterSpeedCaptureReachesTheSameVerdict() {
        Rig rig = new Rig();
        SimulationClock clock = new SimulationClock();
        clock.set(SimulationTimescale.parse("0.25"));
        List<TractorLinkHook.Event> events = new ArrayList<>();
        rig.harness.tractors.addLinkHook(events::add);
        ScenarioRun run = rig.start();
        long serverTicks = 0;
        long steps = 0;
        while (!run.lifecycle().ended() && serverTicks < 160_000) {
            if (rig.harness.serverTick(rig.manager, clock, true)) {
                steps++;
            }
            serverTicks++;
        }

        String transcript = String.join("\n", rig.stage.announcements());
        System.out.printf("capture at 0.25x: %d server ticks, %d steps%n", serverTicks, steps);
        assertEquals(ScenarioLifecycle.COMPLETED, run.lifecycle(), run.failure() + "\n" + transcript + "\n"
                + events.stream().filter(event -> event.kind() != TractorLinkHook.Kind.REFUSED
                        || !event.code().equals(Optional.of(TractorFaultCode.NO_HULL_ON_LINE))).toList());
        assertTrue(run.outcome().startsWith("CAPTURE COMPLETE"), run.outcome());
        DogfightScenarioIntegrationTest.assertBeats(rig.stage, BEATS);
        assertEquals(serverTicks / 4, steps, "exactly one Voidcraft step per four server ticks");
        rig.manager.stop();
    }

    @Test
    @DisplayName("a restart mid-carry releases the tether: every ship reloading leaves no link and none re-forms")
    void aRestartMidCarryLeavesNoLink() {
        Rig rig = new Rig();
        List<TractorLinkHook.Event> events = new ArrayList<>();
        rig.harness.tractors.addLinkHook(events::add);
        ScenarioRun run = rig.start();
        rig.harness.runUntil(rig.manager, 40_000, () -> run.lifecycle().ended()
                || run.currentStep().map(step -> step.label().equals("turn-and-carry")).orElse(false)
                && run.stepElapsedTicks() > 100);
        assertTrue(run.currentStep().map(step -> step.label().equals("turn-and-carry")).orElse(false),
                run.failure() + "\n" + String.join("\n", rig.stage.announcements()));
        ShipKey endeavour = run.context().ship(CaptureScenario.ENDEAVOUR).key();
        ShipKey corvette = run.context().ship(CaptureScenario.CORVETTE).key();
        List<TractorViews.Link> held = links(rig, endeavour);
        assertEquals(1, held.size(), "the capital beam holds the Corvette before the restart: " + held);
        assertTrue(held.stream().allMatch(link -> link.target().equals(corvette) && link.mode() == TractorMode.TOW));

        // What a restart does to every loaded ship: it unloads, and comes back. The scenario is not stepped
        // meanwhile: a restarted server has no scenario running either.
        for (ShipKey ship : List.of(endeavour, corvette)) {
            rig.harness.world.suspend(ship);
        }
        rig.harness.step(null);
        for (ShipKey ship : List.of(endeavour, corvette)) {
            rig.harness.world.reload(ship);
        }
        rig.harness.runUntil(null, 40, () -> false);

        assertTrue(links(rig, endeavour).isEmpty(), "links are not persisted, and none re-forms by itself");
        assertEquals(Optional.of(TractorFaultCode.SOURCE_LIFECYCLE), events.stream()
                .filter(event -> event.kind() == TractorLinkHook.Kind.ENDED)
                .filter(event -> event.source().equals(endeavour) && event.mode() == TractorMode.TOW)
                .reduce((first, second) -> second).flatMap(TractorLinkHook.Event::code),
                "the restart ended the tether: " + events);
        assertTrue(rig.harness.propulsion.lastPublishedExternal(corvette).isEmpty(),
                "the Corvette's frame carries no tractor wrench after the restart");
        rig.manager.stop();
    }

    private static List<TractorViews.Link> links(Rig rig, ShipKey ship) {
        return rig.harness.tractors.emittersOf(ship).stream().flatMap(emitter -> emitter.link().stream()).toList();
    }

    /** The on-the-ground world with the Endeavour free to turn, the hangar service and the capture scenario. */
    private static final class Rig {
        final ScenarioHarness harness = TowOnTheGroundTest.onTheGround();
        final FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        final HangarService hangars;
        final ScenarioManager manager;

        Rig() {
            harness.world.integrateRotation(true);
            hangars = new HangarService(harness.systems, stage, harness.world.locator(), harness.world.proximity(),
                    () -> true, player -> true);
            harness.hangars = hangars;
            harness.tractors.useDocks(hangars);
            manager = new ScenarioManager(new ScenarioRegistry().register(new CaptureScenario(hangars)),
                    harness.systems, stage);
        }

        ScenarioRun start() {
            harness.step(null);
            manager.start("capture", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                    new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER)));
            return manager.active().orElseThrow();
        }
    }
}
