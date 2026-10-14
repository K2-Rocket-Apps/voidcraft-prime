package dev.voidcraft.client.seat.holo;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Which of a chair's projections a crew member standing beside it may see filled in (plan §6.5, D14). The shared ones
 * are painted from the bystander's own entitled copy of the ship's picture; the two focus displays carry the
 * occupant's private feeds and are drawn to anyone else as frames and noise. Making one shared is a disclosure
 * decision, not a layout one, so it fails here first.
 */
class RigPanelSharingTest {

    @Test
    void onlyTheFocusDisplaysArePrivate() {
        Set<RigPanel> privatePanels = EnumSet.noneOf(RigPanel.class);
        for (RigPanel panel : RigPanel.values()) {
            if (!panel.shared()) {
                privatePanels.add(panel);
            }
        }
        assertEquals(EnumSet.of(RigPanel.LEFT_MFD, RigPanel.RIGHT_MFD), privatePanels);
    }
}
