package dev.voidcraft.adapter.fabric.client.damage;

import dev.voidcraft.adapter.fabric.client.audio.CombatAudioClient;
import dev.voidcraft.adapter.fabric.client.audio.SoundSetHolder;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.shield.ShieldImpactClientState;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.adapter.fabric.damage.HullImpactPacket;
import dev.voidcraft.client.audio.CombatAudio;
import dev.voidcraft.client.damage.HullImpactEffects;
import dev.voidcraft.client.shield.ShieldImpactAnchors;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import java.util.Optional;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import org.joml.Vector3d;

/**
 * Receives committed hull impacts and turns each into what the client actually draws: a bounded
 * one-shot spark/debris burst at the struck cell, and — only when the payload names one — the
 * station readout of which system was hit.
 *
 * <p>The decode is deliberately defensive, the same discipline {@code ShieldImpactClientNetworking}
 * follows: a region ordinal this client does not have is dropped rather than thrown, so a payload
 * from a newer server produces "draw nothing" rather than a disconnect. It reuses
 * {@link ShieldImpactAnchors#region(int)} for that decode rather than restating the same
 * bounds-checked lookup a second time for the identical enum.
 *
 * <p>Nothing here decides an outcome. Region, position, intensity, and — when present — the struck
 * system are all server-committed values reaching this client exactly as the composition root chose
 * to disclose them; this class only reconstructs and stores them.
 */
public final class HullImpactClientNetworking {

    private HullImpactClientNetworking() {
    }

    /** Registers the impact receiver and the connection-lifetime resets. Called once at start. */
    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(
                HullImpactPacket.CHANNEL,
                (client, handler, buf, responseSender) -> {
                    HullImpactPacket.Payload payload = HullImpactPacket.read(buf);
                    client.execute(() -> apply(client, payload));
                });
        ClientPlayConnectionEvents.JOIN.register(
                (handler, sender, client) -> client.execute(HullImpactClientState::reset));
        ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> client.execute(HullImpactClientState::reset));
    }

    /** How close, in blocks, a hit aboard the viewer's own ship counts as beside them. */
    private static final double NEAR_BLOCKS = 16.0;

    private static void apply(Minecraft client, HullImpactPacket.Payload payload) {
        if (client.level == null) {
            return;
        }
        Optional<ShieldRegion> region = ShieldImpactAnchors.region(payload.regionOrdinal());
        if (region.isEmpty() || !Double.isFinite(payload.localX())
                || !Double.isFinite(payload.localY()) || !Double.isFinite(payload.localZ())) {
            return;
        }
        BlockCell cell = new BlockCell(
                (int) Math.floor(payload.localX()),
                (int) Math.floor(payload.localY()),
                (int) Math.floor(payload.localZ()));
        HullImpactEffects effects = HullImpactClientState.effects();
        long tick = HullImpactClientState.tick();
        boolean kept = effects.accept(payload.shipId(), cell, region.get(), payload.intensity(), tick);
        if (!kept) {
            // The store's own caps refused this one under sustained bombardment; per the issue's
            // own performance section, a client degrades by dropping effects, never by drawing past
            // its bound.
            return;
        }
        HullImpactRenderer.spawnBurst(client, payload.shipId(), cell, region.get(), payload.intensity());
        // The hull's own sound, at the centre of the struck cell where the burst is drawn, through the ship's
        // transform. A ship this client is not drawing has no place to sound from, so it is silent.
        ClientShips.engine().renderShipToWorld(client.level, payload.shipId()).ifPresent(transform -> {
            Vector3d at = transform.transformPosition(
                    new Vector3d(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5));
            var eye = client.gameRenderer.getMainCamera().getPosition();
            boolean aboard = client.player != null && ShieldImpactClientState.aboard(client.player)
                    .filter(ship -> ship == payload.shipId()).isPresent();
            CombatAudio.HullVantage vantage = !aboard ? CombatAudio.HullVantage.OUTSIDE
                    : at.distanceSquared(eye.x, eye.y, eye.z) <= NEAR_BLOCKS * NEAR_BLOCKS
                            ? CombatAudio.HullVantage.ABOARD_NEAR : CombatAudio.HullVantage.ABOARD_FAR;
            CombatAudio.HullSound sound = CombatAudio.hull(
                    payload.intensity(), vantage, AccessibilityHolder.get(), SoundSetHolder.get());
            // A torpedo's leftover that goes off here through the face it broke is heard as the round's own
            // explosion (ADR-0108 Amendment 2): the hull's knock at the same place gives way to it, but only if it
            // really plays. Held until then, the knock is placed through her transform again when it plays.
            var level = client.level;
            dev.voidcraft.adapter.fabric.client.projectile.PunchThroughClientNetworking.knock(payload.shipId(),
                    cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5, tick, () -> {
                        if (Minecraft.getInstance().level != level) {
                            return;
                        }
                        ClientShips.engine().renderShipToWorld(level, payload.shipId()).ifPresent(now ->
                                CombatAudioClient.play(level, sound.atImpact(), now.transformPosition(
                                        new Vector3d(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5))));
                    });
            sound.toViewer().forEach(play -> CombatAudioClient.playToViewer(java.util.Optional.of(play)));
        });
        if (payload.hasSystem()) {
            HullImpactClientState.acceptStationReadout(new HullImpactClientState.StationReadout(
                    payload.shipId(), payload.regionOrdinal(),
                    payload.systemNamespace(), payload.systemPath(), tick));
        }
    }
}
