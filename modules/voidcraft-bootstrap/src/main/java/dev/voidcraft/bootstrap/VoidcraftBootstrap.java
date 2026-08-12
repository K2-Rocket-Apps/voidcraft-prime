package dev.voidcraft.bootstrap;

import net.fabricmc.api.ModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Composition root for Voidcraft Prime.
 *
 * <p>ADR-0002 Decision D1 makes this module the only one that may see every
 * other module, and in exchange forbids it {@code net.minecraft.network}: it
 * wires collaborators and handles nothing. At the Issue #4 baseline there is
 * nothing to wire yet, so this entry point exists to prove one thing and claims
 * nothing more — that the mod loads on a dedicated server with no gameplay
 * content, no renderer, and no client-only class on the server classpath.</p>
 *
 * <p>The class is deliberately not a registry, a feature flag holder, or a
 * service locator. Wiring arrives with the issue that introduces the first
 * collaborator to wire.</p>
 */
public final class VoidcraftBootstrap implements ModInitializer {

    /** Mod id declared in {@code fabric.mod.json}; the two must not drift apart. */
    public static final String MOD_ID = "voidcraft";

    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitialize() {
        LOGGER.info("Voidcraft Prime baseline initialised on the common entry point. "
                + "No gameplay system is registered at this milestone.");
    }
}
