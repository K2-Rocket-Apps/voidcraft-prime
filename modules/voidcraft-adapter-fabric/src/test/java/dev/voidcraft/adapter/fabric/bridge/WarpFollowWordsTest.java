package dev.voidcraft.adapter.fabric.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.automation.WarpFollowMode;
import dev.voidcraft.model.automation.WarpFollowReport;
import dev.voidcraft.model.automation.WarpFollowStage;
import dev.voidcraft.model.automation.WarpFollowWhy;
import dev.voidcraft.model.warp.Warp;
import org.junit.jupiter.api.Test;

/** ADR-0187 D18: a follow through warp reaches the Tactical console as five words, and reads back as it was said. */
class WarpFollowWordsTest {

    @Test
    void everyReportReadsBackTheSame() {
        int[] words = new int[3 + WarpFollowWords.WORDS];
        for (WarpFollowStage stage : WarpFollowStage.values()) {
            for (WarpFollowWhy why : WarpFollowWhy.values()) {
                WarpFollowReport report = new WarpFollowReport(stage, WarpFollowMode.INTERCEPT, why,
                        Warp.Refusal.INSUFFICIENT_POWER, WarpFollowReport.ENGINEERING | WarpFollowReport.FOUND);
                WarpFollowWords.write(report, words, 3);
                WarpFollowReport back = WarpFollowWords.read(index -> words[index], 3);
                assertEquals(report, back);
                assertEquals(report.words(), back.words());
            }
        }
    }

    @Test
    void aWordOutOfRangeReadsAsNothing() {
        int[] words = new int[WarpFollowWords.WORDS];
        WarpFollowWords.write(WarpFollowReport.notFollowed(WarpFollowWhy.NO_SCANNER), words, 0);
        words[WarpFollowWords.STAGE] = WarpFollowStage.values().length;
        assertEquals(WarpFollowReport.NONE, WarpFollowWords.read(index -> words[index], 0));
        words[WarpFollowWords.STAGE] = -1;
        assertEquals(WarpFollowReport.NONE, WarpFollowWords.read(index -> words[index], 0));
    }

    @Test
    void everyWordFitsAShortAndTheBlockFitsTacticalsShare() {
        int[] words = new int[WarpFollowWords.WORDS];
        WarpFollowWords.write(new WarpFollowReport(WarpFollowStage.ENDED, WarpFollowMode.SLIPSTREAM,
                WarpFollowWhy.values()[WarpFollowWhy.values().length - 1],
                Warp.Refusal.values()[Warp.Refusal.values().length - 1], WarpFollowReport.ALL_FLAGS), words, 0);
        for (int word : words) {
            assertTrue(word >= 0 && word <= Short.MAX_VALUE, "fits a menu slot: " + word);
        }
        assertEquals(BridgeStationBlockEntity.TAC_IDX_NULLSTAR_AUTO + 1, BridgeStationBlockEntity.TAC_IDX_WARP_FOLLOW);
        assertTrue(BridgeStationBlockEntity.TAC_IDX_WARP_FOLLOW + WarpFollowWords.WORDS
                <= BridgeStationBlockEntity.TACTICAL_STATUS_SIZE);
        assertTrue(BridgeStationBlockEntity.TACTICAL_STATUS_SIZE <= BridgeStationBlockEntity.HELM_STATUS_SIZE,
                "Tactical's share still leaves the Helm's words where they are");
    }
}
