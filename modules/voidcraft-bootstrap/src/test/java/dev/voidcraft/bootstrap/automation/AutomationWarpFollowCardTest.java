package dev.voidcraft.bootstrap.automation;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.contract.automation.AutomationConsoleView.Lamp;
import dev.voidcraft.contract.automation.AutomationConsoleView.SystemRow;
import dev.voidcraft.model.automation.WarpFollowMode;
import dev.voidcraft.model.automation.WarpFollowReport;
import dev.voidcraft.model.automation.WarpFollowStage;
import dev.voidcraft.model.automation.WarpFollowWhy;
import dev.voidcraft.model.warp.Warp;
import org.junit.jupiter.api.Test;

/** ADR-0187 D18: the Automation Console's two follow-through-warp cards say what each switch does now. */
class AutomationWarpFollowCardTest {

    private static final WarpFollowReport IN_WARP = new WarpFollowReport(WarpFollowStage.IN_WARP,
            WarpFollowMode.SLIPSTREAM, WarpFollowWhy.NONE, Warp.Refusal.NONE, 0);

    @Test
    void aFleetBattleHoldsItWhateverTheSwitch() {
        SystemRow card = AutomationConsoleProjector.warpFollowCard("PURSUE WARP FOLLOW", true, true, IN_WARP);
        assertEquals(Lamp.BLOCKED, card.lamp());
        assertEquals("held in Fleet Battle", card.state());
    }

    @Test
    void switchedOffSaysSo() {
        SystemRow card = AutomationConsoleProjector.warpFollowCard("ENGAGE ALL WARP FOLLOW", false, false,
                WarpFollowReport.NONE);
        assertEquals(Lamp.OFF, card.lamp());
        assertEquals("switched off", card.state());
    }

    @Test
    void aRunningFollowShowsItsWords() {
        SystemRow card = AutomationConsoleProjector.warpFollowCard("PURSUE WARP FOLLOW", true, false, IN_WARP);
        assertEquals(Lamp.ACTIVE, card.lamp());
        assertEquals("following", card.state());
        assertEquals(IN_WARP.words(), card.detail());
    }

    @Test
    void aRefusalStaysOnTheCardUntilTheNextOrder() {
        WarpFollowReport refused = WarpFollowReport.notFollowed(WarpFollowWhy.NO_SCANNER);
        SystemRow card = AutomationConsoleProjector.warpFollowCard("PURSUE WARP FOLLOW", true, false, refused);
        assertEquals(Lamp.STANDBY, card.lamp());
        assertEquals("ready", card.state());
        assertEquals(refused.words(), card.detail());
        assertEquals("follows her target through warp by her own warp scanner",
                AutomationConsoleProjector.warpFollowCard("PURSUE WARP FOLLOW", true, false,
                        WarpFollowReport.NONE).detail());
    }
}
