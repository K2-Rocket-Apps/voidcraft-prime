package dev.voidcraft.adapter.fabric.sensor;

import dev.voidcraft.adapter.fabric.content.ComponentClassStats;
import dev.voidcraft.model.component.ComponentGrade;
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

/**
 * Registers the search, survey and fire-control dishes and the structural scanner, which let players fit real sensor
 * hardware to a hull.
 */
public final class SensorRegistrations {

    public static final Block SEARCH_ARRAY_BLOCK =
            array(MapColor.COLOR_LIGHT_BLUE, 3.0f, 9.0f, ComponentGrade.STANDARD);
    public static final Block SURVEY_ARRAY_BLOCK = array(MapColor.COLOR_PURPLE, 3.0f, 9.0f, ComponentGrade.STANDARD);

    /** Issue #271's classes of both arrays: reach, target count and tier follow the class. */
    public static final Block SEARCH_ARRAY_LIGHT_BLOCK =
            array(MapColor.COLOR_LIGHT_BLUE, 2.25f, 7.0f, ComponentGrade.LIGHT);
    public static final Block SEARCH_ARRAY_CAPITAL_BLOCK =
            array(MapColor.COLOR_LIGHT_BLUE, 4.5f, 13.5f, ComponentGrade.CAPITAL);
    public static final Block SEARCH_ARRAY_SUPERCAPITAL_BLOCK =
            array(MapColor.COLOR_LIGHT_BLUE, 4.5f, 13.5f, ComponentGrade.SUPERCAPITAL);
    public static final Block SEARCH_ARRAY_STRATEGIC_BLOCK =
            array(MapColor.COLOR_LIGHT_BLUE, 4.5f, 13.5f, ComponentGrade.STRATEGIC);
    public static final Block SURVEY_ARRAY_LIGHT_BLOCK =
            array(MapColor.COLOR_PURPLE, 2.25f, 7.0f, ComponentGrade.LIGHT);
    public static final Block SURVEY_ARRAY_CAPITAL_BLOCK =
            array(MapColor.COLOR_PURPLE, 4.5f, 13.5f, ComponentGrade.CAPITAL);
    public static final Block SURVEY_ARRAY_SUPERCAPITAL_BLOCK =
            array(MapColor.COLOR_PURPLE, 4.5f, 13.5f, ComponentGrade.SUPERCAPITAL);
    public static final Block SURVEY_ARRAY_STRATEGIC_BLOCK =
            array(MapColor.COLOR_PURPLE, 4.5f, 13.5f, ComponentGrade.STRATEGIC);

    /** ADR-0192's fire-control array, in every class; a dark red dish, the colour of Tactical's keys. */
    public static final Block FIRE_CONTROL_ARRAY_BLOCK =
            array(MapColor.COLOR_RED, 3.0f, 9.0f, ComponentGrade.STANDARD);
    public static final Block FIRE_CONTROL_ARRAY_LIGHT_BLOCK =
            array(MapColor.COLOR_RED, 2.25f, 7.0f, ComponentGrade.LIGHT);
    public static final Block FIRE_CONTROL_ARRAY_CAPITAL_BLOCK =
            array(MapColor.COLOR_RED, 4.5f, 13.5f, ComponentGrade.CAPITAL);
    public static final Block FIRE_CONTROL_ARRAY_SUPERCAPITAL_BLOCK =
            array(MapColor.COLOR_RED, 4.5f, 13.5f, ComponentGrade.SUPERCAPITAL);
    public static final Block FIRE_CONTROL_ARRAY_STRATEGIC_BLOCK =
            array(MapColor.COLOR_RED, 4.5f, 13.5f, ComponentGrade.STRATEGIC);

    /** Plan 6.3's structural scanner, in every class; amber, the colour of a hot instrument. */
    public static final Block STRUCTURAL_SCANNER_BLOCK =
            array(MapColor.COLOR_ORANGE, 3.0f, 9.0f, ComponentGrade.STANDARD);
    public static final Block STRUCTURAL_SCANNER_LIGHT_BLOCK =
            array(MapColor.COLOR_ORANGE, 2.25f, 7.0f, ComponentGrade.LIGHT);
    public static final Block STRUCTURAL_SCANNER_CAPITAL_BLOCK =
            array(MapColor.COLOR_ORANGE, 4.5f, 13.5f, ComponentGrade.CAPITAL);
    public static final Block STRUCTURAL_SCANNER_SUPERCAPITAL_BLOCK =
            array(MapColor.COLOR_ORANGE, 4.5f, 13.5f, ComponentGrade.SUPERCAPITAL);
    public static final Block STRUCTURAL_SCANNER_STRATEGIC_BLOCK =
            array(MapColor.COLOR_ORANGE, 4.5f, 13.5f, ComponentGrade.STRATEGIC);

    private SensorRegistrations() {
    }

