package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.helm.DimensionGravity;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * {@link CombatSteps#bearOn}: the pilot turns her with her own Helm until her fixed mount bears, and when she cannot
 * the step says why in words rather than waiting. Each case lays the Warden and Raider B as the ambush does, in
 * {@code voidcraft:space}, changes one thing, and turns her.
 */
class BearOnIntegrationTest {

    /** What the pilot's first press says: how far off she is, and how fast she is coming round, unsigned. */
    private static final Pattern FIRST_PRESS = Pattern.compile("Warden: pilot presses YAW (LEFT|RIGHT) to bring the"
            + " spinal mount onto Raider B \\(-?\\d+\\.\\d degrees off, (closing|opening) at \\d+\\.\\d degrees a"
            + " second\\)");

    /** The case with nothing changed: she comes round onto B and stops there. */
    @Test
    void inSpaceSheComesRoundOntoHerTarget() {
        Turn turn = Turn.run((harness, run, warden, raider) -> { }, CombatSteps.BEAR_TIMEOUT_TICKS);
        assertEquals(ScenarioLifecycle.COMPLETED, turn.ended, turn.failure + "\n" + turn.said());
        assertTrue(turn.said().contains("Warden: spinal mount bears on Raider B"), turn.said());
        assertTrue(FIRST_PRESS.matcher(turn.said()).find(), turn.said());
    }

    /**
     * On a pad under gravity, as the overworld's pads are: the fake grounds her as the engine's contact does (her
     * weight borne, her attitude held), so her thrusters' torque turns her not at all, and the step says so after
     * {@value CombatSteps#TURN_STALL_TICKS} ticks with her thrusters and her drift.
     */
    @Test
    void onAPadUnderGravitySheCannotTurnAndSaysSo() {
        Turn turn = Turn.run((harness, run, warden, raider) -> harness.world.restOnGround(
                TowOnTheGroundTest.STONE_ON_PACKED_ICE, TowOnTheGroundTest.GRAVITY), CombatSteps.BEAR_TIMEOUT_TICKS);
        turn.failedWith("Warden cannot bring her spinal mount to bear on Raider B: she came no nearer the line for"
                + " 10 s, ");
        turn.failedWith("4 main engines and 4 manoeuvring thrusters left, 0 starved of power; she drifts at 0.0 m/s");
        assertTrue(turn.endedAt - turn.turnBegan < CombatSteps.BEAR_TIMEOUT_TICKS,
                "it said so before the step's limit: " + turn.failure);
    }

    @Test
    void aMountThatIsGoneIsSaid() {
        Turn turn = Turn.run((harness, run, warden, raider) -> {
            ScenarioContext ctx = run.context();
            ScenarioShip ship = warden.ship(ctx);
            ComponentRecord mount = new ScenarioReadouts(ctx.systems()).component(ship.key(),
                    warden.weapon(ctx).orElseThrow()).orElseThrow();
            harness.world.authorBlockChange(ship.key(), new BlockMutation.RemoveBlock(mount.placement().cell()));
        }, CombatSteps.BEAR_TIMEOUT_TICKS);
        turn.failedWith("Warden cannot bring her spinal mount to bear on Raider B: her spinal mount is destroyed");
    }

    /** A press the station pipeline refuses (her pilot's lease is gone) is said with the drain's own answer. */
    @Test
    void aPressThePipelineRefusesIsSaid() {
        Turn turn = Turn.run((harness, run, warden, raider) -> run.context().systems().gateway()
                .release(warden.pilot().session(), run.context().systems().now()), CombatSteps.BEAR_TIMEOUT_TICKS);
        turn.failedWith("Warden cannot bring her spinal mount to bear on Raider B: her pilot's YAW ");
        turn.failedWith(" press was REJECTED");
    }

    /** Turning, but not round by the step's limit: how far off she still is. */
    @Test
    void theStepsLimitSaysHowFarOffSheStillIs() {
        Turn turn = Turn.run((harness, run, warden, raider) -> { }, 60);
        turn.failedWith("Warden cannot bring her spinal mount to bear on Raider B: still ");
        turn.failedWith(" degrees off after 3 s; 4 main engines and 4 manoeuvring thrusters left");
    }

    /** A target whose frame cannot be read, all the step's time, says whose. */
    @Test
    void aTargetThatCannotBeReadIsSaid() {
        Turn turn = Turn.run((harness, run, warden, raider) -> harness.world.suspend(raider.ship(run.context()).key()),
                100);
        turn.failedWith("Warden cannot bring her spinal mount to bear on Raider B: Raider B's frame could not be read"
                + " after 5 s");
    }

    /**
     * Her yaw keys turn her about her up, so a target well above or below the plane her mount turns in can never be
     * brought onto it: the step refuses it at once, in words, rather than turning her round and round.
     */
    @Test
    void aTargetNearlyStraightAboveIsRefused() {
        Turn turn = Turn.run((harness, run, warden, raider) -> put(harness, run, warden, raider, 30.0, 150.0),
                CombatSteps.BEAR_TIMEOUT_TICKS);
        turn.failedWith("Warden cannot bring her spinal mount to bear on Raider B: Raider B is 78.7 degrees above the"
                + " plane her spinal mount turns in, and her yaw keys turn her only about her own up");
        assertTrue(turn.endedAt - turn.turnBegan < 10, "refused at once: " + turn.failure);
    }

    /** Borne, but past the mount's reach: the step says how far, and how fast she drifts. */
    @Test
    void aTargetPastTheMountsReachIsSaid() {
        Turn turn = Turn.run((harness, run, warden, raider) -> put(harness, run, warden, raider, 300.0, 0.0),
                CombatSteps.BEAR_TIMEOUT_TICKS);
        turn.failedWith("Warden cannot bring her spinal mount to bear on Raider B: Raider B is 300 m from her spinal"
                + " mount, past its 256 m reach; she drifts at 0.0 m/s");
    }

    /** Puts Raider B on the Warden's mount's line, {@code ahead} metres out and {@code up} metres above it. */
    private static void put(ScenarioHarness harness, ScenarioRun run, CrewedShip warden, CrewedShip raider,
            double ahead, double up) {
        ScenarioContext ctx = run.context();
        ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
        ScenarioShip ship = warden.ship(ctx);
        ComponentRecord mount = read.component(ship.key(), warden.weapon(ctx).orElseThrow()).orElseThrow();
        ShipFrame frame = read.frame(ship).orElseThrow();
        WorldPoint muzzle = frame.toWorld(mount.placement().cell().centreInModel());
        WorldVector facing = frame.toWorld(mount.placement().forward());
        ScenarioShip target = raider.ship(ctx);
        ShipFrame was = read.frame(target).orElseThrow();
        harness.world.reposition(target.key(), new WorldPoint(muzzle.x() + facing.x() * ahead,
                muzzle.y() + up, muzzle.z() + facing.z() * ahead), was.rotation());
    }

    /** What a case changes, on the tick before she starts to turn. */
    @FunctionalInterface
    interface Rig {
        void apply(ScenarioHarness harness, ScenarioRun run, CrewedShip warden, CrewedShip raider);
    }

    /** One turn, from the command to its end. */
    record Turn(FakeScenarioStage stage, ScenarioLifecycle ended, String failure, long endedAt, long turnBegan) {

        static Turn run(Rig rig, int timeoutTicks) {
            ScenarioHarness harness = new ScenarioHarness();
            AmbushScenarioIntegrationTest.Fight.space(harness);
            FakeScenarioStage stage = new FakeScenarioStage(harness.world);
            long[] began = {-1L};
            ScenarioDefinition turning = new ScenarioDefinition() {
                @Override
                public String id() {
                    return "bear-on";
                }

                @Override
                public String title() {
                    return "AMBUSH";
                }

                @Override
                public String summary() {
                    return "the Warden turns onto Raider B";
                }

                @Override
                public ArenaPlan arena() {
                    return new AmbushScenario().arena();
                }

                @Override
                public List<ScenarioStep> script(ScenarioRun run) {
                    CrewedShip warden = new CrewedShip(AmbushScenario.WARDEN);
                    CrewedShip raider = new CrewedShip(AmbushScenario.RAIDER_B);
                    List<ScenarioStep> steps = new ArrayList<>();
                    steps.add(ScenarioBuild.survey());
                    steps.addAll(DogfightScenario.warship(ScenarioLifecycle.SETUP, AmbushScenario.WARDEN,
                            r -> r.context().requireSite().cell(0, 1, 0), 10));
                    steps.addAll(DogfightScenario.raider(ScenarioLifecycle.SETUP, AmbushScenario.RAIDER_B,
                            AmbushScenario.WARDEN, AmbushScenario.RAIDER_B_BEARING));
                    steps.add(CombatSteps.board(ScenarioLifecycle.SETUP, "warden-board", warden,
                            EnumSet.of(CombatSteps.Station.HELM, CombatSteps.Station.TACTICAL)));
                    steps.add(ScenarioStep.act(ScenarioLifecycle.RUNNING, "rig", "change one thing", r -> {
                        rig.apply(harness, r, warden, raider);
                        began[0] = r.elapsedTicks();
                    }));
                    steps.add(CombatSteps.bearOn("bear", warden, raider, r -> { }, timeoutTicks));
                    return steps;
                }
            };
            ScenarioManager manager = new ScenarioManager(new ScenarioRegistry().register(turning), harness.systems,
                    stage);
            harness.step(null);
            manager.start("bear-on", new ScenarioStartRequest(DimensionGravity.SPACE,
                    new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.empty()));
            ScenarioRun run = manager.active().orElseThrow();
            harness.runUntil(manager, 6_000, () -> run.lifecycle().ended());
            assertTrue(run.lifecycle().ended(), "the turn never ended:\n" + String.join("\n", stage.announcements()));
            Turn turn = new Turn(stage, run.lifecycle(), run.failure(), run.elapsedTicks(), began[0]);
            System.out.println("== " + turn.ended + " " + turn.failure + "\n" + turn.said());
            manager.stop();
            return turn;
        }

        String said() {
            return String.join("\n", stage.announcements());
        }

        void failedWith(String fragment) {
            assertEquals(ScenarioLifecycle.FAILED, ended, failure + "\n" + said());
            assertTrue(failure.contains(fragment), "expected \"" + fragment + "\" in: " + failure);
        }
    }
}
