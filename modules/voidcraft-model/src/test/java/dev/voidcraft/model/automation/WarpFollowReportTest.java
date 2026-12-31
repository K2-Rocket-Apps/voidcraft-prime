package dev.voidcraft.model.automation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.warp.Warp;
import org.junit.jupiter.api.Test;

/** ADR-0187 D18: the follow's words, the same on the server and on a console, from what the report carries. */
class WarpFollowReportTest {

    private static WarpFollowReport of(WarpFollowStage stage, WarpFollowMode mode, WarpFollowWhy why,
            Warp.Refusal refusal, int flags) {
        return new WarpFollowReport(stage, mode, why, refusal, flags);
    }

    @Test
    void nothingToSayBeforeAFollow() {
        assertEquals("", WarpFollowReport.NONE.words());
        assertFalse(WarpFollowReport.NONE.said());
    }

    @Test
    void eachStageSaysWhatItDoes() {
        assertEquals("WARP FOLLOW: she is going to warp: SLIPSTREAM ordered, charging to follow her",
                of(WarpFollowStage.ORDERED, WarpFollowMode.SLIPSTREAM, WarpFollowWhy.NONE, Warp.Refusal.NONE, 0)
                        .words());
        assertTrue(of(WarpFollowStage.ORDERED, WarpFollowMode.INTERCEPT, WarpFollowWhy.NOT_FASTER, Warp.Refusal.NONE,
                0).words().contains(WarpFollowWhy.NOT_FASTER.text() + ": INTERCEPT ordered"));
        assertEquals("WARP FOLLOW: drive ready: waiting for Engineering to confirm",
                of(WarpFollowStage.CONFIRMING, WarpFollowMode.SLIPSTREAM, WarpFollowWhy.NONE, Warp.Refusal.NONE,
                        WarpFollowReport.ENGINEERING).words());
        assertEquals("WARP FOLLOW: drive ready: confirming", of(WarpFollowStage.CONFIRMING,
                WarpFollowMode.SLIPSTREAM, WarpFollowWhy.NONE, Warp.Refusal.NONE, 0).words());
        assertEquals("WARP FOLLOW: in her bubble: the fight goes on", of(WarpFollowStage.IN_HER_BUBBLE,
                WarpFollowMode.SLIPSTREAM, WarpFollowWhy.NONE, Warp.Refusal.NONE, 0).words());
        assertEquals("WARP FOLLOW over: her sensors hold her again at the end of her lane",
                of(WarpFollowStage.NONE, WarpFollowMode.SLIPSTREAM, WarpFollowWhy.NONE, Warp.Refusal.NONE,
                        WarpFollowReport.FOUND).words());
    }

    @Test
    void aRefusalSaysWhyAndTheDrivesOwnReason() {
        assertEquals("NOT FOLLOWING her through warp: " + WarpFollowWhy.NO_CHARGE.text() + ": "
                + Warp.Refusal.INSUFFICIENT_POWER.text(), of(WarpFollowStage.ENDED, WarpFollowMode.SLIPSTREAM,
                WarpFollowWhy.NO_CHARGE, Warp.Refusal.INSUFFICIENT_POWER, 0).words());
        assertEquals("NOT FOLLOWING her through warp: " + WarpFollowWhy.NO_SCANNER.text(),
                WarpFollowReport.notFollowed(WarpFollowWhy.NO_SCANNER).words());
    }

    @Test
    void neverNamesARouteOrAPlace() {
        for (WarpFollowStage stage : WarpFollowStage.values()) {
            for (WarpFollowMode mode : WarpFollowMode.values()) {
                String words = of(stage, mode, WarpFollowWhy.NONE, Warp.Refusal.NONE, 7).words();
                assertFalse(words.contains("ship#"), words);
                assertFalse(words.matches(".*[0-9].*"), "no number, no place: " + words);
            }
        }
    }
}
