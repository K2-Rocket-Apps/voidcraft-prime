package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.power.ReactorStatus;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiConsumer;
import org.junit.jupiter.api.Test;

/**
 * Final review 2, finding 2 (2026-12-28): the engineer step now also waits for a capped core's heat to fall below its
 * warning line. In a running fight (the dogfight's raider is built, boarded and capped after the fight has begun) a
 * core kept hot must not fail the fight on the step's watchdog: the step waits {@link CombatSteps#HEAT_WAIT_TICKS} for
 * it, says so, and goes on.
 *
 * <p>Final review 3, should fix 1: a core whose cooling is destroyed does not sit hot; it runs to critical, scrams,
 * waits out its heat scrammed and restarts. That scram and restart are its heat's doing, and the wait keeps counting
 * through them. A core held down for another reason is not called hot.
 */
class CapReactorsHotCoreTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000241");
    /** Her cooling is cut below this heat and mended above {@link #MENDED}: always at warning (2,500) or over. */
    private static final int CUT = 3_000;
    private static final int MENDED = 3_500;

    @Test
    void aCoreKeptHotInARunningFightIsSaidAndLeftRatherThanFailingIt() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new DogfightScenario()), harness.systems, stage);
        harness.step(null);
        manager.start("dogfight", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER)));
        ScenarioRun run = manager.active().orElseThrow();

        harness.runUntil(manager, 8_000, () -> run.lifecycle().ended()
                || run.context().ships().stream().anyMatch(ship -> ship.name().equals("Raider")));
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), "the raider is built in the running fight: "
                + run.failure());
        ShipKey raider = run.context().ship("Raider").key();
        int[] hot = {0};
        boolean[] capping = {false};
        harness.runUntil(manager, 3_000, () -> {
            hot[0] += keepHot(harness, raider) ? 1 : 0;
            capping[0] |= at(run, "raider-cores");
            return run.lifecycle().ended() || capping[0] && !at(run, "raider-cores");
        });
        assertTrue(capping[0], "her engineer's step ran");

        String transcript = String.join("\n", stage.announcements());
        assertFalse(run.lifecycle().ended(), "the fight goes on: " + run.failure() + "\n" + transcript);
        assertTrue(hot[0] >= CombatSteps.HEAT_WAIT_TICKS, "her core was held hot for " + hot[0] + " ticks");
        assertTrue(transcript.contains("hot after " + CombatSteps.HEAT_WAIT_TICKS + " ticks; the fight goes on"),
                transcript);
        String beat = stage.announcements().stream().filter(line -> line.contains("still is hot")
                || line.contains("still are hot")).findFirst().orElseThrow();
        for (String said : new String[] {" ceiling=", " heat=", " cooling-damage="}) {
            assertTrue(beat.contains(said), "the beat names what it waited on (" + said + "): " + beat);
        }
        manager.stop();
    }

    @Test
    void aCoreWhoseCoolingIsDestroyedInARunningFightScramsAndIsSaidAndLeft() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = startDogfight(harness, stage);
        ScenarioRun run = manager.active().orElseThrow();
        ShipKey raider = raider(harness, manager, run);
        boolean[] scrammed = {false};
        long[] steps = fight(harness, manager, run, raider, 1_500, (status, core) -> {
            // Her cooling is destroyed, as a hit's usual result is: only passive removal is left.
            harness.reactors.injectCoolingDamage(harness.world.handleOf(raider), core.key(), 1_000);
            scrammed[0] |= status.state().mode() == ReactorMode.SCRAMMED;
        });

        String transcript = String.join("\n", stage.announcements());
        assertTrue(scrammed[0], "her core scrammed from its heat, the case this checks: " + transcript);
        assertFalse(run.lifecycle().ended(), "the fight goes on: " + run.failure() + "\n" + transcript);
        assertTrue(steps[1] >= 0, "the engineer's step ended: " + transcript);
        assertTrue(steps[1] - steps[0] < 600, "well inside its 1,200-tick watchdog: " + (steps[1] - steps[0]));
        assertTrue(transcript.contains("still is hot after " + CombatSteps.HEAT_WAIT_TICKS + " ticks")
                || transcript.contains("still are hot after " + CombatSteps.HEAT_WAIT_TICKS + " ticks"), transcript);
        String beat = stage.announcements().stream().filter(line -> line.contains(" hot after ")).findFirst()
                .orElseThrow();
        assertTrue(beat.contains(" hot or down from its heat after ") || !beat.contains(" NOMINAL "),
                "a core it calls hot is at its warning heat or over: " + beat);
        manager.stop();
    }

    @Test
    void aCoreHeldDownForAnotherReasonInARunningFightIsNotCalledHot() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = startDogfight(harness, stage);
        ScenarioRun run = manager.active().orElseThrow();
        ShipKey raider = raider(harness, manager, run);
        long[] first = {-1};
        ThermalAlarmLevel[] worst = {ThermalAlarmLevel.NOMINAL};
        long[] steps = fight(harness, manager, run, raider, 1_100, (status, core) -> {
            if (status.alarmLevel().compareTo(worst[0]) > 0) {
                worst[0] = status.alarmLevel();
            }
            // Held down longer than the heat wait by something other than its heat, while it is cool.
            first[0] = first[0] < 0 ? run.elapsedTicks() : first[0];
            if (run.elapsedTicks() - first[0] < 400 && status.state().mode() != ReactorMode.SCRAMMED) {
                harness.reactors.scram(harness.world.handleOf(raider), core.key());
            }
        });

        String transcript = String.join("\n", stage.announcements());
        assertEquals(ThermalAlarmLevel.NOMINAL, worst[0], "her core was never hot, the case this checks");
        assertFalse(run.lifecycle().ended(), "the fight goes on: " + run.failure() + "\n" + transcript);
        assertTrue(steps[1] >= 0, "the engineer's step ended: " + transcript);
        assertFalse(transcript.contains(" hot after "), "a core held down while cool is not called hot: " + transcript);
        assertTrue(transcript.contains("Raider: engineer set "), "it ended as capped: " + transcript);
        manager.stop();
    }

    @Test
    void onlyItsHeatAndWhatItsHeatCausedKeepACoreInTheHeatWait() {
        for (ReactorMode mode : ReactorMode.values()) {
            assertTrue(CombatSteps.heldByHeat(mode, ThermalAlarmLevel.WARNING, false), mode + " at warning heat");
            assertTrue(CombatSteps.heldByHeat(mode, ThermalAlarmLevel.CRITICAL, false), mode + " at critical heat");
        }
        assertTrue(CombatSteps.heldByHeat(ReactorMode.SCRAMMED, ThermalAlarmLevel.NOMINAL, true),
                "scrammed by its heat, now cooled below warning");
        assertTrue(CombatSteps.heldByHeat(ReactorMode.RESTARTING, ThermalAlarmLevel.NOMINAL, true),
                "restarting after the scram its heat caused");
        assertFalse(CombatSteps.heldByHeat(ReactorMode.SCRAMMED, ThermalAlarmLevel.NOMINAL, false),
                "scrammed cool, for another reason");
        assertFalse(CombatSteps.heldByHeat(ReactorMode.SHUTDOWN, ThermalAlarmLevel.NOMINAL, true),
                "heat does not shut a core down: its crew did");
        assertFalse(CombatSteps.heldByHeat(ReactorMode.RUNNING, ThermalAlarmLevel.NOMINAL, true),
                "running and cool: its heat no longer holds it");
    }

    private static ScenarioManager startDogfight(ScenarioHarness harness, FakeScenarioStage stage) {
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new DogfightScenario()), harness.systems, stage);
        harness.step(null);
        manager.start("dogfight", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER)));
        return manager;
    }

    /** @return the raider, once the running fight has built her */
    private static ShipKey raider(ScenarioHarness harness, ScenarioManager manager, ScenarioRun run) {
        harness.runUntil(manager, 8_000, () -> run.lifecycle().ended()
                || run.context().ships().stream().anyMatch(ship -> ship.name().equals("Raider")));
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), "the raider is built in the running fight: "
                + run.failure());
        return run.context().ship("Raider").key();
    }

    /**
     * Runs the fight through her engineer's cap step, doing something to each of her standard cores every tick.
     *
     * @return the elapsed ticks at which the step began and ended; the end is -1 when it did not
     */
    private static long[] fight(ScenarioHarness harness, ScenarioManager manager, ScenarioRun run, ShipKey raider,
            int ticks, BiConsumer<ReactorStatus, ComponentRecord> each) {
        long[] steps = {-1, -1};
        harness.runUntil(manager, ticks, () -> {
            ScenarioReadouts read = new ScenarioReadouts(harness.systems);
            for (ComponentRecord core : read.generators(raider)) {
                ReactorStatus status = read.reactors(raider).get(PowerNodeId.ofComponent(core.key()));
                if (core.grade() == ComponentGrade.STANDARD && status != null) {
                    each.accept(status, core);
                }
            }
            if (steps[0] < 0 && at(run, "raider-cores")) {
                steps[0] = run.elapsedTicks();
            }
            if (steps[0] >= 0 && steps[1] < 0 && !at(run, "raider-cores")) {
                steps[1] = run.elapsedTicks();
            }
            return run.lifecycle().ended() || steps[1] >= 0;
        });
        return steps;
    }

    private static boolean at(ScenarioRun run, String label) {
        return run.currentStep().map(step -> step.label().equals(label)).orElse(false);
    }

    /** @return whether a standard core of hers is at warning heat or over this tick */
    private static boolean keepHot(ScenarioHarness harness, ShipKey raider) {
        ScenarioReadouts read = new ScenarioReadouts(harness.systems);
        boolean hot = false;
        for (ComponentRecord core : read.generators(raider)) {
            ReactorStatus status = read.reactors(raider).get(PowerNodeId.ofComponent(core.key()));
            if (core.grade() != ComponentGrade.STANDARD || status == null) {
                continue;
            }
            int heat = status.state().heat();
            hot |= heat >= status.profile().warningHeat();
            int permille = heat < CUT ? 1_000 : heat > MENDED ? 0 : status.state().coolingDamagePermille();
            harness.reactors.injectCoolingDamage(harness.world.handleOf(raider), core.key(), permille);
        }
        return hot;
    }
}
