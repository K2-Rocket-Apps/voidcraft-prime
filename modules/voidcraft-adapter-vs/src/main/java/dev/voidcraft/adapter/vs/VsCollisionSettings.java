package dev.voidcraft.adapter.vs;

import dev.voidcraft.model.collision.CollisionWitness.Engine;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;
import net.fabricmc.loader.api.FabricLoader;

/** Read the pinned engine's launch settings as provenance; the public VS API exposes no active backend query. */
record VsCollisionSettings(Engine engine, long loadFreezeNanos) {
    private static final long MAX_CONFIG_BYTES = 64 * 1024;
    private static final long DEFAULT_LOAD_FREEZE_NANOS = 5_000_000_000L;
    private static final Pattern BACKEND = Pattern.compile("(?m)^\\s*physicsBackend\\s*=\\s*\"(KRUNCH_[A-Z]+)\"\\s*$");
    private static final Pattern FREEZE = Pattern.compile(
            "(?m)^\\s*shipLoadFreezeSeconds\\s*=\\s*(\\d+(?:\\.\\d+)?)\\s*$");

    static VsCollisionSettings read() {
        var loader = FabricLoader.getInstance();
        String version = loader.getModContainer("valkyrienskies")
                .map(mod -> mod.getMetadata().getVersion().getFriendlyString()).orElse("unknown");
        Path file = loader.getConfigDir().resolve("valkyrienskies").resolve("vs-core-server.toml");
        String backend = "unknown";
        long freeze = DEFAULT_LOAD_FREEZE_NANOS;
        try {
            if (Files.isRegularFile(file) && Files.size(file) <= MAX_CONFIG_BYTES) {
                String text = Files.readString(file);
                var configuredBackend = BACKEND.matcher(text);
                if (configuredBackend.find()) {
                    backend = configuredBackend.group(1);
                }
                var configuredFreeze = FREEZE.matcher(text);
                if (configuredFreeze.find()) {
                    freeze = (long) (Double.parseDouble(configuredFreeze.group(1)) * 1_000_000_000L);
                }
            }
        } catch (IOException | NumberFormatException ignored) {
            // Preserve the explicit unknown provenance when the launch config cannot be read.
        }
        return new VsCollisionSettings(new Engine(backend, version), freeze);
    }
}