    /** Registers every array block, their items, and their creative-tab entries exactly once. */
    public static void registerAll() {
        registerBlock(SensorIds.SEARCH_ARRAY, SEARCH_ARRAY_BLOCK);
        registerBlock(SensorIds.SURVEY_ARRAY, SURVEY_ARRAY_BLOCK);
        registerBlock(SensorIds.SEARCH_ARRAY_LIGHT, SEARCH_ARRAY_LIGHT_BLOCK);
        registerBlock(SensorIds.SEARCH_ARRAY_CAPITAL, SEARCH_ARRAY_CAPITAL_BLOCK);
        registerBlock(SensorIds.SEARCH_ARRAY_SUPERCAPITAL, SEARCH_ARRAY_SUPERCAPITAL_BLOCK);
        registerBlock(SensorIds.SEARCH_ARRAY_STRATEGIC, SEARCH_ARRAY_STRATEGIC_BLOCK);
        registerBlock(SensorIds.SURVEY_ARRAY_LIGHT, SURVEY_ARRAY_LIGHT_BLOCK);
        registerBlock(SensorIds.SURVEY_ARRAY_CAPITAL, SURVEY_ARRAY_CAPITAL_BLOCK);
        registerBlock(SensorIds.SURVEY_ARRAY_SUPERCAPITAL, SURVEY_ARRAY_SUPERCAPITAL_BLOCK);
        registerBlock(SensorIds.SURVEY_ARRAY_STRATEGIC, SURVEY_ARRAY_STRATEGIC_BLOCK);
        registerBlock(SensorIds.FIRE_CONTROL_ARRAY, FIRE_CONTROL_ARRAY_BLOCK);
        registerBlock(SensorIds.FIRE_CONTROL_ARRAY_LIGHT, FIRE_CONTROL_ARRAY_LIGHT_BLOCK);
        registerBlock(SensorIds.FIRE_CONTROL_ARRAY_CAPITAL, FIRE_CONTROL_ARRAY_CAPITAL_BLOCK);
        registerBlock(SensorIds.FIRE_CONTROL_ARRAY_SUPERCAPITAL, FIRE_CONTROL_ARRAY_SUPERCAPITAL_BLOCK);
        registerBlock(SensorIds.FIRE_CONTROL_ARRAY_STRATEGIC, FIRE_CONTROL_ARRAY_STRATEGIC_BLOCK);
        registerBlock(SensorIds.STRUCTURAL_SCANNER, STRUCTURAL_SCANNER_BLOCK);
        registerBlock(SensorIds.STRUCTURAL_SCANNER_LIGHT, STRUCTURAL_SCANNER_LIGHT_BLOCK);
        registerBlock(SensorIds.STRUCTURAL_SCANNER_CAPITAL, STRUCTURAL_SCANNER_CAPITAL_BLOCK);
        registerBlock(SensorIds.STRUCTURAL_SCANNER_SUPERCAPITAL, STRUCTURAL_SCANNER_SUPERCAPITAL_BLOCK);
        registerBlock(SensorIds.STRUCTURAL_SCANNER_STRATEGIC, STRUCTURAL_SCANNER_STRATEGIC_BLOCK);
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.REDSTONE_BLOCKS).register(entries -> {
            entries.accept(SEARCH_ARRAY_BLOCK);
            entries.accept(SURVEY_ARRAY_BLOCK);
            entries.accept(SEARCH_ARRAY_LIGHT_BLOCK);
            entries.accept(SEARCH_ARRAY_CAPITAL_BLOCK);
            entries.accept(SEARCH_ARRAY_SUPERCAPITAL_BLOCK);
            entries.accept(SEARCH_ARRAY_STRATEGIC_BLOCK);
            entries.accept(SURVEY_ARRAY_LIGHT_BLOCK);
            entries.accept(SURVEY_ARRAY_CAPITAL_BLOCK);
            entries.accept(SURVEY_ARRAY_SUPERCAPITAL_BLOCK);
            entries.accept(SURVEY_ARRAY_STRATEGIC_BLOCK);
            entries.accept(FIRE_CONTROL_ARRAY_BLOCK);
            entries.accept(FIRE_CONTROL_ARRAY_LIGHT_BLOCK);
            entries.accept(FIRE_CONTROL_ARRAY_CAPITAL_BLOCK);
            entries.accept(FIRE_CONTROL_ARRAY_SUPERCAPITAL_BLOCK);
            entries.accept(FIRE_CONTROL_ARRAY_STRATEGIC_BLOCK);
            entries.accept(STRUCTURAL_SCANNER_BLOCK);
            entries.accept(STRUCTURAL_SCANNER_LIGHT_BLOCK);
            entries.accept(STRUCTURAL_SCANNER_CAPITAL_BLOCK);
            entries.accept(STRUCTURAL_SCANNER_SUPERCAPITAL_BLOCK);
            entries.accept(STRUCTURAL_SCANNER_STRATEGIC_BLOCK);
        });
    }

    private static void registerBlock(ResourceLocation id, Block block) {
        Registry.register(BuiltInRegistries.BLOCK, id, block);
        Registry.register(BuiltInRegistries.ITEM, id, new BlockItem(block, new FabricItemSettings()));
    }

    private static SensorArrayBlock array(MapColor color, float strength, float resistance, ComponentGrade grade) {
        return new SensorArrayBlock(BlockBehaviour.Properties.of()
                .mapColor(color)
                .strength(strength, resistance)
                .sound(SoundType.METAL)
                .requiresCorrectToolForDrops(), ComponentClassStats.sensorArray(grade));
    }
}
