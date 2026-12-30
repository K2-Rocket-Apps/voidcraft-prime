package dev.voidcraft.adapter.fabric.client.alert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The alert list grows for a long alert, but never into the warp strip or off the screen. */
class ShipAlertHudTest {

    @Test
    void shortAlertsKeepThePanelAsItWas() {
        assertEquals(ShipAlertHud.WIDTH, ShipAlertHud.width(120, 960));
        assertEquals(ShipAlertHud.WIDTH, ShipAlertHud.width(0, 960));
    }

    @Test
    void aLongAlertIsShownWhole() {
        assertEquals(290, ShipAlertHud.width(290, 960));
        assertEquals(ShipAlertHud.MOST, ShipAlertHud.width(900, 960));
    }

    @Test
    void itStaysClearOfTheWarpStripAndOnTheScreen() {
        int width = ShipAlertHud.width(900, 854);
        assertTrue(854 - 6 - width >= 854 / 2 + 125, "" + width);
        assertEquals(ShipAlertHud.WIDTH, ShipAlertHud.width(900, 640), "no narrower than it always was");
        assertEquals(188, ShipAlertHud.width(900, 200));
    }
}
