package dev.voidcraft.adapter.fabric.client;

import net.fabricmc.api.ClientModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Client entry point.
 *
 * <p>This class lives in the client source set, so Fabric Loom keeps it out of
 * the dedicated server's classpath rather than relying on a runtime environment
 * check. That separation is the point of the file: ADR-0002 split the Fabric
 * transport into server and client modules precisely so a client-only type
 * cannot be classloaded by a dedicated server, and the headless server smoke run
 * is what proves the split holds.</p>
 *
 * <p>ADR-0002 forbids this module {@code net.minecraft.server}. It decodes and
 * encodes client-side transport; it does not decide outcomes.</p>
 */
public final class VoidcraftClientBootstrap implements ClientModInitializer {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/client");

    @Override
    public void onInitializeClient() {
        LOGGER.info("Voidcraft Prime baseline initialised on the client entry point. "
                + "No renderer, HUD, or console is registered at this milestone.");
    }
}
