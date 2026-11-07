package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.sensor.ContactPlot;
import dev.voidcraft.client.sensor.ContactPlotLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Vector3d;

/**
 * The ring of disclosed sensor contacts round a ship's hologram (ADR-0061, plan section 7.1 step 1): each contact the
 * seat's own report places, at its bearing turned into the ship's frame and its banded range, in the Science plot's
 * colours. Shared by the Master Systems Display and the transporter's hologram, which draw it the same way.
 */
public final class ShipContactMarks {

    private ShipContactMarks() {
    }

    /**
     * @param minecraft the client
     * @param shipId the drawn ship, by its Valkyrien Skies id
     * @param plot the seat's contact plot
     * @param accessibility the viewer's settings
     * @return a mark for every contact with a bearing, empty without the ship's transform
     */
    public static List<ShipSchematicView.ContactMark> of(Minecraft minecraft, long shipId, ContactPlot plot,
            AccessibilityConfig accessibility) {
        if (plot.contacts().isEmpty() || minecraft == null || minecraft.level == null) {
            return List.of();
        }
        Optional<Matrix4dc> toWorld = VsClientShipTransforms.renderShipToWorld(minecraft.level, shipId);
        if (toWorld.isEmpty()) {
            return List.of();
        }
        Matrix4d toLocal = new Matrix4d(toWorld.get()).invert();
        List<ShipSchematicView.ContactMark> marks = new ArrayList<>();
        for (ContactPlot.Contact contact : plot.contacts()) {
            if (!drawn(contact)) {
                continue;
            }
            double bearing = Math.toRadians((contact.bearingFromDegrees() + contact.bearingToDegrees()) / 2.0);
            // Clockwise from north: north is -Z in the world, east is +X.
            Vector3d local = toLocal.transformDirection(new Vector3d(Math.sin(bearing), 0.0, -Math.cos(bearing)));
            double span = Math.toRadians(contact.bearingToDegrees() - contact.bearingFromDegrees());
            double range = contact.placement() == ContactPlot.Placement.PLOTTED
                    ? (contact.rangeFrom() + contact.rangeTo()) / 2.0 : 1.0;
            int colour = ContactPlotLayout.colourOf(contact, accessibility);
            int alpha = (int) Math.round(((colour >>> 24) & 0xFF) * Math.max(0.3, contact.fade()));
            long degrees = Math.round((contact.bearingFromDegrees() + contact.bearingToDegrees()) / 2.0);
            marks.add(new ShipSchematicView.ContactMark(local.x(), local.z(), span, range,
                    (alpha << 24) | (colour & 0xFFFFFF),
                    Component.translatable("voidcraft.systems.tooltip.contact", degrees), degrees));
        }
        return marks;
    }

    /**
     * @param contact a contact
     * @return whether it has a bearing to draw it at: plotted, or bearing-only
     */
    public static boolean drawn(ContactPlot.Contact contact) {
        return contact.placement() == ContactPlot.Placement.PLOTTED
                || contact.placement() == ContactPlot.Placement.BEARING_ONLY;
    }
}
