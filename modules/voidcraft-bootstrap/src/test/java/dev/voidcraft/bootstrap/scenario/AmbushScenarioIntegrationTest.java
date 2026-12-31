package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.helm.DimensionGravity;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.projectile.ProjectileState;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** ADR-0058: {@code scenario ambush} from one command to a disabled raider, in-process. */
class AmbushScenarioIntegrationTest {

    /** Valkyrien Skies' physics steps a server tick: 60 Hz under a 20 Hz server. */
    static final int LIVE_PHYSICS_STEPS = 3;
    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000a058");

    /**
     * What only a round can write: the narrator's line for a hit on a charged face whose cause is a projectile. A
     * beam's cause is a weapon ({@code ... shield struck by weapon}).
     */
    private static final Pattern A_ROUND_MET_A_CHARGED_FACE =
            Pattern.compile("(?m)^\\[AMBUSH] (Warden|Raider A|Raider B) [A-Z]+ shield struck by projectile$");
    private static final Pattern SALVO = Pattern.compile("(?m)^\\[AMBUSH] Warden: salvo \\d+ at Raider B$");

    /**
     * The whole fight, asked for in the overworld: two raiders' hits on the Warden, rounds in the air together, Next
     * Target cycled from A to B, the raiders firing while she turns onto B, her torpedoes meeting B's charged face at
     * its bubble as the game's do, and B disabled. It is fought in {@code voidcraft:space}, as the Fleet Battle is
     * (ADR-0124): the Warden turns onto Raider B on her own thrusters, and under the overworld's gravity her pad holds
     * her (2026-12-29: her 1.93 MN m of yaw torque turned her 1,960 t not at all on her ice pad, and 3.2 degrees a
     * second in space). The player is carried there, to the point they asked from, and put back when it stops.
     */
    @Test
    void theWardenDisablesRaiderB() {
        Fight fight = Fight.fought(Variation.AS_WRITTEN);
        DogfightScenarioIntegrationTest.assertBeats(fight.stage, "AMBUSH LANDED: Warden hit by Raider A",
                "Warden: target LOCKED on Raider A", "Warden: TARGET CHANGE - Raider A to Raider B",
                "Warden: target LOCKED on Raider B", "Warden: salvo 1 at Raider B");
        // The game's torpedoes meet a charged face at its bubble (ADR-0108), as the owner's 28 Dec run did on
        // Raider B's PORT face; a harness whose rounds pass through every bubble fights a different battle. Since
        // each salvo at B is the beam first, her face is down when the Warden's torpedo arrives; the raiders' rounds
        // meet the Warden's recharged face.
        assertTrue(A_ROUND_MET_A_CHARGED_FACE.matcher(fight.transcript).find(),
                "no round met a charged face\n" + fight.transcript);
        assertEquals(DimensionGravity.SPACE, fight.run.context().requireSite().dimension(),
                "where the arena was taken");
        assertEquals(DimensionGravity.SPACE, fight.stage.dimensionOf(PLAYER), "the player was carried to the fight");
        assertEquals(Optional.of(Variation.AS_WRITTEN.feet()), fight.stage.boardedAt(PLAYER),
                "to the point they asked from");
        DogfightScenarioIntegrationTest.assertBeats(fight.stage, "fought in voidcraft:space");
        assertDisabled(fight);
        assertEquals(FakeShipWorld.OVERWORLD, fight.stage.dimensionOf(PLAYER), "and put back on stop");
        assertEquals(Optional.of(Variation.AS_WRITTEN.feet()), fight.stage.returnedTo(PLAYER), "where they stood");
    }

