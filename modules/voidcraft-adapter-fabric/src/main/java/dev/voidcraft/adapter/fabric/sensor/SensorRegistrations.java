package dev.voidcraft.adapter.fabric.sensor;

import net.fabricmc.fabric.api.item.v1.FabricItemSettings;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;

/** Registers the search and survey dishes that let players fit real sensor hardware to a hull. */
public final class SensorRegistrations {

    public static final Block SEARCH_ARRAY_BLOCK = array(MapColor.COLOR_LIGHT_BLUE, 3.0f, 9.0f);
    public static final Block SURVEY_ARRAY_BLOCK = array(MapColor.COLOR_PURPLE, 3.0f, 9.0f);

    private SensorRegistrations() {
    }

    /** Registers both array blocks, their items, and their creative-tab entries exactly once. */
    public static void registerAll() {
        registerBlock(SensorIds.SEARCH_ARRAY, SEARCH_ARRAY_BLOCK);
        registerBlock(SensorIds.SURVEY_ARRAY, SURVEY_ARRAY_BLOCK);
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.REDSTONE_BLOCKS).register(entries -> {
            entries.accept(SEARCH_ARRAY_BLOCK);
            entries.accept(SURVEY_ARRAY_BLOCK);
        });
    }

    private static void registerBlock(ResourceLocation id, Block block) {
        Registry.register(BuiltInRegistries.BLOCK, id, block);
        Registry.register(BuiltInRegistries.ITEM, id, new BlockItem(block, new FabricItemSettings()));
    }

    private static SensorArrayBlock array(MapColor color, float strength, float resistance) {
        return new SensorArrayBlock(BlockBehaviour.Properties.of()
                .mapColor(color)
                .strength(strength, resistance)
                .sound(SoundType.METAL)
                .requiresCorrectToolForDrops());
    }
}
