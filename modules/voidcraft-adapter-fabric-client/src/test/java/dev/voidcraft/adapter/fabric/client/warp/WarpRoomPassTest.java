package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.adapter.fabric.appearance.VanillaRegistries;
import dev.voidcraft.client.warp.WindowLight;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** What the bore's light meets on its way into her rooms. */
class WarpRoomPassTest {

    @BeforeAll
    static void vanillaBlocks() {
        VanillaRegistries.bootstrap();
    }

    private static int kind(Block block, boolean viewport) {
        return WarpRoomPass.kind(block.defaultBlockState(), EmptyBlockGetter.INSTANCE, BlockPos.ZERO, viewport);
    }

    @Test
    @DisplayName("plating stops it, air and glass let it through, and half a block takes some of it")
    void whatAblockIs() {
        assertEquals(WindowLight.SOLID, kind(Blocks.IRON_BLOCK, false));
        assertEquals(WindowLight.OPEN, kind(Blocks.AIR, false));
        assertEquals(WindowLight.OPEN, kind(Blocks.GLASS, false));
        assertEquals(WindowLight.PARTIAL, kind(Blocks.SMOOTH_STONE_SLAB, false));
    }

    @Test
    @DisplayName("light comes in at a viewport panel, although the panel is a full block nobody sees through")
    void lightComesInAtAViewport() {
        assertEquals(WindowLight.OPEN, kind(Blocks.IRON_BLOCK, true));
    }
}