    /**
     * The same fight under what differs from one run to the next and from the fake to the game, so that it does
     * not pass by luck: where the player stands and faces, the engine's three physics steps a tick, and Valkyrien
     * Skies' block masses and inertia, which slow her turn. Where each torpedo lands differs with them, so B may
     * go dark with a core still lit but cut off from her launcher and array; the scenario's verdict decides.
     */
    @ParameterizedTest
    @EnumSource(value = Variation.class, names = "AS_WRITTEN", mode = EnumSource.Mode.EXCLUDE)
    void theWardenDisablesRaiderBWhateverVaries(Variation variation) {
        assertDisabled(Fight.fought(variation));
    }

    private static void assertDisabled(Fight fight) {
        assertEquals(ScenarioLifecycle.COMPLETED, fight.run.lifecycle(), fight.run.failure() + "\n"
                + fight.transcript);
        // A fight one shallow hit from failing is not a won fight: she must have two salvos to spare.
        long salvos = SALVO.matcher(fight.transcript).results().count();
        assertTrue(salvos <= AmbushScenario.MAX_SALVOS_AT_B - 2, "she needed " + salvos + " of "
                + AmbushScenario.MAX_SALVOS_AT_B + " salvos at Raider B\n" + fight.transcript);
        assertTrue(fight.run.outcome().contains("Raider B DISABLED"), fight.run.outcome());
        DogfightScenarioIntegrationTest.assertBeats(fight.stage, "spinal mount bears on Raider B",
                "Launch - refused at the console, NO_DESIGNATION");
        // Both raiders go on firing while she turns: a raider's Launch is drained, and its round leaves the tube,
        // while the Warden's pilot is bringing her mount onto B.
        assertTrue(fight.roundsLaunchedWhileSheTurned > 0,
                "no raider launched a round while the Warden turned onto Raider B\n" + fight.transcript);
        fight.clear();
    }

    /**
     * After her turn onto B, ALL STOP holds her: she comes out of it drifting and rolling as the live Warden did
     * ({@link Variation#DRIFTING_AS_LIVE}), and ten seconds later she neither drifts nor rolls (her yaw is her
     * pilot's, who trims it onto B before each salvo). Her spinal mount looks along her own x, so a drift along it is
     * a drift in range, and a guided round steers at a belief her sensors snap to a grid whose size follows the range
     * (SensorSweep.estimateOf): live, the range opened 0.6 m a salvo, the believed point jumped a whole cell between
     * salvos 2 and 3 and again between 4 and 5, and each new aim began a new hole. Before her fit had thrusters
     * across her x and y and a couple about her z, ALL STOP asked for all of it and the allocator answered INFEASIBLE
     * with nothing delivered (live, 2026-12-31).
     */
    @Test
    void allStopHoldsHerAfterHerTurn() {
        Fight fight = Fight.fought(Variation.DRIFTING_AS_LIVE);
        assertTrue(fight.speedAfterTurn <= 0.01, "she still drifts at " + fight.speedAfterTurn + " m/s "
                + Fight.AFTER_TURN_TICKS + " ticks after her turn");
        assertTrue(fight.tumbleAfterTurn <= 0.0002, "she still rolls or pitches at " + fight.tumbleAfterTurn + " rad/s "
                + Fight.AFTER_TURN_TICKS + " ticks after her turn");
        fight.clear();
    }

    /**
     * The harness weighs Raider B where the engine did. Her torpedoes steer at her centre of mass, and on 2026-12-31
     * the live ambush logged it (with {@code -Dvoidcraft.bridgeDiagnostics=true}, before any hit) 0.75 m, 0.51 m and
     * 1.03 m from the cell of her first reactor core. The harness's uniform 500 kg put it 0.04, 1.88 and 1.00 from
     * it, and every in-process torpedo landed elsewhere than the game's.
     */
    @Test
    void raiderBIsWeighedWhereTheEngineWeighedHer() {
        Fight fight = Fight.fought(Variation.AS_WRITTEN, FakeShipWorld.OVERWORLD, Fight::fighting);
        ScenarioShip raiderB = fight.run.context().ships().stream()
                .filter(ship -> ship.name().equals(AmbushScenario.RAIDER_B)).findFirst().orElseThrow();
        dev.voidcraft.model.space.BlockCell core = fight.harness.world.placedBlocks(raiderB.key()).entrySet()
                .stream().filter(block -> block.getValue().path().equals("reactor_core")).map(Map.Entry::getKey)
                .min(java.util.Comparator.comparingInt(dev.voidcraft.model.space.BlockCell::z)).orElseThrow();
        dev.voidcraft.model.space.ModelPoint centre = fight.harness.world.frameOf(raiderB.key()).modelAnchor();
        assertEquals(0.75, centre.x() - core.x(), 0.01, "x from her first reactor core");
        assertEquals(0.51, centre.y() - core.y(), 0.01, "y from her first reactor core");
        assertEquals(1.03, centre.z() - core.z(), 0.01, "z from her first reactor core");
        fight.clear();
    }

