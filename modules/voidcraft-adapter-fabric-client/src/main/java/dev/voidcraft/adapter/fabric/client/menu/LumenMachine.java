package dev.voidcraft.adapter.fabric.client.menu;

import dev.voidcraft.client.lumen.runtime.HardwareProfile;
import dev.voidcraft.client.lumen.runtime.ModelCatalog;
import dev.voidcraft.client.lumen.runtime.Recommendation;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.loader.api.FabricLoader;

/**
 * Which local model this machine is advised to run, and why, for the Local AI page (ADR-0136 D10): the same
 * {@link ModelCatalog#recommend} the runtime marks its recommended model with, read once, off the game's thread, the
 * first time the page asks.
 *
 * <p>The runtime's own interface offers only the summary line and which model is recommended, not the reasons; this
 * reads the machine the way the runtime does. The day the runtime publishes its {@code Recommendation}, this goes.
 */
final class LumenMachine {

    private static volatile Recommendation advice;
    private static volatile boolean asked;

    private LumenMachine() {
    }

    /** @return the advice, once it has been read; empty while it is being read */
    static Optional<Recommendation> recommendation() {
        if (!asked) {
            asked = true;
            CompletableFuture.runAsync(() -> advice = ModelCatalog.recommend(HardwareProfile.probe(
                    FabricLoader.getInstance().getGameDir().resolve("voidcraft").resolve("lumen"))));
        }
        return Optional.ofNullable(advice);
    }
}
