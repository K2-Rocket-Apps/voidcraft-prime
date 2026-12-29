package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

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
     * <p>Since the harness's rounds meet bubbles as the game's do, the Warden cannot reach it: B's port face stops
     * her first three torpedoes, and after that the tube's 100-tick cooldown against the face's 200-tick recovery
     * lands every second round on the tick the face comes back up, where it is spent on the bubble (ADR-0108), so
     * one round in two reaches B's hull and the plant is still lit after six. What changes that is the owner's
     * balance decision (see the 2026-12-29 report on {@code claude/ambush-raider-power}).
     */
    @Test
    @Disabled("Raider B is not disabled in six salvos against a working port face: awaiting the owner's balance "
            + "decision (tube cooldown against face recovery, a collapsing round's remainder, or a fight the Warden's "
            + "spinal mount joins)")
    void theWardenDisablesRaiderB() {
        Fight fight = Fight.fought();
        assertEquals(ScenarioLifecycle.COMPLETED, fight.run.lifecycle(), fight.run.failure() + "\n"
                + fight.transcript);
        assertTrue(fight.run.outcome().contains("Raider B DISABLED"), fight.run.outcome());
        DogfightScenarioIntegrationTest.assertBeats(fight.stage, "power generator destroyed (0 left)",
                "Launch - refused at the console, NO_DESIGNATION");
        fight.clear();
    }

    /** One ambush, from one command to its end. */
    private record Fight(ScenarioHarness harness, FakeScenarioStage stage, ScenarioManager manager, ScenarioRun run,
            String transcript) {

        static Fight fought() {
            ScenarioHarness harness = new ScenarioHarness();
            FakeScenarioStage stage = new FakeScenarioStage(harness.world);
            ScenarioManager manager = new ScenarioManager(
                    new ScenarioRegistry().register(new AmbushScenario()), harness.systems, stage);
            harness.step(null);
            manager.start("ambush", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                    new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER)));
            ScenarioRun run = manager.active().orElseThrow();
            harness.runUntil(manager, 12_000, () -> run.lifecycle().ended());
            String transcript = String.join("\n", stage.announcements());
            System.out.println(transcript);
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
