package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.model.automation.EngagementPhase;
import dev.voidcraft.model.automation.WarpFollowMode;
import dev.voidcraft.model.automation.WarpFollowReport;
import dev.voidcraft.model.automation.WarpFollowStage;
import dev.voidcraft.model.automation.WarpFollowWhy;
import dev.voidcraft.model.warp.Warp;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** What the Tactical consoles say while the automation follows a target through warp, and when it says it. */
class WarpFollowLineTest {

    /** The alert band's room at the game's font, about six pixels a letter, before the page tabs. */
    private static final int LONGEST = 48;

    private static WarpFollowReport report(WarpFollowStage stage, WarpFollowMode mode, WarpFollowWhy why, int flags) {
        return new WarpFollowReport(stage, mode, why, Warp.Refusal.NONE, flags);
    }

    private static JsonObject words() throws IOException {
        Path at = Path.of("").toAbsolutePath();
        while (!Files.exists(at.resolve("settings.gradle"))) {
            at = at.getParent();
        }
        return JsonParser.parseString(Files.readString(at.resolve(
                "modules/voidcraft-client/src/main/resources/assets/voidcraft/lang/en_us.json"))).getAsJsonObject();
    }

    @Test
    void everythingItCanSayIsThereAndFitsTheBand() throws IOException {
        JsonObject words = words();
        for (WarpFollowStage stage : WarpFollowStage.values()) {
            for (WarpFollowMode mode : WarpFollowMode.values()) {
                for (int flags = 0; flags <= WarpFollowReport.ALL_FLAGS; flags++) {
                    String key = WarpFollowLine.stageKey(report(stage, mode, WarpFollowWhy.NONE, flags));
                    assertTrue(words.has(key), key);
                    assertTrue(words.get(key).getAsString().length() <= LONGEST, key);
                }
            }
        }
        String ended = words.get("voidcraft.tactical.follow.ended").getAsString();
        for (WarpFollowWhy why : WarpFollowWhy.values()) {
            if (why != WarpFollowWhy.NONE) {
                String key = WarpFollowLine.whyKey(why);
                assertTrue(words.has(key), key);
                String line = ended.replace("%s", words.get(key).getAsString());
                assertTrue(line.length() <= LONGEST, line);
            }
        }
        for (WarpFollowLine.Step step : WarpFollowLine.Step.values()) {
            assertTrue(words.has(step.key()), step.key());
        }
    }

    @Test
    void aFollowInHandLeadsWhateverTheFightIsDoing() {
        for (EngagementPhase phase : EngagementPhase.values()) {
            assertTrue(WarpFollowLine.leads(report(WarpFollowStage.IN_WARP, WarpFollowMode.SLIPSTREAM,
                    WarpFollowWhy.NONE, 0), phase));
            assertFalse(WarpFollowLine.leads(WarpFollowReport.NONE, phase));
        }
    }

    @Test
    void whyItDoesNotFollowGivesWayToAFightInHand() {
        WarpFollowReport not = WarpFollowReport.notFollowed(WarpFollowWhy.NO_SCANNER);
        assertFalse(WarpFollowLine.leads(not, EngagementPhase.ENGAGING));
        assertTrue(WarpFollowLine.leads(not, EngagementPhase.OFF));
        assertTrue(WarpFollowLine.leads(not, EngagementPhase.SEARCHING));
    }

    @Test
    void toTheEndOfHerLaneIsNotCalledClosingOnHerBubble() {
        assertEquals("voidcraft.tactical.follow.in_warp", WarpFollowLine.stageKey(
                report(WarpFollowStage.IN_WARP, WarpFollowMode.SLIPSTREAM, WarpFollowWhy.NONE, 0)));
        assertEquals("voidcraft.tactical.follow.in_warp_lane", WarpFollowLine.stageKey(
                report(WarpFollowStage.IN_WARP, WarpFollowMode.INTERCEPT, WarpFollowWhy.NONE, 0)));
        assertEquals("voidcraft.tactical.follow.in_warp_lane", WarpFollowLine.stageKey(
                report(WarpFollowStage.IN_WARP, WarpFollowMode.SLIPSTREAM, WarpFollowWhy.CHASE_FAILED, 0)));
    }

    @Test
    void theStepsOnlyEverGoForward() {
        int before = 0;
        for (WarpFollowStage stage : new WarpFollowStage[] {WarpFollowStage.ORDERED, WarpFollowStage.CONFIRMING,
            WarpFollowStage.READY, WarpFollowStage.IN_WARP, WarpFollowStage.ARRIVED, WarpFollowStage.IN_HER_BUBBLE}) {
            assertTrue(WarpFollowLine.done(stage) >= before, stage + "");
            before = WarpFollowLine.done(stage);
        }
        assertEquals(WarpFollowLine.Step.values().length, before);
        assertTrue(WarpFollowLine.line(WarpFollowReport.NONE).isEmpty());
    }
}
