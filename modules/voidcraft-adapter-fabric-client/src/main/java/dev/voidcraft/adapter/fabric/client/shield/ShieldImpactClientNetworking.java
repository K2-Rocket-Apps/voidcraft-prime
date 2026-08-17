package dev.voidcraft.adapter.fabric.client.shield;

import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.shield.ShieldImpactPacket;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.shield.ShieldImpactAnchors;
import dev.voidcraft.client.shield.ShieldImpactEffects;
import dev.voidcraft.model.shield.ShieldImpactSeverity;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldSurfaceAnchor;
import java.util.Locale;
import java.util.Optional;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import org.joml.Matrix4dc;
import org.joml.Vector3d;

/**
 * Receives committed shield impacts and turns each into the client-side feedback the viewer
 * actually experiences: a localized exterior ripple, a positional sound, and — when the viewer is
 * aboard the struck ship — a status line.
 *
 * <p>The decode is deliberately defensive. Region and severity arrive as ordinals, so a payload
 * from a newer server naming an enum constant this client does not have is dropped rather than
 * throwing out of the network thread; a client that silently shows nothing is a far better failure
 * than one that disconnects.
 *
 * <p>Nothing here decides an outcome. Severity, region, and the ship-local anchor are all
 * server-committed values; this class rebuilds the exact {@code ShieldSurfaceAnchor} the server
 * computed — from the face basis, which is a pure function of the region, and the face half-extents
 * the payload carries — and hands it to the presentation store unchanged.
 */
public final class ShieldImpactClientNetworking {

    private ShieldImpactClientNetworking() {
    }

    /** Registers the impact receiver and the connection-lifetime resets. Called once at start. */
    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(
                ShieldImpactPacket.CHANNEL,
                (client, handler, buf, responseSender) -> {
                    ShieldImpactPacket.Payload payload = ShieldImpactPacket.read(buf);
                    client.execute(() -> apply(client, payload));
                });
        ClientPlayConnectionEvents.JOIN.register(
                (handler, sender, client) -> ShieldImpactClientState.reset());
        ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> ShieldImpactClientState.reset());
    }

    private static void apply(Minecraft client, ShieldImpactPacket.Payload payload) {
        if (client.level == null) {
            return;
        }
        Optional<ShieldSurfaceAnchor> anchor = ShieldImpactAnchors.rebuild(
                payload.regionOrdinal(),
                payload.localX(),
                payload.localY(),
                payload.localZ(),
                payload.rippleRadiusCapMetres(),
                payload.halfExtentU(),
                payload.halfExtentV());
        Optional<ShieldImpactSeverity> severity =
                ShieldImpactAnchors.severity(payload.severityOrdinal());
        if (anchor.isEmpty() || severity.isEmpty()) {
            return;
        }
        ShieldImpactEffects effects = ShieldImpactClientState.effects();
        Optional<ShieldImpactEffects.ImpactCue> cue = effects.accept(
                payload.shipId(),
                anchor.get(),
                severity.get(),
                payload.collapsed(),
                ShieldImpactClientState.tick(),
                AccessibilityHolder.get());
        cue.ifPresent(present -> announce(client, payload, anchor.get(), present));
    }

    private static void announce(
            Minecraft client,
            ShieldImpactPacket.Payload payload,
            ShieldSurfaceAnchor anchor,
            ShieldImpactEffects.ImpactCue cue) {
        Optional<Matrix4dc> transform =
                VsClientShipTransforms.renderShipToWorld(client.level, payload.shipId());
        if (transform.isPresent() && cue.audioVolume() > 0.0 && client.level != null) {
            Vector3d at = transform.get().transformPosition(new Vector3d(
                    anchor.point().x(), anchor.point().y(), anchor.point().z()));
            client.level.playLocalSound(
                    at.x, at.y, at.z,
                    cue.collapse()
                            ? SoundEvents.BEACON_DEACTIVATE
                            : SoundEvents.SHIELD_BLOCK,
                    SoundSource.BLOCKS,
                    (float) cue.audioVolume(),
                    cue.collapse() ? 0.7f : 1.2f,
                    false);
        }
        if (client.player == null || client.gui == null) {
            return;
        }
        // The text status is the "never colour alone" channel, so it is shown to the crew of the
        // struck ship regardless of every other accessibility setting.
        boolean aboard = ShieldImpactClientState.aboard(client.player)
                .map(id -> id == payload.shipId())
                .orElse(false);
        if (aboard) {
            client.gui.setOverlayMessage(
                    Component.translatable(cue.statusKey())
                            .append(Component.literal(" — "))
                            .append(Component.translatable(regionKey(cue.region()))),
                    false);
        }
    }

    private static String regionKey(ShieldRegion region) {
        return "voidcraft.shields.region." + region.name().toLowerCase(Locale.ROOT);
    }
}
