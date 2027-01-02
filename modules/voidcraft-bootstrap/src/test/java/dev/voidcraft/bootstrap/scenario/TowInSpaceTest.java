package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.helm.DimensionGravity;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * {@code /voidcraftdev scenario tow} in {@code voidcraft:space}, the way the windowless runs of 30 and 31 December
 * fought it: every hull weighed and turned by her own blocks, nothing under her, no gravity and nothing that slows
 * her but her own thrusters.
 *
 * <p>Live, the Corvette's yank on the forward beam left the Tug pitching, slowly and for ever: All Stop asks a
 * hovering hull to level and stop turning, and every thruster the Tug had pushed fore or aft along her deck, so
 * nothing aboard her could turn her about her pitch or roll axes. With her stern pitched off the Drone's line her
 * stern beam then answered {@code NO_HULL_ON_LINE} at {@code tow-hold}. {@link TractorScenarioIntegrationTest} never
 * turns a hull, so it never saw it.
 */
class TowInSpaceTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-0000000005ad");

    @Test
    @DisplayName("in space the tow is fought to COMPLETED: the Tug is steadied after the yank and her stern beam"
            + " finds the Drone")
    void theTowCompletesInSpace() {
        ScenarioHarness harness = inSpace();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(new ScenarioRegistry().register(new TowScenario()),
                harness.systems, stage);
        harness.step(null);
        manager.start("tow", new ScenarioStartRequest(DimensionGravity.SPACE,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER)));
        ScenarioRun run = manager.active().orElseThrow();
        StringBuilder trace = new StringBuilder();
        int[] tick = {0};
        harness.runUntil(manager, 20_000, () -> {
            if (tick[0]++ % 40 == 0) {
                run.context().ships().stream().filter(ship -> ship.name().equals(TowScenario.TUG)).findFirst()
                        .ifPresent(tug -> trace.append(run.currentStep().map(ScenarioStep::label).orElse("-"))
                                .append(' ').append(harness.world.frameOf(tug.key()).worldAnchor()).append(' ')
                                .append(new dev.voidcraft.diagnostics.propulsion.PropulsionInspector(harness.propulsion)
                                        .inspect(tug.key()).map(i -> i.outcome() + " " + i.achieved()).orElse(""))
                                .append('\n'));
            }
            return run.lifecycle().ended();
        });

        String transcript = String.join("\n", stage.announcements()) + "\n" + poses(harness, run) + trace;
        System.out.println(transcript);
        assertEquals(ScenarioLifecycle.COMPLETED, run.lifecycle(), run.failure() + "\n" + transcript);
        DogfightScenarioIntegrationTest.assertBeats(stage, "forward beam BROKE OVERSTRAINED",
                "stern beam LATCHED Drone", "reeled in to the standoff", "Drone followed under tow",
                "stern beam LET GO PUSHED_CLEAR");
        manager.stop();
    }

    @Test
    @DisplayName("in space the forward beam holds the running Corvette about six seconds before she tears off, long"
            + " enough to watch")
    void theForwardBeamHoldsTheCorvetteAboutSixSeconds() {
        ScenarioHarness harness = inSpace();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(new ScenarioRegistry().register(new TowScenario()),
                harness.systems, stage);
        harness.step(null);
        manager.start("tow", new ScenarioStartRequest(DimensionGravity.SPACE,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER)));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 12_000, () -> run.lifecycle().ended() || atStep(run, "corvette-runs"));
        long ran = harness.systems.now().tick();
        harness.runUntil(manager, 2_000, () -> run.lifecycle().ended()
                || stage.announcements().stream().anyMatch(line -> line.contains("forward beam BROKE")));
        double held = (harness.systems.now().tick() - ran) / 20.0;
        String transcript = String.join("\n", stage.announcements());
        DogfightScenarioIntegrationTest.assertBeats(stage, "forward beam BROKE OVERSTRAINED");
        assertTrue(held >= 5.0 && held <= 8.0, "the forward beam held her " + held + " s\n" + transcript);
        manager.stop();
    }

    /**
     * The three films in space, the tow line among them. Live on 31 December the tow line failed there (CANT_HOLD at
     * surge): her main engine, on her deck, pushed 0.6 m above her centre of mass, down in her plate, and turned her
     * over at about 1 rad/s^2 while she ran free between the two catches; her first beam had latched on her Helm
     * console, 1.6 m above it. The films' space Corvette is balanced onto her engine's line and carries thrusters on
     * every axis.
     */
    @ParameterizedTest(name = "{0}")
    @EnumSource(TractorFilmScenario.Film.class)
    @DisplayName("each film runs to its end in space too")
    void eachFilmCompletesInSpace(TractorFilmScenario.Film film) {
        ScenarioHarness harness = inSpace();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(new ScenarioRegistry().register(new TractorFilmScenario(film)),
                harness.systems, stage);
        harness.step(null);
        manager.start(film.id(), new ScenarioStartRequest(DimensionGravity.SPACE,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER)));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 20_000, () -> run.lifecycle().ended());
        String transcript = String.join("\n", stage.announcements()) + "\n" + poses(harness, run);
        assertEquals(ScenarioLifecycle.COMPLETED, run.lifecycle(), run.failure() + "\n" + transcript);
        manager.stop();
    }

    @Test
    @DisplayName("the tow line in space, weighed as the engine weighs her: neither hull turns more than 25 degrees off"
            + " level, and both end level and still")
    void theTowLineHoldsSteadyInSpace() {
        // Before the films' space Corvette was balanced, this run turned her over (her ahead vector reached
        // (0, -1.00, -0.10)) and pitched the Tug to vertical.
        TractorFilmScenario.Film film = TractorFilmScenario.Film.TOWLINE;
        ScenarioHarness harness = inSpace();
        harness.blockMass = ScenarioHarness.VS_MASSES;
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(new ScenarioRegistry().register(new TractorFilmScenario(film)),
                harness.systems, stage);
        harness.step(null);
        manager.start(film.id(), new ScenarioStartRequest(DimensionGravity.SPACE,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER)));
        ScenarioRun run = manager.active().orElseThrow();
        java.util.Map<String, Double> worst = new java.util.TreeMap<>();
        harness.runUntil(manager, 20_000, () -> {
            for (ScenarioShip ship : run.context().ships()) {
                var ahead = harness.world.frameOf(ship.key()).rotation()
                        .rotate(new dev.voidcraft.model.space.ModelVector(0, 0, 1));
                worst.merge(ship.name(), Math.toDegrees(Math.asin(Math.min(1.0, Math.abs(ahead.y())))), Math::max);
            }
            return run.lifecycle().ended();
        });
        String transcript = String.join("\n", stage.announcements()) + "\n" + poses(harness, run) + worst;
        assertEquals(ScenarioLifecycle.COMPLETED, run.lifecycle(), run.failure() + "\n" + transcript);
        DogfightScenarioIntegrationTest.assertBeats(stage, "E1 SNAPPED OVERSTRAINED",
                "E1 and E2 latch on one tick and HOLD Corvette together", "2 beams WARM");
        worst.forEach((name, degrees) -> assertTrue(degrees <= 25.0,
                name + " turned " + degrees + " degrees off level\n" + transcript));
        manager.stop();
    }

    @Test
    @DisplayName("bringing her in, in space, weighed as the engine weighs them: the Tug's carry burn never runs her bow"
            + " into the Drone her beam holds ahead")
    void theCarryKeepsTheDroneOffHerBow() {
        // Live in space the carry's full-throttle burn (about 15 m/s^2) closed on the 167 t Drone faster than the bow
        // beam could push her away, and rammed her at 12 to 14 m/s in every run (31 December); at 18:04 the ram cut
        // the Tug's bow conduit row and she could not stop. In process at full throttle the hulls overlapped by 4 m.
        TractorFilmScenario.Film film = TractorFilmScenario.Film.BRINGIN;
        ScenarioHarness harness = inSpace();
        harness.blockMass = ScenarioHarness.VS_MASSES;
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(new ScenarioRegistry().register(new TractorFilmScenario(film)),
                harness.systems, stage);
        harness.step(null);
        manager.start(film.id(), new ScenarioStartRequest(DimensionGravity.SPACE,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER)));
        ScenarioRun run = manager.active().orElseThrow();
        double bow = TractorFilmScenario.filmTug(true).blocks().keySet().stream()
                .mapToInt(dev.voidcraft.model.space.BlockCell::z).max().orElseThrow() + 1.0;
        double stern = TowScenario.drone().blocks().keySet().stream()
                .mapToInt(dev.voidcraft.model.space.BlockCell::z).min().orElseThrow();
        double touching = bow - stern;
        double[] closest = {Double.MAX_VALUE};
        harness.runUntil(manager, 20_000, () -> {
            if (atStep(run, "carry") && run.context().ships().size() >= 2) {
                double tug = harness.world.frameOf(run.context().ships().get(0).key()).worldAnchor().z();
                double drone = harness.world.frameOf(run.context().ships().get(1).key()).worldAnchor().z();
                closest[0] = Math.min(closest[0], drone - tug);
            }
            return run.lifecycle().ended();
        });
        String transcript = String.join("\n", stage.announcements()) + "\n" + poses(harness, run);
        assertEquals(ScenarioLifecycle.COMPLETED, run.lifecycle(), run.failure() + "\n" + transcript);
        assertTrue(closest[0] >= touching + 1.0, "the Drone came within " + closest[0] + " m of the Tug's anchor; her"
                + " bow touches at " + touching + " m\n" + transcript);
        manager.stop();
    }

    @Test
    @DisplayName("bringing her in, in space: a Tug left pitching and rolling as her pilot presses ALL STOP still comes"
            + " to rest, and the film runs to its end")
    void theFilmTugStopsTurningInSpace() {
        // Live on 31 December (bringin-space) the film's Tug never came to rest after the carry's ALL STOP: 3.07 m/s
        // and 265.8 m after 1300 ticks. The film's Tug had only the plain Tug's fore-and-aft thrusters, which cannot
        // make a couple about her pitch or roll; the tow scenario's space Tug can.
        TractorFilmScenario.Film film = TractorFilmScenario.Film.BRINGIN;
        ScenarioHarness harness = inSpace();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(new ScenarioRegistry().register(new TractorFilmScenario(film)),
                harness.systems, stage);
        harness.step(null);
        manager.start(film.id(), new ScenarioStartRequest(DimensionGravity.SPACE,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER)));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 20_000, () -> run.lifecycle().ended()
                || stage.announcements().stream().anyMatch(line -> line.contains("pilot presses ALL STOP")));
        assertTrue(!run.lifecycle().ended(), run.failure() + "\n" + String.join("\n", stage.announcements()));
        ScenarioShip tug = run.context().ships().stream().filter(ship -> ship.name().equals("Tug")).findFirst()
                .orElseThrow();
        var linear = harness.world.state().kinematicsOf(harness.world.handleOf(tug.key())).orElseThrow()
                .linearVelocityMetresPerSecond();
        harness.world.setVelocities(tug.key(), linear, new dev.voidcraft.model.space.WorldVector(0.03, 0.0, 0.03));
        harness.runUntil(manager, 20_000, () -> run.lifecycle().ended());
        String transcript = String.join("\n", stage.announcements()) + "\n" + poses(harness, run);
        assertEquals(ScenarioLifecycle.COMPLETED, run.lifecycle(), run.failure() + "\n" + transcript);
        manager.stop();
    }

    /** Each hull's attitude as the run ended: a Tug left pitched or rolled points her stern beam off the Drone. */
    private static String poses(ScenarioHarness harness, ScenarioRun run) {
        StringBuilder out = new StringBuilder();
        for (ScenarioShip ship : run.context().ships()) {
            var frame = harness.world.frameOf(ship.key());
            var up = frame.rotation().rotate(new dev.voidcraft.model.space.ModelVector(0, 1, 0));
            var ahead = frame.rotation().rotate(new dev.voidcraft.model.space.ModelVector(0, 0, 1));
            out.append(String.format(java.util.Locale.ROOT, "%s at %s ahead=(%.3f, %.3f, %.3f) up=(%.3f, %.3f, %.3f)%n",
                    ship.name(), frame.worldAnchor(), ahead.x(), ahead.y(), ahead.z(), up.x(), up.y(), up.z()));
            new dev.voidcraft.diagnostics.propulsion.PropulsionInspector(harness.propulsion).inspect(ship.key())
                    .ifPresent(inspection -> out.append("  ").append(inspection.outcome()).append(" feasible=")
                            .append(inspection.feasibleCount()).append(" excluded=").append(inspection.excludedCount())
                            .append(" requested=").append(inspection.requested()).append(" achieved=")
                            .append(inspection.achieved()).append(" ").append(inspection.exclusionLines())
                            .append('\n'));
        }
        return out.toString();
    }

    private static boolean atStep(ScenarioRun run, String label) {
        return run.currentStep().map(step -> step.label().equals(label)).orElse(false);
    }

    /** Space as the engine flies it: weighed and turned by blocks, rotation integrated, no ground, no gravity. */
    static ScenarioHarness inSpace() {
        ScenarioHarness harness = new ScenarioHarness();
        harness.blockInertia = true;
        harness.blockMass = ScenarioHarness.ENGINE_MASSES;
        harness.physicsStepsPerTick = 3;
        harness.world.linearDamping(0.0);
        harness.world.integrateRotation(true);
        harness.world.gravity(DimensionGravity.metresPerSecondSquared(DimensionGravity.SPACE));
        return harness;
    }
}
