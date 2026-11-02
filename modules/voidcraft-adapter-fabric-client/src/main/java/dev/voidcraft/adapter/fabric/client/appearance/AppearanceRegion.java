package dev.voidcraft.adapter.fabric.client.appearance;

import net.minecraft.core.BlockPos;

/** What the chunk-mesh region mixin adds to a region: whether a cell in it is drawn as something else. */
public interface AppearanceRegion {

    /**
     * @param pos a cell in the region
     * @return whether it is restyled or previewed
     */
    boolean voidcraft$restyled(BlockPos pos);
}
