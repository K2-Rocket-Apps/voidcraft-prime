package dev.voidcraft.adapter.fabric.client.atmosphere;

import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.shield.ShieldImpactClientState;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.atmosphere.DecompressionHudPresentation;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.AlertPalette;
import dev.voidcraft.contract.atmosphere.BulkheadProjection;
import dev.voidcraft.contract.atmosphere.DecompressionShipProjection;
import dev.voidcraft.contract.atmosphere.DecompressionSourceProjection;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import org.joml.Matrix4dc;
import org.joml.Vector3d;

/**
 * A player's own decompression survival readout: whether their own ship is venting near them, how
 * severe it reads, and which way to walk to reach the nearest active breach.
 *
 * <p>Every value drawn here is one this player's own client already received in {@link
 * DecompressionClientState}, joined only with this player's own position and the struck ship's own
 * render transform — nothing is computed about the breach itself, matching {@code
 * ShieldImpactHud}'s own split between decoding and presentation.
 *
 * <p>Text is the primary indicator, per {@link AccessibilityConfig#textAlternatives()}: the
 * directional cue is an arrow glyph plus a distance and bearing in degrees, never colour alone, and
 * {@link AlertPalette} supplies the severity colour so a colour-safe viewer sees the same ramp the
 * rest of the bridge uses.
 */
public final class DecompressionHud {

    /**
     * How far, in blocks, an active breach must be from the player before this HUD treats it as
     * "the compartment the player is standing in". {@code DecompressionSourceProjection} carries
     * no compartment identity (ADR-0003), so proximity to the nearest breach on the player's own
     * ship is the closest presentation-layer stand-in for "my compartment is breached" available
     * from committed client state.
     */
    private static final double NEARBY_BREACH_RADIUS_BLOCKS = 32.0;

    private static final int LINE_HEIGHT = 10;

    private DecompressionHud() {
    }

    /** Registers the HUD overlay. Called once at client start. */
    public static void registerAll() {
        HudRenderCallback.EVENT.register(DecompressionHud::render);
    }

    private static void render(GuiGraphics graphics, float tickDelta) {
        Minecraft client = Minecraft.getInstance();
        Player player = client.player;
        if (player == null || client.options.hideGui || client.level == null) {
            return;
        }
        Optional<Long> aboard = ShieldImpactClientState.aboard(player);
        if (aboard.isEmpty()) {
            return;
        }
        long shipId = aboard.get();
        Optional<DecompressionShipProjection> state = DecompressionClientState.state(shipId);
        if (state.isEmpty() || !state.get().available()) {
            return;
        }
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        int x = 6;
        int y = graphics.guiHeight() / 2 - LINE_HEIGHT * 2;

        if (!state.get().sources().isEmpty()) {
            Optional<Matrix4dc> transform = VsClientShipTransforms.renderShipToWorld(client.level, shipId);
            if (transform.isPresent()) {
                List<DecompressionHudPresentation.Breach> breaches =
                        worldBreaches(state.get().sources(), transform.get());
                Optional<DecompressionHudPresentation.NearestBreach> nearest =
                        DecompressionHudPresentation.nearest(breaches, player.getX(), player.getY(), player.getZ());
                if (nearest.isPresent() && nearest.get().distanceBlocks() <= NEARBY_BREACH_RADIUS_BLOCKS) {
                    DecompressionHudPresentation.NearestBreach live = nearest.get();
                    int alertLevel = DecompressionHudPresentation.alertLevelOrdinal(live.breach().severity());
                    int color = AlertPalette.levelArgb(alertLevel, accessibility);

                    Component warning = Component.translatable(
                            "voidcraft.decompression.warning",
                            Math.round(live.breach().severity() * 100.0));
                    graphics.drawString(client.font, warning, x, y, color, true);
                    y += LINE_HEIGHT;

                    double bearing = DecompressionHudPresentation.bearingDegrees(
                            player.getYRot(), player.getX(), player.getZ(),
                            live.breach().worldX(), live.breach().worldZ());
                    Component cue = Component.translatable(
                            "voidcraft.decompression.cue",
                            arrowGlyph(bearing),
                            Math.round(live.distanceBlocks()),
                            Math.round(bearing));
                    graphics.drawString(client.font, cue, x, y, color, true);
                    y += LINE_HEIGHT;
                }
            }
        }

        // A hazardous bulkhead is its own survival concern independent of whether the player also
        // happens to be standing near an active breach right now, so it is checked unconditionally
        // rather than gated behind the nearby-breach cue above.
        Optional<BulkheadProjection> hazardBulkhead = nearestHazardBulkhead(state.get().bulkheads());
        if (hazardBulkhead.isPresent()) {
            int bulkheadLevel = DecompressionHudPresentation.bulkheadAlertOrdinal(
                    hazardBulkhead.get().open(), hazardBulkhead.get().outcome());
            Component bulkheadLine = Component.translatable(
                    hazardBulkhead.get().open()
                            ? "voidcraft.decompression.bulkhead_open"
                            : "voidcraft.decompression.bulkhead_sealed_hazard",
                    hazardBulkhead.get().outcome());
            graphics.drawString(
                    client.font, bulkheadLine, x, y, AlertPalette.levelArgb(bulkheadLevel, accessibility), true);
        }
    }

    private static List<DecompressionHudPresentation.Breach> worldBreaches(
            List<DecompressionSourceProjection> sources, Matrix4dc shipToWorld) {
        List<DecompressionHudPresentation.Breach> breaches = new ArrayList<>(sources.size());
        for (int i = 0; i < sources.size(); i++) {
            DecompressionSourceProjection source = sources.get(i);
            Vector3d world = shipToWorld.transformPosition(
                    new Vector3d(source.cellX() + 0.5, source.cellY() + 0.5, source.cellZ() + 0.5));
            breaches.add(new DecompressionHudPresentation.Breach(
                    i, world.x, world.y, world.z, source.severity(), source.vacuum()));
        }
        return breaches;
    }

    /** The most severe non-nominal bulkhead, so the HUD flags the one worth a crew's attention. */
    private static Optional<BulkheadProjection> nearestHazardBulkhead(List<BulkheadProjection> bulkheads) {
        BulkheadProjection worst = null;
        int worstLevel = -1;
        for (BulkheadProjection bulkhead : bulkheads) {
            int level = DecompressionHudPresentation.bulkheadAlertOrdinal(bulkhead.open(), bulkhead.outcome());
            if (level > 0 && level > worstLevel) {
                worstLevel = level;
                worst = bulkhead;
            }
        }
        return Optional.ofNullable(worst);
    }

    /**
     * An eight-way compass arrow for a signed bearing, the primary (non-colour) half of the
     * directional cue.
     */
    private static String arrowGlyph(double bearingDegrees) {
        String[] arrows = {"↑", "↗", "→", "↘", "↓", "↙", "←", "↖"};
        int sector = (int) Math.round(bearingDegrees / 45.0);
        int index = ((sector % 8) + 8) % 8;
        return arrows[index];
    }
}
