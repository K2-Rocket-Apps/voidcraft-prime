package dev.voidcraft.adapter.fabric.client.scenario;

import dev.voidcraft.adapter.fabric.scenario.ScenarioCaptionPacket;
import dev.voidcraft.client.scenario.ScenarioCaptions;
import dev.voidcraft.contract.scenario.ScenarioCaption;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Receives {@code voidcraft:scenario_caption} into {@link #captions()}, which a screen draws from (chasestage). Nothing
 * is drawn here.
 */
public final class ScenarioCaptionClient {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/scenario");
    private static final ScenarioCaptions CAPTIONS = new ScenarioCaptions();

    private ScenarioCaptionClient() {
    }

    /** @return the caption the picture shows, read on the render thread with {@code System.nanoTime()} */
    public static ScenarioCaptions captions() {
        return CAPTIONS;
    }

    /** Called once from the client entry point. */
    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(ScenarioCaptionPacket.CHANNEL, (client, handler, buf, sender) -> {
            ScenarioCaption caption;
            try {
                caption = ScenarioCaptionPacket.read(buf);
            } catch (RuntimeException malformed) {
                LOGGER.warn("Rejected a malformed scenario caption", malformed);
                return;
            }
            client.execute(() -> CAPTIONS.accept(caption, System.nanoTime()));
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(CAPTIONS::clear));
    }
}