    /** Asked for by a player already in space, it is fought where they asked, and nobody is moved. */
    @Test
    void askedForInSpaceNobodyIsMoved() {
        Fight fight = Fight.fought(Variation.AS_WRITTEN, DimensionGravity.SPACE, Fight::fighting);
        assertEquals(DimensionGravity.SPACE, fight.run.context().requireSite().dimension());
        assertEquals(Optional.empty(), fight.stage.boardedAt(PLAYER), "nobody was moved");
        fight.clear();
        assertEquals(DimensionGravity.SPACE, fight.stage.dimensionOf(PLAYER));
    }

    /**
     * A player carried to the fight who logs out while it stands is saved in their own game mode (the stage puts it
     * back before they are saved, so that no crash leaves them Creative), and in space. When they log back in while
     * it still stands, they are its Creative observer again, where they were: never in Survival in open vacuum.
     */
    @Test
    void aCarriedPlayerWhoComesBackWhileItStandsIsItsObserverAgain() {
        Fight fight = Fight.fought(Variation.AS_WRITTEN, FakeShipWorld.OVERWORLD, Fight::fighting);
        assertEquals("creative", fight.stage.gameModeOf(PLAYER));
        fight.stage.logOut(PLAYER);
        assertEquals("survival", fight.stage.gameModeOf(PLAYER), "saved in their own game mode");
        fight.stage.logIn(PLAYER);
        assertEquals(DimensionGravity.SPACE, fight.stage.dimensionOf(PLAYER), "back at the fight");
        assertEquals("creative", fight.stage.gameModeOf(PLAYER), "and its observer again, not in Survival in vacuum");
        fight.clear();
        assertEquals(FakeShipWorld.OVERWORLD, fight.stage.dimensionOf(PLAYER), "put back on stop");
        assertEquals("survival", fight.stage.gameModeOf(PLAYER), "in their own game mode");
    }

    /** One who is away when it stops is put back where they stood, in their own game mode, when they come back. */
    @Test
    void aCarriedPlayerAwayWhenItStopsIsPutBackWhenTheyComeBack() {
        Fight fight = Fight.fought(Variation.AS_WRITTEN, FakeShipWorld.OVERWORLD, Fight::fighting);
        fight.stage.logOut(PLAYER);
        fight.clear();
        fight.stage.logIn(PLAYER);
        assertEquals(FakeShipWorld.OVERWORLD, fight.stage.dimensionOf(PLAYER), "put back when they came back");
        assertEquals(Optional.of(Variation.AS_WRITTEN.feet()), fight.stage.returnedTo(PLAYER), "where they stood");
        assertEquals("survival", fight.stage.gameModeOf(PLAYER), "in their own game mode");
    }

