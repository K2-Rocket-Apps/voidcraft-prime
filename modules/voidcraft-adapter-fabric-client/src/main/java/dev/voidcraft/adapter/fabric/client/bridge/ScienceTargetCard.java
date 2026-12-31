package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.hud.OverlayKeys;
import dev.voidcraft.client.tactical.TargetPageModel;
import dev.voidcraft.client.tactical.holo.HoloLayout;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * The Science console's target card (Issue #505, ADR-0135 Amendment 3): the designated contact as the Tactical
 * console's Target page draws it, small: its disclosed hull, or the class glyph, turning in its shield shell, then who
 * it is, the lock and its range and closing rate. Every value is the Target page's own fold of this seat's report
 * ({@link TargetPageModel}), so the two consoles cannot disagree.
 */
final class ScienceTargetCard {

    /** The card's width, GUI pixels. */
    static final int WIDTH = 104;

    private static final HoloTank TANK = new HoloTank();
    private static final ClientHoloFrame FRAME = new ClientHoloFrame();
    /** The ship's Tactical target has its own motion and decode, so switching between the two replays nothing. */
    private static final HoloTank SHIP_TANK = new HoloTank();
    private static final ClientHoloFrame SHIP_FRAME = new ClientHoloFrame();
    private static final Selection SEAT_SELECTION = new Selection();
    private static final Selection SHIP_SELECTION = new Selection();

    /** Whether a report has a designated contact, decoded once a report. */
    private static final class Selection {
        private dev.voidcraft.contract.sensor.ScienceProjection decoded;
        private boolean selected;

        boolean in(java.util.Optional<dev.voidcraft.contract.sensor.ScienceProjection> report) {
            dev.voidcraft.contract.sensor.ScienceProjection current = report.orElse(null);
            if (current != decoded) {
                decoded = current;
                selected = current != null && dev.voidcraft.client.hud.OverlayContacts.of(current).contacts()
                        .stream().anyMatch(dev.voidcraft.client.hud.OverlayContact::selected);
            }
            return selected;
        }
    }

    /**
     * Which target the card shows, if any: this Science seat's own designation when it holds one, otherwise the
     * ship's Tactical target as the crew aboard are sent it (ADR-0066), so the officer sees what Tactical is aiming at.
     *
     * @param minecraft the client
     * @return the card's source, empty when there is no target to show
     */
    static java.util.Optional<ClientHoloFrame.Source> source(Minecraft minecraft) {
        if (SEAT_SELECTION.in(dev.voidcraft.adapter.fabric.client.sensor.ScienceClientState.current())) {
            return java.util.Optional.of(ClientHoloFrame.Source.SEAT);
        }
        java.util.Optional<Long> ship = minecraft.player == null ? java.util.Optional.empty()
                : ClientShips.engine().shipCarrying(minecraft.player);
        if (SHIP_SELECTION.in(ClientHoloFrame.shipPicture(ship))) {
            return java.util.Optional.of(ClientHoloFrame.Source.SHIP_TACTICAL);
        }
        return java.util.Optional.empty();
    }

    private ScienceTargetCard() {
    }

    /**
     * @param graphics the console's graphics, in GUI pixels
     * @param minecraft the client
     * @param x the card's left edge
     * @param y its top edge
     * @param height its height
     * @param config the viewer's settings
     * @param source whose target, from {@link #source}
     */
    static void draw(GuiGraphics graphics, Minecraft minecraft, int x, int y, int height, AccessibilityConfig config,
            ClientHoloFrame.Source source) {
        double unit = minecraft.getWindow().getGuiScale();
        boolean seat = source == ClientHoloFrame.Source.SEAT;
        HoloTank tank = seat ? TANK : SHIP_TANK;
        TacticalHoloFrame f = (seat ? FRAME : SHIP_FRAME).gather(graphics, minecraft, unit, config, tank,
                ClientHoloFrame.Uses.TARGET_CARD, source);
        HoloPen pen = f.pen;
        try {
            pen.panel(x, y, WIDTH, height, Component.translatable(seat ? "voidcraft.tactical.holo.target"
                    : "voidcraft.tactical.holo.science.tactical_target"), HoloPen.VIOLET);
            int lines = f.designated == null ? 0 : 3;
            int lineHeight = 10;
            HoloLayout.Box picture = new HoloLayout.Box(x + 2, y + 11, WIDTH - 4,
                    Math.max(24, height - 13 - lines * lineHeight));
            // Tactical's numbers are Tactical's own: its target is drawn as its class glyph and named by its relation,
            // never by a number or a hull this seat would look up under a different contact.
            HoloTargetPage.hologram(tank, 0.0, f, picture, false, seat);
            if (f.designated != null) {
                int textX = x + 5;
                int textY = picture.bottom() + 1;
                int rgb = f.relationRgb(f.designated.relation().orElse(null));
                Component relation = Component.translatable(OverlayKeys.relationKey(
                        f.designated.relation().orElse(null)));
                pen.fitted(seat ? Component.empty().append(TacticalHoloFrame.tokenLabel(f.designated)).append(" ")
                        .append(relation) : relation, textX, textY, WIDTH - 10, rgb, HoloPen.LEFT);
                pen.fitted(f.lockWord(), textX, textY + lineHeight, WIDTH - 10, f.lockRgb(), HoloPen.LEFT);
                TargetPageModel.Readings readings = f.target.readings();
                pen.fitted(Component.empty().append(f.brief(readings.range())).append("  ")
                        .append(f.brief(readings.closing())), textX, textY + lineHeight * 2, WIDTH - 10,
                        HoloPen.TEXT, HoloPen.LEFT);
            }
            pen.flushText();
        } finally {
            pen.reset();
        }
    }
}
