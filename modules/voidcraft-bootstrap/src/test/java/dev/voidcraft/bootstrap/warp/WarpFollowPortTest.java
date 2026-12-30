package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.automation.WarpPursuit;
import dev.voidcraft.domain.automation.ShipAutomationBook;
import dev.voidcraft.model.automation.AutomationRuleSet;
import dev.voidcraft.model.automation.AutomationSwitch;
import dev.voidcraft.model.automation.ShipAutomationSwitches;
import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import org.junit.jupiter.api.Test;

/** ADR-0187 D18: the follow's port reads her crew's own switches, and nothing while the warp runtime is not running. */
class WarpFollowPortTest {

    private static final ShipKey OURS = new ShipKey(1);
    private static final ShipKey HERS = new ShipKey(2);

    @Test
    void followingIsOnForAPursuitAndOffForEngageAllUntilHerCrewChangeIt() {
        ShipAutomationBook book = new ShipAutomationBook();
        WarpFollowPort port = new WarpFollowPort(() -> null, book);
        assertTrue(port.switchedOn(OURS, true), "a pursuit follows by default");
        assertFalse(port.switchedOn(OURS, false), "ENGAGE ALL does not, by default");
        book.install(OURS, new AutomationRuleSet(1, List.of(), ShipAutomationSwitches.DEFAULT
                .with(AutomationSwitch.WARP_FOLLOW_PURSUIT, false).with(AutomationSwitch.WARP_FOLLOW_ENGAGE, true)));
        assertFalse(port.switchedOn(OURS, true));
        assertTrue(port.switchedOn(OURS, false));
        assertTrue(port.switchedOn(HERS, true), "another ship's switches are her own");
    }

    @Test
    void noRuntimeNoFollow() {
        WarpFollowPort port = new WarpFollowPort(() -> null, new ShipAutomationBook());
        assertFalse(port.available());
        assertEquals(WarpPursuit.Sight.NONE, port.sight(OURS, HERS, 0));
        port.told(OURS, "WARP FOLLOW: words with nobody to hear them");
    }
}