    /**
     * What a run that leaves Raider B lit says: what her shields stopped and what reached her hull across the
     * salvos, her cores still lit, and how fast the Warden drifts and how far B is from her mount.
     */
    @Test
    void stillPoweredSaysWhatTheSalvosDidAndWhereSheIs() {
        CombatSteps.Impact before = impact(2, 4_000L, 1, 10, 1);
        CombatSteps.Impact after = impact(6, 15_000L, 3, 41, 4);
        assertEquals("her shields took 4 hits (absorbed 11000, collapsed 2 times); her hull lost 31 blocks and 3"
                + " components were struck; 1 warp core still lit; the Warden drifts at 1.3 m/s, Raider B 231 m from"
                + " her spinal mount", AmbushScenario.stillPowered(before, after, 1, 1.26, 231.4));
        assertEquals("her shields took 0 hits (absorbed 0, collapsed 0 times); her hull lost 0 blocks and 0"
                + " components were struck; 2 warp cores still lit; the Warden drifts at 0.0 m/s, Raider B 190 m from"
                + " her spinal mount", AmbushScenario.stillPowered(before, before, 2, 0.0, 190.0));
    }

    private static CombatSteps.Impact impact(int hits, long absorbed, int collapses, int blocks, int strikes) {
        return new CombatSteps.Impact(Map.of(), Optional.empty(),
                new ScenarioDamageLedger.ShieldTally(hits, absorbed, collapses, Map.of(ShieldRegion.PORT, hits),
                        Optional.empty()),
                new ScenarioDamageLedger.Tally(blocks, blocks, strikes, blocks, "", 0L));
    }

    /**
     * What may differ between two runs of the ambush; yaw in Minecraft's convention, 0 facing south.
     *
     * <p>Each is flown at the live game's rate, {@link AmbushScenarioIntegrationTest#LIVE_PHYSICS_STEPS} physics steps
     * a server tick, but for {@link #ONE_PHYSICS_STEP}. The fake integrates 1/60 s a step, so at the harness's
     * default of one a tick her hull moves at a third of its live speed while the raiders fire at their live rate:
     * under {@link #BLOCK_INERTIA} at one step (2026-12-31) her yaw rate read 2.8 degrees a second while her pose
     * turned 0.93, her 24.7 degree turn onto B took 47 s, and return torpedoes struck her sixteen times in it.
     */
    enum Variation {
        AS_WRITTEN(0.5, 0.5, 0f, LIVE_PHYSICS_STEPS, false, false),
        ELSEWHERE_FACING_EAST(512.5, -384.5, -90f, LIVE_PHYSICS_STEPS, false, false),
        FACING_NORTH(0.5, 0.5, 180f, LIVE_PHYSICS_STEPS, false, false),
        /** The harness's default of one physics step a tick: her hull answers at a third of its live speed. */
        ONE_PHYSICS_STEP(0.5, 0.5, 0f, 1, false, false),
        BLOCK_INERTIA(0.5, 0.5, 0f, LIVE_PHYSICS_STEPS, true, false),
        /**
         * She comes out of her turn onto B drifting and rolling, as the live game's Warden did and the fake's does
         * not. On 2026-12-31 (`inspect flight` every 3 s under ALL STOP, after her turn) she held
         * {@code v (+0.096, +0.023, +0.045)} m/s at heading 24.9 degrees, which is 0.096 m/s along her own +x (her
         * spinal mount looks along -x, so straight away from B) and 0.023 m/s up, and rolled at a steady
         * 0.0012 rad/s: her yaw is made with a net push along her own z, and the turn swings it sideways.
         */
        DRIFTING_AS_LIVE(0.5, 0.5, 0f, LIVE_PHYSICS_STEPS, false, true),
        ALL_TOGETHER(-1_024.5, 2_048.5, 90f, LIVE_PHYSICS_STEPS, true, true);

        private final double x;
        private final double z;
        private final float yaw;
        private final int physicsSteps;
        private final boolean blockInertia;
        private final boolean drifts;

        Variation(double x, double z, float yaw, int physicsSteps, boolean blockInertia, boolean drifts) {
            this.x = x;
            this.z = z;
            this.yaw = yaw;
            this.physicsSteps = physicsSteps;
            this.blockInertia = blockInertia;
            this.drifts = drifts;
        }

