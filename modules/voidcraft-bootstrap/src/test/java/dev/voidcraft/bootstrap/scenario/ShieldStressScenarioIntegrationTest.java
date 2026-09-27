package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** {@code scenario shield-stress} from one command to its tally, in-process, through production systems. */
class ShieldStressScenarioIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000a060");

    private static final Pattern ABSORBED = Pattern.compile("Hammer beam -> Bastion: STARBOARD shield absorbed (\\d+)");

    @Test
    void theStarboardFaceAbsorbsSeveralHitsCollapsesAndOnlyThenLetsTheHullBeHit() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new ShieldStressScenario()), harness.systems, stage);
        harness.step(null);
        manager.start("shield-stress", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER)));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 12_000, () -> run.lifecycle().ended());
        String transcript = String.join("\n", stage.announcements());
        System.out.println(transcript);
        assertEquals(ScenarioLifecycle.COMPLETED, run.lifecycle(), run.failure() + "\n" + transcript);
        DogfightScenarioIntegrationTest.assertBeats(stage, "Bastion shields up:", "OPEN FIRE",
                "Bastion STARBOARD shield COLLAPSED", "Bastion STARBOARD shield back up", "through to the hull:",
                "the hull took nothing while every face was up");

        // Several absorptions on the starboard face before its first collapse, each smaller than a shot.
        List<String> said = stage.announcements();
        int firstCollapse = indexOf(said, "Bastion STARBOARD shield COLLAPSED");
        int absorbedBefore = 0;
        for (String line : said.subList(0, firstCollapse)) {
            Matcher absorbed = ABSORBED.matcher(line);
            if (absorbed.find()) {
                absorbedBefore++;
                assertTrue(line.contains("no hull damage committed"), line);
            }
        }
        assertTrue(absorbedBefore >= 3, "the starboard face absorbed only " + absorbedBefore + " hits before it fell\n"
                + transcript);
        // The heavier face holds against the same beam.
        assertTrue(run.outcome().contains("PORT (2 emitters)") && run.outcome().contains("held at"),
                run.outcome());
        assertTrue(said.stream().noneMatch(line -> line.contains("Bastion PORT shield COLLAPSED")), transcript);
        // Status reports every face against its capacity.
        assertTrue(manager.status().stream().anyMatch(line -> line.contains("Bastion shields: FORWARD")
                && line.contains("| STARBOARD ") && line.contains("| PORT ") && line.contains("hits taken")
                && !line.contains("VENTRAL")), String.join("\n", manager.status()));
        // Once the starboard face has been breached and its crater runs clear through, a recovered face
        // still stops the next beam at the field rather than letting it down the crater.
        int lastCollapse = lastIndexOf(said, "STARBOARD shield absorbed");
        assertTrue(lastCollapse > indexOf(said, "went through the downed face"),
                "a recovered starboard face absorbs again after the crater opened\n" + transcript);

        List<CrewSeat> seats = run.context().crew().seats();
        manager.stop();
        DogfightScenarioIntegrationTest.assertNothingLeft(harness, stage, seats, PLAYER);
    }

    private static int lastIndexOf(List<String> lines, String fragment) {
        for (int i = lines.size() - 1; i >= 0; i--) {
            if (lines.get(i).contains(fragment)) {
                return i;
            }
        }
        throw new AssertionError("no line says " + fragment);
    }

    private static int indexOf(List<String> lines, String fragment) {
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).contains(fragment)) {
                return i;
            }
        }
        throw new AssertionError("no line says " + fragment);
    }
}
