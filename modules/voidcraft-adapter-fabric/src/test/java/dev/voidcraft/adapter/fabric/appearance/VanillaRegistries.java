package dev.voidcraft.adapter.fabric.appearance;

import java.io.PrintStream;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;

/**
 * Boots Minecraft's built-in registries once for the appearance tests, so they can use real vanilla blocks.
 *
 * <p>It lives in this module's tests because booting goes through {@code net.minecraft.server.Bootstrap}, which the
 * client modules may not name (ADR-0002); the client's appearance tests call it across their approved edge to this
 * module.
 */
public final class VanillaRegistries {

    private VanillaRegistries() {
    }

    /** Boots the registries, keeping the console streams Minecraft would otherwise redirect. */
    public static void bootstrap() {
        PrintStream out = System.out;
        PrintStream err = System.err;
        try {
            SharedConstants.tryDetectVersion();
            Bootstrap.bootStrap();
        } finally {
            System.setOut(out);
            System.setErr(err);
        }
    }
}
