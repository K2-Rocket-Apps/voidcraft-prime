package dev.voidcraft.adapter.fabric.client.projectile;

import dev.voidcraft.adapter.fabric.client.audio.CombatAudioClient;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.damage.HullImpactClientState;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.adapter.fabric.damage.PunchThroughPacket;
import dev.voidcraft.client.audio.CombatAudio;
import dev.voidcraft.client.audio.PunchThroughSounds;
import dev.voidcraft.model.shield.ShieldHitSource;
import java.util.Optional;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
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
 * struck ship's transform, quieter the less was left. It is held ({@link PunchThroughSounds}) until the jet reaches
 * the hull, one to four ticks at normal speed, counted on the picture's own clock from the picture's own start, so
 * that it bursts with the picture under {@code /voidcraftdev timescale} too. So it follows the round's own explosion
 * on the bubble rather than being refused that cue's one-a-tick budget. The hull impact the server sends just after,
 * for the same hit, hands its knock to {@link #knock}: it gives way only to an explosion that really plays, and plays
 * when that one is refused, so a carried hit is never silent at her hull.
 */
public final class PunchThroughClientNetworking {

    private static final PunchThroughSounds WAITING = new PunchThroughSounds();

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
        ClientTickEvents.END_CLIENT_TICK.register(PunchThroughClientNetworking::playDue);
        ClientPlayConnectionEvents.JOIN.register(
                (handler, sender, client) -> client.execute(PunchThroughClientNetworking::reset));
        ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> client.execute(PunchThroughClientNetworking::reset));
    }

    /**
     * A hull impact's knock, which gives way to a punch-through's explosion at the same place if that one plays.
     *
     * @param ship the struck ship's id
     * @param x the struck point, her own space
     * @param y the point's y
     * @param z the point's z
     * @param tick the client tick
     * @param knock plays the knock
     */
    public static void knock(long ship, double x, double y, double z, long tick, Runnable knock) {
        if (!WAITING.knock(ship, x, y, z, tick, knock)) {
            knock.run();
        }
    }

    static void reset() {
        PunchThroughRenderer.live().clear();
        WAITING.clear();
    }

    private static void playDue(Minecraft client) {
        if (client.level == null) {
            return;
        }
        WAITING.due(HullImpactClientState.tick(), heardBy(), due -> ClientShips.engine()
                // A ship this client is not drawing has no place to sound from, so it is silent, as her hull
                // impacts are.
                .renderShipToWorld(client.level, due.ship())
                .map(transform -> CombatAudioClient.play(client.level,
                        CombatAudio.punchThrough(due.share(), AccessibilityHolder.get()),
                        transform.transformPosition(new Vector3d(due.x(), due.y(), due.z()))))
                .orElse(false));
    }

    /**
     * The picture's clock as a punch-through is told, in the tick's tasks: where the frames after this tick begin.
     * The picture and the sound both start from it.
     *
     * @return seconds
     */
    static double told() {
        return PunchThroughRenderer.seconds(1.0f);
    }

    /**
     * The picture's clock at the end of the frames that follow this tick, asked at the end of the tick before the
     * clocks advance (this receiver registers before the client bootstrap's clock handler): where they begin plus one
     * client tick at the simulation's timescale (ADR-0059). A burst that falls before it is drawn by those frames, so
     * its sound is played now.
     *
     * @return seconds
     */
    static double heardBy() {
        return told() + ProjectileClientState.timescaleThousandths() / 20_000.0;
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
        double start = told();
        PunchThroughRenderer.live().accept(payload.shipId(), strike, hull, payload.share(), source.get(),
                payload.hitId(), start);
        WAITING.queue(payload.shipId(), hull.x, hull.y, hull.z, payload.share(), HullImpactClientState.tick(), start,
                PunchThroughSounds.travelSeconds(strike.distance(hull)));
    }
}
