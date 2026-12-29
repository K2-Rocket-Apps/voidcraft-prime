package dev.voidcraft.adapter.fabric.client.warp;

import dev.voidcraft.adapter.fabric.warp.WarpPackets;
import dev.voidcraft.model.warp.Warp;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * ADR-0187: the slipstream chase's channels on the client. Each receiver only stores what the server told it, in the
 * state classes the look reads ({@link #cues()}); it decides nothing and draws nothing.
 */
public final class WarpChaseClient {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/warp-chase");
    private static final WarpBreachCues CUES = new WarpBreachCues();

    private WarpChaseClient() {
    }

    /** @return the break-ins this client's crew were told of; client thread only */
    public static WarpBreachCues cues() {
        return CUES;
    }

    /** Registers the channels. Called once at client start. */
    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(WarpPackets.BREACH, (client, handler, buffer, sender) -> {
            Warp.Breach cue;
            try {
                cue = WarpPackets.readBreach(buffer);
            } catch (RuntimeException malformed) {
                LOGGER.warn("Rejected a malformed warp breach cue", malformed);
                return;
            }
            long arrived = System.nanoTime();
            client.execute(() -> {
                if (client.getConnection() != handler) {
                    return;
                }
                LOGGER.info("WARP-CLIENT breach stage={} role={} host={} guest={} side={} in={}", cue.stage(),
                        cue.role(), cue.host(), cue.guest(), cue.side(), cue.tearInTicks());
                CUES.told(cue, arrived);
            });
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(CUES::clear));
    }
}
