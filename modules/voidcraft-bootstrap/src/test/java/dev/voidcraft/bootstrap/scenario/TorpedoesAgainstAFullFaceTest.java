package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.helm.DimensionGravity;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * How many of the Warden's torpedoes the scenarios' raider takes before she is dark, with no beam knocking her face
 * down first (the owner's 31 December rule: a torpedo that breaks a face with energy left over sends the rest to the
 * hull, ADR-0108 Amendment 2).
 *
 * <p>The raider is the dogfight's and the ambush's ({@link DogfightScenario#raider}); the shooter is the ambush's
 * Warden ({@link ScenarioHulls#patrolWarship}). The raider fires nothing. Each count is printed as
 * {@code TORPEDOES-TO-DISABLE}. Measured on 2026-12-31 before the rule change: seven torpedoes at the tube's rate at both
 * bearings (the second, fourth and sixth each broke her face and spent what was left at its skin), and none of four
 * torpedoes each at a full face broke it (her port face holds 3,000 against a torpedo's 2,000). After it: four at a
 * bearing of 0 degrees and five at 28, because every torpedo that breaks her face now sends what is left to her hull;
 * a full face still stops a lone torpedo.
 */
class TorpedoesAgainstAFullFaceTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000f0ce");
    /** The most torpedoes fired before the test calls her unbreakable by torpedoes alone. */
    static final int MAX_TORPEDOES = 12;
    private static final Pattern TORPEDO = Pattern.compile("(?m)^\\[TORPEDOES] torpedo (\\d+) ");

    /**
     * Torpedoes alone, each launched as soon as the Warden's tube is ready, at a raider whose faces start full: the
     * first drains her face, the second meets what is left of it. A torpedo that breaks the face reaches her hull, so
     * she falls to fewer than the seven she took before the rule, and still to no fewer than three.
     */
    @ParameterizedTest(name = "at the tube's rate, raider on a bearing of {0} degrees")
    @CsvSource({"0.0", "28.0"})
    void torpedoesAtTheTubesRate(double bearing) {
        Measured measured = measure(bearing, false, MAX_TORPEDOES);
        assertEquals(ScenarioLifecycle.COMPLETED, measured.run.lifecycle(), measured.run.failure() + "\n"
                + measured.transcript);
        assertTrue(measured.torpedoes >= 3, "a raider on a full face fell to " + measured.torpedoes + " torpedo\n"
                + measured.transcript);
        assertTrue(measured.torpedoes < 7, "she took " + measured.torpedoes + " torpedoes, as many as when a torpedo"
                + " that broke her face spent what was left at its skin\n" + measured.transcript);
        assertTrue(Pattern.compile("COLLAPSED[^\n]*; through to the hull").matcher(measured.transcript).find(),
                "a torpedo that broke her face reached her hull\n" + measured.transcript);
        measured.manager.stop();
    }

    /**
     * Every torpedo at a full face: her port face holds 3,000 against a torpedo's 2,000, so none breaks it and none
     * sends anything to her hull, before the rule change and after it.
     */
    @ParameterizedTest(name = "each at a full face, raider on a bearing of {0} degrees")
    @CsvSource({"0.0", "28.0"})
    void aFullFaceStopsEveryLoneTorpedo(double bearing) {
        Measured measured = measure(bearing, true, 4);
        assertEquals(ScenarioLifecycle.FAILED, measured.run.lifecycle(), measured.transcript);
        assertTrue(measured.run.failure().contains("still lit after 4 torpedoes"), measured.run.failure());
        assertTrue(measured.transcript.contains("no hull damage committed"), measured.transcript);
        assertTrue(!measured.transcript.contains("through to the hull"), measured.transcript);
        measured.manager.stop();
    }

    private record Measured(ScenarioManager manager, ScenarioRun run, String transcript, long torpedoes) {
    }

    private static Measured measure(double bearing, boolean waitForAFullFace, int most) {
        ScenarioHarness harness = new ScenarioHarness();
        harness.physicsStepsPerTick = AmbushScenarioIntegrationTest.LIVE_PHYSICS_STEPS;
        harness.blockMass = ScenarioHarness.VS_MASSES;
        AmbushScenarioIntegrationTest.Fight.space(harness);
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        WorldPoint feet = new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5);
        stage.enter(PLAYER, DimensionGravity.SPACE);
        stage.walk(PLAYER, feet);
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new TorpedoesOnly(bearing, waitForAFullFace, most)), harness.systems,
                stage);
        harness.step(null);
        manager.start("torpedoes-only", new ScenarioStartRequest(DimensionGravity.SPACE, feet, 0f,
                Optional.of(PLAYER)));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 40_000, () -> run.lifecycle().ended());
        String transcript = String.join("\n", stage.announcements());
        long torpedoes = TORPEDO.matcher(transcript).results().count();
        System.out.println("== torpedoes at a raider on a bearing of " + bearing + ", full face each "
                + waitForAFullFace + "\n" + transcript);
        System.out.println("TORPEDOES-TO-DISABLE bearing=" + bearing + " fullFaceEach=" + waitForAFullFace
                + " torpedoes=" + torpedoes + " outcome=" + run.lifecycle() + " " + run.outcome() + " "
                + run.failure());
        return new Measured(manager, run, transcript, torpedoes);
    }

    /** The Warden's torpedoes alone at one raider, each at a full face, until the raider is dark. */
    static final class TorpedoesOnly implements ScenarioDefinition {

        private final double bearing;
        private final boolean waitForAFullFace;
        private final int most;

        TorpedoesOnly(double bearing, boolean waitForAFullFace, int most) {
            this.bearing = bearing;
            this.waitForAFullFace = waitForAFullFace;
            this.most = most;
        }

        @Override
        public String id() {
            return "torpedoes-only";
        }

        @Override
        public String title() {
            return "TORPEDOES";
        }

        @Override
        public String summary() {
            return "the Warden's torpedoes alone against a raider's full face";
        }

        @Override
        public ArenaPlan arena() {
            return new AmbushScenario().arena();
        }

        @Override
        public ScenarioStartRequest settle(ScenarioStartRequest request) {
            return new AmbushScenario().settle(request);
        }

        @Override
        public List<ScenarioStep> script(ScenarioRun run) {
            CrewedShip warden = new CrewedShip(AmbushScenario.WARDEN);
            CrewedShip raider = new CrewedShip(AmbushScenario.RAIDER_B);
            run.monitor(CombatSteps.narrator(raider, true));
            List<ScenarioStep> steps = new ArrayList<>();
            steps.add(ScenarioBuild.survey());
            steps.addAll(DogfightScenario.warship(ScenarioLifecycle.SETUP, AmbushScenario.WARDEN,
                    r -> r.context().requireSite().cell(0, 1, 0), 10, ScenarioHulls::patrolWarship));
            steps.addAll(DogfightScenario.raider(ScenarioLifecycle.SETUP, AmbushScenario.RAIDER_B,
                    AmbushScenario.WARDEN, bearing));
            steps.add(CombatSteps.board(ScenarioLifecycle.SETUP, "warden-board", warden,
                    EnumSet.allOf(CombatSteps.Station.class)));
            steps.add(CombatSteps.board(ScenarioLifecycle.SETUP, "raider-board", raider,
                    EnumSet.of(CombatSteps.Station.TACTICAL, CombatSteps.Station.ENGINEERING)));
            steps.add(CombatSteps.capReactors(ScenarioLifecycle.SETUP, "raider-cores", raider,
                    DogfightScenario.CORE_CAP_WATTS));
            steps.add(CombatSteps.capReactors(ScenarioLifecycle.SETUP, "warden-cores", warden,
                    DogfightScenario.CORE_CAP_WATTS));
            steps.add(CombatSteps.claims(ScenarioLifecycle.SETUP, "claims", List.of(warden), List.of(raider)));
            steps.add(CombatSteps.awaitContact("warden-sees", warden, raider, ScanTier.BETTER));
            steps.add(CombatSteps.designate("warden-designate", warden, raider));
            steps.add(CombatSteps.awaitLock("warden-lock", warden, raider));
            int[] fired = {0};
            steps.add(ScenarioStep.of(ScenarioLifecycle.RUNNING, "full-face", "every face of hers up and full", 2_400,
                    r -> { },
                    r -> {
                        if (!waitForAFullFace) {
                            return next(r, fired);
                        }
                        Optional<ShieldBankSnapshot> bank = new ScenarioReadouts(r.context().systems())
                                .shields(raider.ship(r.context()).key());
                        if (bank.isEmpty()) {
                            return StepOutcome.fail("her bank is unreadable");
                        }
                        for (ShieldRegionState face : bank.orElseThrow().regions().values()) {
                            if (face.enabled() && !face.emitters().isEmpty()
                                    && (face.collapsed() || face.charge() < face.capacity() - 1.0e-6)) {
                                return StepOutcome.CONTINUE;
                            }
                        }
                        return next(r, fired);
                    },
                    r -> "her faces did not all come back full"));
            steps.add(CombatSteps.launch("torpedo", warden, raider));
            steps.add(ScenarioStep.of(ScenarioLifecycle.RUNNING, "assess", "her power to settle", 200,
                    r -> { },
                    r -> {
                        if (CombatSteps.dark(r.context(), raider)) {
                            return StepOutcome.DONE;
                        }
                        return r.stepElapsedTicks() < 40 ? StepOutcome.CONTINUE : StepOutcome.goTo("full-face");
                    },
                    r -> ""));
            return steps;
        }

        private StepOutcome next(ScenarioRun r, int[] fired) {
            fired[0]++;
            if (fired[0] > most) {
                return StepOutcome.fail("still lit after " + most + " torpedoes");
            }
            r.beat("torpedo " + fired[0] + (waitForAFullFace ? " at a full face" : " as the tube is ready"));
            return StepOutcome.DONE;
        }
    }
}
