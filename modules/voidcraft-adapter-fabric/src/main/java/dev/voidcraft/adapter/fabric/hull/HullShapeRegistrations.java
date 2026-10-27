package dev.voidcraft.adapter.fabric.hull;

import net.fabricmc.fabric.api.item.v1.FabricItemSettings;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;

/** Registers the sculpted hull's blocks: sloped plating and canopy glass. */
public final class HullShapeRegistrations {

    public static final HullSlopeBlock HULL_SLOPE_BLOCK = new HullSlopeBlock(plating(), false, false);
    public static final HullSlopeBlock HULL_SLOPE_INVERTED_BLOCK = new HullSlopeBlock(plating(), true, false);
    public static final CanopyGlassBlock CANOPY_GLASS_BLOCK = new CanopyGlassBlock(glass());
    public static final HullSlopeBlock CANOPY_SLOPE_BLOCK = new HullSlopeBlock(glass(), false, true);

    private HullShapeRegistrations() {
    }

    /** Registers every block and its item exactly once at common initialization. */
    public static void registerAll() {
        register(HullShapeIds.HULL_SLOPE, HULL_SLOPE_BLOCK);
        register(HullShapeIds.HULL_SLOPE_INVERTED, HULL_SLOPE_INVERTED_BLOCK);
        register(HullShapeIds.CANOPY_GLASS, CANOPY_GLASS_BLOCK);
        register(HullShapeIds.CANOPY_SLOPE, CANOPY_SLOPE_BLOCK);
    }

    private static void register(ResourceLocation id, Block block) {
        Registry.register(BuiltInRegistries.BLOCK, id, block);
        Registry.register(BuiltInRegistries.ITEM, id, new BlockItem(block, new FabricItemSettings()));
    }

    /** Hull plating's own properties, so a bevel is as tough as the plate it replaces. */
    private static BlockBehaviour.Properties plating() {
        return BlockBehaviour.Properties.of().mapColor(MapColor.METAL).strength(5.0f, 12.0f).sound(SoundType.METAL)
                .requiresCorrectToolForDrops().noOcclusion();
    }

    private static BlockBehaviour.Properties glass() {
        return BlockBehaviour.Properties.of().mapColor(MapColor.NONE).strength(3.0f, 9.0f).sound(SoundType.GLASS)
                .noOcclusion().isValidSpawn((state, level, pos, type) -> false)
                .isRedstoneConductor((state, level, pos) -> false).isSuffocating((state, level, pos) -> false)
                .isViewBlocking((state, level, pos) -> false);
    }
}
