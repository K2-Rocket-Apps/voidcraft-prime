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
    void besideTheWarpStripItIsClearOfItAndElseUnderIt() {
        for (int screen = 640; screen <= 1280; screen++) {
            for (int widest = 0; widest <= 400; widest += 5) {
                int left = screen - 6 - ShipAlertHud.width(widest, screen);
                boolean wide = ShipAlertHud.width(widest, screen) > ShipAlertHud.WIDTH;
                if (wide && ShipAlertHud.top(widest, screen) < ShipAlertHud.STRIP_BOTTOM) {
                    assertTrue(left >= screen / 2 + 130, widest + " on " + screen);
                }
            }
        }
    }

    @Test
    void theBreachAlertIsWholeInASixteenHundredWindow() {
        // 30 Dec, live: 800 GUI pixels wide, the alert needs about 315 and was cut at 269.
        assertEquals(315, ShipAlertHud.width(315, 800));
        assertEquals(ShipAlertHud.STRIP_BOTTOM, ShipAlertHud.top(315, 800));
        assertEquals(6, ShipAlertHud.top(150, 800), "a short one stays in the corner");
        assertEquals(188, ShipAlertHud.width(900, 200), "never off the screen");
    }
}
