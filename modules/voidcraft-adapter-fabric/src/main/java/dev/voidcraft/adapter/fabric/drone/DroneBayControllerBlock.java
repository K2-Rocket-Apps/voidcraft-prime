package dev.voidcraft.adapter.fabric.drone;

import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

/** The solid floor anchor beneath the cradle of an installed repair bay. */
public final class DroneBayControllerBlock extends Block implements EntityBlock {

    public static final DroneBayControllerBlock BLOCK = new DroneBayControllerBlock();
    public static BlockEntityType<DroneBayControllerBlockEntity> type;

    private DroneBayControllerBlock() {
        super(Properties.of().strength(4, 12).sound(SoundType.METAL));
    }

    static void register() {
        ResourceLocation id = new ResourceLocation("voidcraft", "drone_bay_controller");
        Registry.register(BuiltInRegistries.BLOCK, id, BLOCK);
        Registry.register(BuiltInRegistries.ITEM, id, new net.minecraft.world.item.BlockItem(BLOCK,
                new net.minecraft.world.item.Item.Properties()));
        type = Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE, id,
                FabricBlockEntityTypeBuilder.create(DroneBayControllerBlockEntity::new, BLOCK).build());
    }

    @Override
    public DroneBayControllerBlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new DroneBayControllerBlockEntity(pos, state);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }
}
