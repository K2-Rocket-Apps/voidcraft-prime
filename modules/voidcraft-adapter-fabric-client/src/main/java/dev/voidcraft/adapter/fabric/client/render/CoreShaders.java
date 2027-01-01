package dev.voidcraft.adapter.fabric.client.render;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.rendering.v1.CoreShaderRegistrationCallback;
import net.fabricmc.fabric.api.client.rendering.v1.CoreShaderRegistrationCallback.RegistrationContext;

/**
 * Registers the mod's core shaders, each once a load.
 *
 * <p>Fabric's callback (fabric-rendering-v1 3.0.9) hooks in behind every {@code List.add} of the game's shader list,
 * so it is called once for each of the game's own shaders, about 59 times a load. Whoever registers there directly has
 * every shader compiled as often, and only the last of them is ever used. Render thread only.
 */
public final class CoreShaders {

    private static final CoreShaders GAME = new CoreShaders();

    private final List<CoreShaderRegistrationCallback> sources = new ArrayList<>();
    private boolean wanted = true;

    CoreShaders() {
    }

    /**
     * Adds shaders to every load from now on.
     *
     * @param source registers them; called once a load
     */
    public static void register(CoreShaderRegistrationCallback source) {
        if (GAME.sources.isEmpty()) {
            CoreShaderRegistrationCallback.EVENT.register(GAME::load);
        }
        GAME.add(source);
    }

    /** The game starts to load its shaders: at its start and at every resource reload. */
    public static void loading() {
        GAME.start();
    }

    void add(CoreShaderRegistrationCallback source) {
        sources.add(source);
    }

    void start() {
        wanted = true;
    }

    void load(RegistrationContext context) throws IOException {
        if (!wanted) {
            return;
        }
        wanted = false;
        for (CoreShaderRegistrationCallback source : sources) {
            source.registerShaders(context);
        }
    }
}
