package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.client.systems.ShipSystemsClientState;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ShieldImpactPalette;
import dev.voidcraft.client.schematic.DisplayTransition;
import dev.voidcraft.client.schematic.SystemsDisplayLayout.Rect;
import dev.voidcraft.client.schematic.SystemsDisplayMode;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.model.shield.ShieldColour;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

/**
 * The seated pilot's own-ship hologram on the screen HUD (ADR-0130 Amendment 1): the Master Systems Display's own
 * view of the hull (ADR-0084), its shield bubble charged face by face, and its damage, drawn into a rectangle of the
 * HUD.
 *
 * <p>Nothing here is new: it is {@link ShipSchematicView}, fed the seat's own {@code ship_systems} report exactly as
 * the Captain's console feeds it, in the overview mode, turning slowly. A seat without that report draws the hull
 * alone.
 */
public final class SeatShipSchematic implements AutoCloseable {

    private static final int[] NO_CHARGES = new int[0];

    private final ShipSchematicView view = new ShipSchematicView();
    private final DisplayTransition transition = new DisplayTransition(SystemsDisplayMode.OVERVIEW, 0.75);
    private long lastNanos;

    /**
     * Draws the hologram into a rectangle of the screen.
     *
     * @param graphics the HUD's graphics, in GUI pixels
     * @param minecraft the client
     * @param ship the pilot's ship, by its Valkyrien Skies id
     * @param x the rectangle's left, GUI pixels
     * @param y its top
     * @param width its width
     * @param height its height
     * @param seconds the HUD's clock
     * @param accessibility the viewer's accessibility settings
     * @return false when the client does not hold the ship's blocks yet
     */
    public boolean draw(GuiGraphics graphics, Minecraft minecraft, long ship, int x, int y, int width, int height,
            double seconds, AccessibilityConfig accessibility) {
        long now = System.nanoTime();
        double elapsed = lastNanos == 0L ? 0.0 : Math.min(0.25, (now - lastNanos) / 1.0e9);
        lastNanos = now;
        transition.advance(elapsed, accessibility.motionReduced());
        Optional<ShipSystemsClientState.Received> received = ShipSystemsClientState.received(ship);
        Optional<ShipSystemsProjection> systems = received.map(ShipSystemsClientState.Received::projection);
        int[] shown = received.map(r -> SystemsDisplayPresentation.shownCharges(r.projection(), r.previous(),
                accessibility.motionReduced() ? Double.POSITIVE_INFINITY
                        : (now - r.arrivedNanos()) / 1.0e9)).orElse(NO_CHARGES);
        ShieldColour colour = systems.map(ShipSystemsProjection::shieldColour).orElse(ShieldColour.DEFAULT);
        int bubbleRgb = ShieldImpactPalette.bubbleRgb(accessibility, colour) & 0xFFFFFF;
        Rect rect = new Rect(x, y, width, height);
        ShipSchematicView.Scene scene = new ShipSchematicView.Scene(systems, shown, bubbleRgb, List.of(), seconds,
                transition, accessibility, List.of(), -1, y + height);
        return view.draw(graphics, minecraft, ship, rect, rect, scene);
    }

    @Override
    public void close() {
        view.close();
    }
}
