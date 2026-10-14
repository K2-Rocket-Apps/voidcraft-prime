package dev.voidcraft.adapter.fabric.client.seat.holo;

import com.mojang.blaze3d.platform.Window;
import dev.voidcraft.adapter.fabric.client.sensor.HullSilhouetteClientState;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.hud.OverlayContact;
import dev.voidcraft.client.hud.OverlayContacts;
import dev.voidcraft.client.hud.TacticalOverlay;
import dev.voidcraft.client.tactical.TargetViewportCaption;
import dev.voidcraft.contract.sensor.ScienceProjection;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

/**
 * The designated target as a turning hologram in a rectangle of a screen: the Tactical console's target viewport (plan
 * Phase 4b, Tactical v3), drawn with the seat HUD's own pen so the two read alike.
 *
 * <p>Everything drawn is a field of the report it is given. The contact's disclosed exterior shell is drawn once the
 * server has sent one and that report still carries the field (ADR-0130, {@link HullSilhouetteClientState#shown});
 * until then the class glyph is drawn, and the caption says the shape is not resolved. The colour is the disclosed
 * relation's, the size the disclosed size band's, and no orientation is drawn because none is disclosed: the model
 * turns about its own vertical. With no designated contact the projector is empty.
 */
public final class TargetProjector {

    private TargetProjector() {
    }

    /**
     * Draws the projector and says what it showed; the caller draws the caption ({@link TargetViewportCaption#key})
     * in its own type, so it matches the rest of the screen. Everything is clipped to the rectangle.
     *
     * @param graphics the screen's graphics
     * @param font the client's font
     * @param window the game window, for whole-pixel lines
     * @param x0 the rectangle's left edge, GUI pixels
     * @param y0 its top
     * @param x1 its right edge
     * @param y1 its bottom
     * @param report this seat's own Science report
     * @param stale whether that report is older than its refresh
     * @param accessibility the client's accessibility settings
     * @param nowMs the client's clock, for the turn
     * @return what was drawn
     */
    public static TargetViewportCaption draw(GuiGraphics graphics, Font font, Window window, int x0, int y0, int x1,
            int y1, Optional<ScienceProjection> report, boolean stale, AccessibilityConfig accessibility,
            long nowMs) {
        Objects.requireNonNull(report, "report");
        Optional<OverlayContact> selected = report.flatMap(r -> OverlayContacts.of(r).contacts().stream()
                .filter(OverlayContact::selected).findFirst());
        Optional<HullSilhouetteClientState.Shell> shell = selected.flatMap(
                contact -> HullSilhouetteClientState.shown(contact.token(), report));
        TargetViewportCaption caption = TargetViewportCaption.of(report.isPresent(),
                report.flatMap(ScienceProjection::solution).isPresent(), selected.isPresent(), shell.isPresent());
        boolean still = accessibility.motionReduced();
        HudInk ink = new HudInk(graphics, font, window);
        double cx = (x0 + x1) / 2.0;
        double cy = (y0 + y1) / 2.0;
        double room = Math.min(x1 - x0, y1 - y0) / 2.0;
        graphics.enableScissor(x0, y0, x1, y1);
        ink.begin();
        try {
            ink.frame(x0, y0, x1, y1, Math.min(8.0, room * 0.1), 1.0, 0.8, HudInk.INK);
            if (!caption.drawsContact()) {
                double r = room * 0.3;
                for (int i = 0; i < 4; i++) {
                    double a0 = i * Math.PI / 2.0 + (still ? 0.0 : nowMs / 1800.0);
                    ink.arc(cx, cy, r, a0, a0 + 0.6, HudInk.DIM, 0.6);
                }
            } else {
                OverlayContact contact = selected.orElseThrow();
                int rgb = ConsolePalette.stateArgb(TacticalOverlay.colourStateOf(contact.relation().orElse(null)),
                        accessibility) & 0xFFFFFF;
                // Sized by the disclosed size band; with none disclosed, a middling size, which claims nothing. The
                // model is scaled to half its longest side, and a boxy hull turned 45 degrees reaches about 1.5 times
                // that, so the largest band still fits the rectangle.
                double scale = contact.sized() && contact.sizeBucketCount() > 1
                        ? 0.55 + 0.45 * contact.sizeBucket() / (double) (contact.sizeBucketCount() - 1) : 0.75;
                double half = room * 0.62 * scale;
                double spin = still ? 0.6 : nowMs / 2600.0;
                double strength = stale ? 0.45 : 0.95;
                if (caption == TargetViewportCaption.SHAPE) {
                    SilhouetteHologram.draw(ink, cx, cy, half, spin, rgb, strength, shell.orElseThrow().outline());
                } else {
                    TargetHologram.draw(ink, cx, cy, half, spin, rgb, strength);
                }
                // The projector's ground ring under it.
                ink.ellipse(cx, cy + half * 0.62, half * 0.8, half * 0.16, rgb, 0.3);
            }
        } finally {
            ink.end();
            graphics.disableScissor();
        }
        return caption;
    }
}
