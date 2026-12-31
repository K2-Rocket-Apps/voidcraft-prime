package dev.voidcraft.adapter.fabric.client.alert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.client.sensor.HudLayout;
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
        for (int guiScale = 1; guiScale <= 6; guiScale++) {
            // The panel is drawn at the HUD's own scale, the strip at the game's: they are compared in the game's.
            float factor = HudLayout.scale(guiScale);
            for (int gui = 427; gui <= 1280; gui++) {
                int screen = (int) Math.floor(gui / factor);
                for (int widest = 0; widest <= 400; widest += 5) {
                    int width = ShipAlertHud.width(widest, screen);
                    double left = (screen - 6 - width) * factor;
                    double top = ShipAlertHud.top(widest, screen, factor, true) * factor;
                    assertTrue(left >= gui / 2.0 + 130 || top >= ShipAlertHud.STRIP_BOTTOM - 1,
                            widest + " on " + gui + " at GUI scale " + guiScale);
                    assertEquals(6, ShipAlertHud.top(widest, screen, factor, false), "no strip, so the corner");
                }
            }
        }
    }

    @Test
    void theBreachAlertIsWholeInASixteenHundredWindow() {
        // 30 Dec, live: 800 GUI pixels wide, the alert needs about 315 and was cut at 269.
        assertEquals(315, ShipAlertHud.width(315, 800));
        assertEquals(ShipAlertHud.STRIP_BOTTOM, ShipAlertHud.top(315, 800, 1, true));
        assertEquals(6, ShipAlertHud.top(150, 800, 1, true), "a short one stays in the corner");
        assertEquals(188, ShipAlertHud.width(900, 200), "never off the screen");
    }

    @Test
    void aShortAlertMakesRoomForTheStripInASmallWindow() {
        // 1280x720 and 1366x768 at the scale the game picks: the corner is not wide enough beside the strip.
        assertEquals(ShipAlertHud.STRIP_BOTTOM, ShipAlertHud.top(150, 640, 1, true));
        assertEquals(ShipAlertHud.STRIP_BOTTOM, ShipAlertHud.top(150, 683, 1, true));
        assertEquals(6, ShipAlertHud.top(150, 640, 1, false), "and it stays there when she is not at warp");
    }

    @Test
    void theBreachAlertIsUnderTheStripAtTheScaleAFullScreenPicks() {
        // 1920 wide at GUI scale 4: 480 of the game's pixels, 960 of the panel's, and the strip twice as big in those.
        assertEquals(2 * ShipAlertHud.STRIP_BOTTOM, ShipAlertHud.top(315, 960, 0.5f, true));
    }
}
