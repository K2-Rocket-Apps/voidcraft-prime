package dev.voidcraft.adapter.fabric.client.projectile;

import dev.voidcraft.adapter.fabric.client.audio.CombatAudioClient;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.damage.HullImpactClientState;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.adapter.fabric.damage.PunchThroughPacket;
import dev.voidcraft.client.audio.CombatAudio;
import dev.voidcraft.client.audio.ImpactSoundGate;
import dev.voidcraft.model.shield.ShieldHitSource;
import java.util.Optional;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import org.joml.Vector3d;

/**
 * Receives a torpedo or missile that went through the shield face it broke and struck the hull behind it (ADR-0108
 * Amendment 2), and hands it to {@link PunchThroughRenderer} and to the ship's sound.
 *
 * <p>Nothing here decides anything: the server decided that the round was carried, where and how much was left. A
 * payload of another length is dropped as it is read; one with a point that is not finite, a share outside 0 to 1 or a
 * source that is not a torpedo or a missile is dropped on the client thread, before anything is drawn or heard.
 *
 * <p>The sound is the round's own explosion ({@link CombatAudio#punchThrough}), once, at the hull point through the
 * struck ship's transform, quieter the less was left. It is remembered in {@link #sounds()} so the hull impact the
 * server sends just after, for the same hit, does not sound again at the same place.
 */
public final class PunchThroughClientNetworking {

    private static final ImpactSoundGate SOUNDS = new ImpactSoundGate();

    private PunchThroughClientNetworking() {
    }

    /** Registers the receiver and the connection-lifetime resets. Called once at client start. */
    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(
                PunchThroughPacket.CHANNEL,
                (client, handler, buf, responseSender) -> {
                    PunchThroughPacket.Payload payload;
                    try {
                        payload = PunchThroughPacket.read(buf);
                    } catch (IllegalArgumentException otherLayout) {
                        return;
                    }
                    client.execute(() -> apply(client, payload));
                });
        ClientPlayConnectionEvents.JOIN.register(
                (handler, sender, client) -> client.execute(PunchThroughClientNetworking::reset));
        ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> client.execute(PunchThroughClientNetworking::reset));
    }

    /** @return where punch-through sounds went off lately, which the hull impact's own sound gives way to */
    public static ImpactSoundGate sounds() {
        return SOUNDS;
    }

    static void reset() {
        PunchThroughRenderer.live().clear();
        SOUNDS.clear();
    }

    /**
     * Whether a payload may be drawn and heard.
     *
     * @param payload what arrived
     * @return its source, or empty when it is dropped
     */
    static Optional<ShieldHitSource> accepts(PunchThroughPacket.Payload payload) {
        if (!Double.isFinite(payload.strikeX()) || !Double.isFinite(payload.strikeY())
                || !Double.isFinite(payload.strikeZ()) || !Double.isFinite(payload.hullX())
                || !Double.isFinite(payload.hullY()) || !Double.isFinite(payload.hullZ())
                || !(payload.share() >= 0.0f && payload.share() <= 1.0f)) {
            return Optional.empty();
        }
        ShieldHitSource source = ShieldHitSource.fromWireId(payload.sourceWireId());
        return source == ShieldHitSource.TORPEDO || source == ShieldHitSource.MISSILE
                ? Optional.of(source) : Optional.empty();
    }

    private static void apply(Minecraft client, PunchThroughPacket.Payload payload) {
        if (client.level == null) {
            return;
        }
        Optional<ShieldHitSource> source = accepts(payload);
        if (source.isEmpty()) {
            return;
        }
        Vector3d strike = new Vector3d(payload.strikeX(), payload.strikeY(), payload.strikeZ());
        Vector3d hull = new Vector3d(payload.hullX(), payload.hullY(), payload.hullZ());
        PunchThroughRenderer.live().accept(payload.shipId(), strike, hull, payload.share(), source.get(),
                payload.hitId(), PunchThroughRenderer.seconds(1.0f));
        // A ship this client is not drawing has no place to sound from, so it is silent, as her hull impacts are.
        ClientShips.engine().renderShipToWorld(client.level, payload.shipId()).ifPresent(transform -> {
            Vector3d at = transform.transformPosition(new Vector3d(hull));
            CombatAudioClient.play(client.level, CombatAudio.punchThrough(payload.share(), AccessibilityHolder.get()),
                    at);
            SOUNDS.punched(payload.shipId(), hull.x, hull.y, hull.z, HullImpactClientState.tick());
        });
    }
}
