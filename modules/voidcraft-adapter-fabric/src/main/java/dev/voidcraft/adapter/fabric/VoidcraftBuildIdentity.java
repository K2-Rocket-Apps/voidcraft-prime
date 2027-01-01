package dev.voidcraft.adapter.fabric;

import net.fabricmc.loader.api.FabricLoader;

/** Identifies the loaded mod artifact for diagnostics and the login handshake. */
public final class VoidcraftBuildIdentity {
    private VoidcraftBuildIdentity() {}

    /** Fixed by the mod descriptor in the installed jar. Tests outside Fabric use the default binding. */
    public static boolean ownEngine() {
        return FabricLoader.getInstance().getModContainer("voidcraft").map(container -> {
            var choice = container.getMetadata().getCustomValue("voidcraft:engine");
            if (choice == null) {
                throw new IllegalStateException("This build has no ship engine choice");
            }
            return switch (choice.getAsString()) {
                case "own" -> true;
                case "old" -> false;
                default -> throw new IllegalStateException("Unrecognized ship engine in this build");
            };
        }).orElse(false);
    }

    public static String current() {
        return FabricLoader.getInstance().getModContainer("voidcraft")
                .orElseThrow(() -> new IllegalStateException("Fabric has not loaded Voidcraft"))
                .getMetadata().getVersion().getFriendlyString();
    }
}
