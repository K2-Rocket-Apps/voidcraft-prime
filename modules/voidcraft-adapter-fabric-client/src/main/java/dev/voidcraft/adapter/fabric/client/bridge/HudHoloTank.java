package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.tactical.holo.HoloLayout;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

/**
 * The standing combat HUD's miniature holotank (Issue #505, ADR-0135 Amendment 3): the Tactical console's own
 * holotank, drawn small in the HUD's corner in place of the flat plot, from the same reports the console draws from:
 * this player's Science report and locks, their ship's readiness report and fire results, and the transform this
 * client renders her with. It decides nothing; it gathers what the console's tank reads and hands it the same code.
 *
 * <p>It keeps its own {@link HoloTank}, so its camera swings onto a new designation and its reticle flies and locks
 * as the console's do, independently of whether a console is open.
 */
public final class HudHoloTank {

    private static final HoloTank TANK = new HoloTank();
    private static final ClientHoloFrame FRAME = new ClientHoloFrame();

    private HudHoloTank() {
    }

    /**
     * Draws the tank in a glass panel.
     *
     * @param graphics the HUD's graphics, its pose already in the HUD's own units ({@code HudLayout.push})
     * @param minecraft the client
     * @param x the panel's left edge, HUD units
     * @param y the panel's top edge, HUD units
     * @param size the panel's side, HUD units
     * @param unit real pixels per HUD unit
     * @param config the viewer's settings
     */
    public static void draw(GuiGraphics graphics, Minecraft minecraft, int x, int y, int size, double unit,
            AccessibilityConfig config) {
        TacticalHoloFrame f = FRAME.gather(graphics, minecraft, unit, config, TANK, ClientHoloFrame.Uses.TANK);
        TANK.ease(f);
        HoloPen pen = f.pen;
        try {
            pen.panel(x, y, size, size, null, HoloPen.CYAN);
            HoloBattlespace.tank(TANK, f, new HoloLayout.Box(x + 2, y + 2, size - 4, size - 4), true, 0.0);
            pen.additive();
            HoloBattlespace.corners(pen, new HoloLayout.Box(x, y, size, size));
            // The plane's scale, which steps with the farthest contact, as the console's caption says it.
            // At the legend's size: a caption is half of it on the HUD, too small to read.
            pen.text(TacticalHoloFrame.range(HoloBattlespace.rangeOf(f)), x + 4, y + size - pen.lineHeight() - 3,
                    HoloPen.DIM, HoloPen.LEFT);
            pen.flushText();
        } finally {
            pen.reset();
        }
    }
}