        /** How fast the live Warden drifted along her own +x after her turn, and up, metres a second. */
        static final double DRIFT_ACROSS = 0.096;
        static final double DRIFT_UP = 0.023;
        /** How fast she rolled about her own z, radians a second. */
        static final double ROLL = 0.0012;

        /**
         * Once, as she first comes out of her turn onto B, the drift and roll the live Warden came out of it with.
         *
         * @return whether it was given
         */
        boolean drift(ScenarioHarness harness, ScenarioRun run) {
            if (!drifts) {
                return false;
            }
            ScenarioShip warden = ship(run, AmbushScenario.WARDEN);
            dev.voidcraft.model.space.ShipFrame frame = harness.world.frameOf(warden.key());
            var kinematics = harness.world.state()
                    .kinematicsOf(warden.handle(harness.world.directory()).orElseThrow()).orElseThrow();
            dev.voidcraft.model.space.WorldVector across = frame.toWorld(
                    new dev.voidcraft.model.space.ModelVector(DRIFT_ACROSS, 0.0, 0.0));
            dev.voidcraft.model.space.WorldVector roll = frame.toWorld(
                    new dev.voidcraft.model.space.ModelVector(0.0, 0.0, ROLL));
            harness.world.setVelocities(warden.key(),
                    kinematics.linearVelocityMetresPerSecond().plus(across)
                            .plus(new dev.voidcraft.model.space.WorldVector(0.0, DRIFT_UP, 0.0)),
                    kinematics.angularVelocityRadiansPerSecond().plus(roll));
            return true;
        }

        private static ScenarioShip ship(ScenarioRun run, String name) {
            return run.context().ships().stream().filter(ship -> ship.name().equals(name)).findFirst()
                    .orElseThrow();
        }

        WorldPoint feet() {
            return new WorldPoint(x, FakeScenarioStage.SURFACE_Y + 1, z);
        }

        /**
         * Every variation weighs the hulls as the engine does ({@link ScenarioHarness#VS_MASSES}): the torpedoes
         * steer at Raider B's centre of mass, so a harness that puts it elsewhere lands them elsewhere. Under the
         * harness's uniform 500 kg her first torpedo struck a shield emitter and three conduits and the third took
         * both generators; the live game's struck nothing until the fourth, and the sixth took the second generator
         * (2026-12-31).
         */
        void apply(ScenarioHarness harness) {
            harness.physicsStepsPerTick = physicsSteps;
            harness.blockMass = ScenarioHarness.VS_MASSES;
            harness.blockInertia = blockInertia;
        }
    }

