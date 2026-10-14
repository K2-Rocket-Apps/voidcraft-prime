package dev.voidcraft.adapter.fabric.client.seat.holo;

import com.mojang.blaze3d.platform.Window;
import dev.voidcraft.adapter.fabric.client.sensor.HullSilhouetteClientState;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.hud.OverlayContact;
import dev.voidcraft.client.hud.OverlayContacts;
import dev.voidcraft.client.hud.TacticalOverlay;
import dev.voidcraft.contract.sensor.ScienceProjection;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * The designated target as a turning hologram in a rectangle of a screen: the Tactical console's target viewport (plan
 * Phase 4b, Tactical v3), drawn with the seat HUD's own pen so the two read alike.
 *
 * <p>Everything drawn is a field of the report it is given. The contact's disclosed exterior shell is drawn once the
 * server has sent one and the report still carries the field (ADR-0130, {@link HullSilhouetteClientState#shown});
 * until then the class shape is drawn and labelled a class estimate, never the ship. The colour is the disclosed
 * relation's, the size the disclosed size band's, and no orientation is drawn because none is disclosed: the model
 * turns about its own vertical. With no designated contact the projector is empty.
 */
public final class TargetProjector {

    private TargetProjector() {
    }

    /** What the projector showed, for the caller's own caption or test. */
    public enum Shown {
        /** No contact is designated. */
        NONE,
        /** The class shape: the contact's shell has not been disclosed. */
        CLASS,
        /** The contact's own disclosed exterior shell. */
        SHAPE
    }

    /**
     * @param graphics the screen's graphics
     * @param font the client's font
     * @param window the game window, for whole-pixel lines and text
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
    public static Shown draw(GuiGraphics graphics, Font font, Window window, double x0, double y0, double x1,
            double y1, Optional<ScienceProjection> report, boolean stale, AccessibilityConfig accessibility,
            long nowMs) {
        Objects.requireNonNull(report, "report");
        Optional<OverlayContact> selected = report.flatMap(r -> OverlayContacts.of(r).contacts().stream()
                .filter(OverlayContact::selected).findFirst());
        boolean still = accessibility.motionReduced();
        HudInk ink = new HudInk(graphics, font, window);
        double cx = (x0 + x1) / 2.0;
        double captionY = y1 - ink.line * 1.3;
        double cy = (y0 + captionY) / 2.0;
        double room = Math.min((x1 - x0) / 2.0, (captionY - y0) * 0.75);
        Shown shown;
        int rgb;
        ink.begin();
        try {
            ink.frame(x0, y0, x1, y1, ink.line * 0.6, 1.0, 0.8, HudInk.INK);
            if (selected.isEmpty()) {
                shown = Shown.NONE;
                rgb = HudInk.DIM;
                double r = room * 0.3;
                for (int i = 0; i < 4; i++) {
                    double a0 = i * Math.PI / 2.0 + (still ? 0.0 : nowMs / 1800.0);
                    ink.arc(cx, cy, r, a0, a0 + 0.6, HudInk.DIM, 0.6);
                }
            } else {
                OverlayContact contact = selected.get();
                rgb = ConsolePalette.stateArgb(TacticalOverlay.colourStateOf(contact.relation().orElse(null)),
                        accessibility) & 0xFFFFFF;
                // Sized by the disclosed size band; with none disclosed, a middling size, which claims nothing.
                double scale = contact.sized() && contact.sizeBucketCount() > 1
                        ? 0.55 + 0.45 * contact.sizeBucket() / (double) (contact.sizeBucketCount() - 1) : 0.75;
                double half = room * 0.9 * scale;
                double spin = still ? 0.6 : nowMs / 2600.0;
                double strength = stale ? 0.45 : 0.95;
                Optional<HullSilhouetteClientState.Shell> shell = HullSilhouetteClientState.shown(contact.token());
                if (shell.isPresent()) {
                    shown = Shown.SHAPE;
                    SilhouetteHologram.draw(ink, cx, cy, half, spin, rgb, strength, shell.get().outline());
                } else {
                    shown = Shown.CLASS;
                    TargetHologram.draw(ink, cx, cy, half, spin, rgb, strength);
                }
                // The projector's ground ring under it.
                ink.ellipse(cx, cy + half * 0.62, half * 0.8, half * 0.16, rgb, 0.3);
            }
        } finally {
            ink.end();
        }
        String key = switch (shown) {
            case NONE -> "voidcraft.tactical.target.none";
            case CLASS -> "voidcraft.tactical.target.class";
            case SHAPE -> "voidcraft.tactical.target.shape";
        };
        ink.textCentred(Component.translatable(key), cx, captionY, shown == Shown.NONE ? HudInk.DIM : rgb, 0.9);
        return shown;
    }
}
