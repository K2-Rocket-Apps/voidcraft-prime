package dev.voidcraft.adapter.fabric.drone;

import net.fabricmc.fabric.api.item.v1.FabricItemSettings;
import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;

/**
 * Registers the repair drone feature's blocks (ADR-0172, ADR-0173). Stage 2 registers only the GeckoLib
 * proof-of-concept stand; later stages add the drone entities and the authoritative bays here.
 */
public final class RepairDroneRegistrations {

    /** The PoC stand. */
    public static final Block REPAIR_DRONE_POC_BLOCK = new RepairDronePocBlock(BlockBehaviour.Properties.of()
            .mapColor(MapColor.METAL)
            .strength(3.0f, 9.0f)
            .sound(SoundType.METAL)
            .noOcclusion());

    private static BlockEntityType<RepairDronePocBlockEntity> pocBlockEntityType;

    public static final Block BAY_FEED = new Block(BlockBehaviour.Properties.of().mapColor(MapColor.METAL)
            .strength(4, 10).sound(SoundType.METAL));
    public static final Block BAY_LEAF = new dev.voidcraft.adapter.fabric.atmosphere.AtmosphereDoorBlock(
            BlockBehaviour.Properties.of().mapColor(MapColor.METAL).strength(5, 12).sound(SoundType.METAL)
                    .noOcclusion());

    private RepairDroneRegistrations() {
    }

    /** Registers the PoC stand's block, item and block entity type, once. */
    public static void registerAll() {
        Registry.register(BuiltInRegistries.BLOCK, RepairDroneIds.BAY_FEED, BAY_FEED);
        Registry.register(BuiltInRegistries.ITEM, RepairDroneIds.BAY_FEED, new BlockItem(BAY_FEED,
                new FabricItemSettings()));
        Registry.register(BuiltInRegistries.BLOCK, RepairDroneIds.BAY_LEAF, BAY_LEAF);
        Registry.register(BuiltInRegistries.ITEM, RepairDroneIds.BAY_LEAF, new BlockItem(BAY_LEAF,
                new FabricItemSettings()));
        DroneBayControllerBlock.register();
        RepairDroneEntity.register();
        Registry.register(BuiltInRegistries.BLOCK, RepairDroneIds.REPAIR_DRONE_POC, REPAIR_DRONE_POC_BLOCK);
        Registry.register(BuiltInRegistries.ITEM, RepairDroneIds.REPAIR_DRONE_POC,
                new BlockItem(REPAIR_DRONE_POC_BLOCK, new FabricItemSettings()));
        pocBlockEntityType = Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE, RepairDroneIds.REPAIR_DRONE_POC,
                FabricBlockEntityTypeBuilder.create(RepairDronePocBlockEntity::new, REPAIR_DRONE_POC_BLOCK).build());
    }

    /**
     * @return the PoC stand's block entity type
     * @throws IllegalStateException before {@link #registerAll()}
     */
    public static BlockEntityType<RepairDronePocBlockEntity> pocBlockEntityType() {
        if (pocBlockEntityType == null) {
            throw new IllegalStateException("RepairDroneRegistrations.registerAll() has not run");
        }
        return pocBlockEntityType;
    }
}