    /**
     * One ambush, from one command to where the test lets it go.
     *
     * @param roundsLaunchedWhileSheTurned raider rounds first in flight while {@code warden-bears-on-b} was the step
     */
    record Fight(ScenarioHarness harness, FakeScenarioStage stage, ScenarioManager manager, ScenarioRun run,
            String transcript, int roundsLaunchedWhileSheTurned, double speedAfterTurn, double tumbleAfterTurn) {

        /** How long after she first comes out of her turn onto B her speed and her pitch and roll rate are read. */
        static final int AFTER_TURN_TICKS = 200;

        static Fight fought(Variation variation) {
            return fought(variation, FakeShipWorld.OVERWORLD, run -> run.lifecycle().ended());
        }

        /** @return whether the fight has begun: the ships are built and crewed, and the player carried */
        static boolean fighting(ScenarioRun run) {
            return run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended();
        }

        /** The ambush asked for by a player standing in a dimension, run until {@code until} holds. */
        static Fight fought(Variation variation, DimensionKey askedIn, Predicate<ScenarioRun> until) {
            ScenarioHarness harness = new ScenarioHarness();
            variation.apply(harness);
            space(harness);
            FakeScenarioStage stage = new FakeScenarioStage(harness.world);
            stage.enter(PLAYER, askedIn);
            stage.walk(PLAYER, variation.feet());
            ScenarioManager manager = new ScenarioManager(
                    new ScenarioRegistry().register(new AmbushScenario()), harness.systems, stage);
            harness.step(null);
            manager.start("ambush", new ScenarioStartRequest(askedIn, variation.feet(), variation.yaw,
                    Optional.of(PLAYER)));
            ScenarioRun run = manager.active().orElseThrow();
            Set<ProjectileKey> seen = new HashSet<>();
            int[] whileSheTurned = {0};
            boolean[] turned = {false, false};
            long[] cameOut = {-1};
            double[] afterTurn = {Double.NaN, Double.NaN};
            ScenarioReadouts read = new ScenarioReadouts(harness.systems);
            harness.runUntil(manager, 12_000, () -> {
                boolean turning = run.currentStep().map(step -> step.label().equals("warden-bears-on-b"))
                        .orElse(false);
                if (turning) {
                    turned[0] = true;
                } else if (turned[0] && !turned[1]) {
                    turned[1] = true;
                    cameOut[0] = run.elapsedTicks();
                    variation.drift(harness, run);
                }
                if (cameOut[0] >= 0 && Double.isNaN(afterTurn[0])
                        && run.elapsedTicks() - cameOut[0] >= AFTER_TURN_TICKS) {
                    ScenarioShip warden = run.context().ships().stream()
                            .filter(ship -> ship.name().equals(AmbushScenario.WARDEN)).findFirst().orElseThrow();
                    afterTurn[0] = read.speed(warden);
                    // Her pitch and roll rate: her pilot trims her yaw onto B before each salvo, and nobody asks
                    // for either of these.
                    dev.voidcraft.model.space.ModelVector spin = harness.world.frameOf(warden.key()).toModel(
                            harness.world.state().kinematicsOf(warden.handle(harness.world.directory()).orElseThrow())
                                    .orElseThrow().angularVelocityRadiansPerSecond());
                    afterTurn[1] = Math.hypot(spin.x(), spin.z());
                }
                for (ScenarioShip ship : run.context().ships()) {
                    if (ship.name().equals(AmbushScenario.WARDEN)) {
                        continue;
                    }
                    for (ProjectileState round : read.rounds(ship.key())) {
                        if (seen.add(round.key()) && turning) {
                            whileSheTurned[0]++;
                        }
                    }
                }
                return until.test(run);
            });
            String transcript = String.join("\n", stage.announcements());
            System.out.println("== " + variation + "\n" + transcript);
            System.out.println("== " + variation + " " + AFTER_TURN_TICKS + " ticks after her turn: "
                    + afterTurn[0] + " m/s, pitch and roll " + afterTurn[1] + " rad/s");
            return new Fight(harness, stage, manager, run, transcript, whileSheTurned[0], afterTurn[0], afterTurn[1]);
        }

        /**
         * The fake world as the ambush's own dimension is. It is fought in {@code voidcraft:space}
         * (AmbushScenario.settle), where Valkyrien Skies applies no gravity: her pad bears no weight, so nothing
         * holds her heading and nothing brakes her drift. So her torque turns her ({@code integrateRotation}), she
         * rests on no ground ({@code restOnGround} is left off), and the harness's viscous stand-in for a pad's
         * friction is taken off. On a pad under gravity she does not turn at all (2026-12-29: 1.93 MN m against
         * her 1,960 t on ice), which is why the ambush is not fought there; {@code BearOnIntegrationTest} turns her
         * on a pad under gravity and sees the step say so.
         *
         * @param harness the harness
         */
        static void space(ScenarioHarness harness) {
            harness.world.integrateRotation(true);
            harness.world.linearDamping(0.0);
        }

        /** Stops the run, and checks it left nothing behind. */
        void clear() {
            List<CrewSeat> seats = run.context().crew().seats();
            manager.stop();
            DogfightScenarioIntegrationTest.assertNothingLeft(harness, stage, seats, PLAYER);
        }
    }
}
