package dev.voidcraft.adapter.fabric.client.mixin;

import net.minecraft.client.renderer.FogRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * The underwater biome-fog easing state {@code FogRenderer.setupColor} keeps between frames.
 *
 * <p>Underwater, the fog colour eases from the previous biome's water fog to the current one over a
 * few seconds, timed from {@code biomeChangedTime}; out of water, the same call resets all three. The
 * viewscreen's nested level render calls {@code setupColor} from the hull camera, so a hull camera in
 * air reset the player's underwater easing every refresh (and one in water restarted it for another
 * biome). {@code ViewscreenWorldRenderer} saves the three fields before the pass and restores them
 * after, as it does the shader fog colour and range.
 */
@Mixin(FogRenderer.class)
public interface FogRendererAccessor {

    @Accessor("targetBiomeFog")
    static int voidcraft$targetBiomeFog() {
        throw new AssertionError("replaced by the mixin accessor");
    }

    @Accessor("targetBiomeFog")
    static void voidcraft$setTargetBiomeFog(int value) {
        throw new AssertionError("replaced by the mixin accessor");
    }

    @Accessor("previousBiomeFog")
    static int voidcraft$previousBiomeFog() {
        throw new AssertionError("replaced by the mixin accessor");
    }

    @Accessor("previousBiomeFog")
    static void voidcraft$setPreviousBiomeFog(int value) {
        throw new AssertionError("replaced by the mixin accessor");
    }

    @Accessor("biomeChangedTime")
    static long voidcraft$biomeChangedTime() {
        throw new AssertionError("replaced by the mixin accessor");
    }

    @Accessor("biomeChangedTime")
    static void voidcraft$setBiomeChangedTime(long value) {
        throw new AssertionError("replaced by the mixin accessor");
    }
}
