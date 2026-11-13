package dev.voidcraft.adapter.fabric;

import net.fabricmc.loader.api.FabricLoader;

/** Identifies the loaded mod artifact for diagnostics and the login handshake. */
public final class VoidcraftBuildIdentity {
    private VoidcraftBuildIdentity() {}

    public static String current() {
        return FabricLoader.getInstance().getModContainer("voidcraft")
                .orElseThrow(() -> new IllegalStateException("Fabric has not loaded Voidcraft"))
                .getMetadata().getVersion().getFriendlyString();
    }
}
