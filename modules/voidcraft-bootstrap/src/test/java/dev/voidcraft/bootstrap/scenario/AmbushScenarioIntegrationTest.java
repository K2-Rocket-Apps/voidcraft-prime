package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** ADR-0058: {@code scenario ambush} from one command to a disabled raider, in-process. */
class AmbushScenarioIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000a058");

    /** What a run that leaves Raider B lit must say: what her shields stopped, what reached her hull, her cores. */
    private static final Pattern WHY_STILL_POWERED = Pattern.compile("Raider B still has power after \\d+ salvos: "
            + "her shields took \\d+ hits \\(absorbed \\d+, collapsed \\d+ times\\); her hull lost \\d+ blocks and "
            + "\\d+ components were struck; \\d+ warp cores? still lit");

    /**
     * The multi-contact fight, which does not wait on the balance question below: two raiders' hits on the Warden,
     * rounds in the air together, Next Target cycled from A to B, and her torpedoes meeting B's charged face at its
     * bubble as the game's do. A run that ends without B disabled says why.
     */
    @Test
    void theWardenFightsTwoRaidersAndTurnsOnRaiderB() {
        Fight fight = Fight.fought();
        // The game's torpedoes meet a charged face at its bubble (ADR-0108), as the owner's 28 Dec run did on
        // Raider B's PORT face; a harness whose rounds pass through every bubble fights a different battle.
        assertTrue(fight.transcript.contains("Raider B: PORT shield absorbed"),
                "the Warden's torpedoes never met Raider B's PORT shield\n" + fight.transcript);
        DogfightScenarioIntegrationTest.assertBeats(fight.stage, "AMBUSH LANDED: Warden hit by Raider A",
                "Warden: target LOCKED on Raider A", "Warden: TARGET CHANGE - Raider A to Raider B",
                        "Warden: target LOCKED on Raider B", "Warden: salvo 1 at Raider B");
        assertTrue(fight.run.lifecycle().ended(), fight.run.lifecycle() + "\n" + fight.transcript);
        if (fight.run.lifecycle() != ScenarioLifecycle.COMPLETED) {
            assertTrue(WHY_STILL_POWERED.matcher(fight.run.failure()).find(),
                    "a run that leaves Raider B lit must say what stopped the salvos: " + fight.run.failure());
        }
        fight.clear();
    }

    /**
     * The fight's end: B's plant gone, her array dark and her Launch refused for want of a designation.
     *
     * <p>B's port face, ahead of the Warden's torpedo tube, stops her first three rounds at its bubble
     * (ADR-0108), and after that the tube's 100-tick cooldown against the face's 200-tick recovery lands every
     * second round on the tick the face comes back up. So, as in the dogfight, the Warden turns her spinal mount
     * onto B with her own Helm once she changes target, and each salvo is the beam, which knocks the face down,
     * then the torpedo, which goes through to her hull.
     */
    @Test
    void theWardenDisablesRaiderB() {
        Fight fight = Fight.fought(Variation.AS_WRITTEN);
        // As written, her third torpedo takes both of B's generators.
        DogfightScenarioIntegrationTest.assertBeats(fight.stage, "power generator destroyed (0 left)");
        assertDisabled(fight);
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
        assertTrue(fight.run.outcome().contains("Raider B DISABLED"), fight.run.outcome());
        DogfightScenarioIntegrationTest.assertBeats(fight.stage, "spinal mount bears on Raider B",
                "Launch - refused at the console, NO_DESIGNATION");
        fight.clear();
    }

    /** What may differ between two runs of the ambush; yaw in Minecraft's convention, 0 facing south. */
    enum Variation {
        AS_WRITTEN(0.5, 0.5, 0f, 1, false),
        ELSEWHERE_FACING_EAST(512.5, -384.5, -90f, 1, false),
        FACING_NORTH(0.5, 0.5, 180f, 1, false),
        THREE_PHYSICS_STEPS(0.5, 0.5, 0f, 3, false),
        ENGINE_MASSES(0.5, 0.5, 0f, 1, true),
        ALL_TOGETHER(-1_024.5, 2_048.5, 90f, 3, true);

        private final double x;
        private final double z;
        private final float yaw;
        private final int physicsSteps;
        private final boolean engineMasses;

        Variation(double x, double z, float yaw, int physicsSteps, boolean engineMasses) {
            this.x = x;
            this.z = z;
            this.yaw = yaw;
            this.physicsSteps = physicsSteps;
            this.engineMasses = engineMasses;
        }

        void apply(ScenarioHarness harness) {
            harness.physicsStepsPerTick = physicsSteps;
            if (engineMasses) {
                harness.blockMass = ScenarioHarness.ENGINE_MASSES;
                harness.blockInertia = true;
            }
        }
    }

    /** One ambush, from one command to its end. */
    private record Fight(ScenarioHarness harness, FakeScenarioStage stage, ScenarioManager manager, ScenarioRun run,
            String transcript) {

        static Fight fought() {
            return fought(Variation.AS_WRITTEN);
        }

        static Fight fought(Variation variation) {
            ScenarioHarness harness = new ScenarioHarness();
            variation.apply(harness);
            // The Warden turns her spinal mount onto Raider B with her own thrusters, so her torque turns her.
            harness.world.integrateRotation(true);
            FakeScenarioStage stage = new FakeScenarioStage(harness.world);
            ScenarioManager manager = new ScenarioManager(
                    new ScenarioRegistry().register(new AmbushScenario()), harness.systems, stage);
            harness.step(null);
            manager.start("ambush", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                    new WorldPoint(variation.x, FakeScenarioStage.SURFACE_Y + 1, variation.z), variation.yaw,
                    Optional.of(PLAYER)));
            ScenarioRun run = manager.active().orElseThrow();
            harness.runUntil(manager, 12_000, () -> run.lifecycle().ended());
            String transcript = String.join("\n", stage.announcements());
            System.out.println("== " + variation + "\n" + transcript);
            return new Fight(harness, stage, manager, run, transcript);
        }

        /** Stops the run, and checks it left nothing behind. */
        void clear() {
            List<CrewSeat> seats = run.context().crew().seats();
            manager.stop();
            DogfightScenarioIntegrationTest.assertNothingLeft(harness, stage, seats, PLAYER);
        }
    }
}
