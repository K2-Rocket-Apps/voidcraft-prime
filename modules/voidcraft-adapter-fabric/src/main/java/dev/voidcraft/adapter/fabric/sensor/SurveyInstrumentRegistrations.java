package dev.voidcraft.adapter.fabric.sensor;

import static dev.voidcraft.model.survey.SurveyInstrumentClasses.Kind.DEEP_PLANET_SCANNER;
import static dev.voidcraft.model.survey.SurveyInstrumentClasses.Kind.PLANET_SCANNER;
import static dev.voidcraft.model.survey.SurveyInstrumentClasses.Kind.SPACE_SENSOR;
import static dev.voidcraft.model.survey.SurveyInstrumentClasses.Kind.STELLAR_SCANNER;
import static dev.voidcraft.model.component.ComponentGrade.CAPITAL;
import static dev.voidcraft.model.component.ComponentGrade.LIGHT;
import static dev.voidcraft.model.component.ComponentGrade.STANDARD;
import static dev.voidcraft.model.component.ComponentGrade.STRATEGIC;
import static dev.voidcraft.model.component.ComponentGrade.SUPERCAPITAL;

import dev.voidcraft.adapter.fabric.content.ComponentClassStats;
import dev.voidcraft.adapter.fabric.content.ComponentClassTooltip;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.survey.SurveyInstrumentClasses;
import java.util.ArrayList;
import java.util.List;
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
 * Registers plan 8.4 and 8.10's blocks (ADR-0184): the long-range array and the four survey instruments, each in
 * all five classes. Each is placed facing a way, as an array is; what it authors is decided by discovery from the
 * block's id alone (the domain's sensor discovery rules).
 */
public final class SurveyInstrumentRegistrations {

    public static final Block LONG_RANGE_ARRAY_BLOCK = longRange(STANDARD);
    public static final Block LONG_RANGE_ARRAY_LIGHT_BLOCK = longRange(LIGHT);
    public static final Block LONG_RANGE_ARRAY_CAPITAL_BLOCK = longRange(CAPITAL);
    public static final Block LONG_RANGE_ARRAY_SUPERCAPITAL_BLOCK = longRange(SUPERCAPITAL);
    public static final Block LONG_RANGE_ARRAY_STRATEGIC_BLOCK = longRange(STRATEGIC);
    public static final Block PLANET_SCANNER_BLOCK = instrument(PLANET_SCANNER, STANDARD);
    public static final Block PLANET_SCANNER_LIGHT_BLOCK = instrument(PLANET_SCANNER, LIGHT);
    public static final Block PLANET_SCANNER_CAPITAL_BLOCK = instrument(PLANET_SCANNER, CAPITAL);
    public static final Block PLANET_SCANNER_SUPERCAPITAL_BLOCK = instrument(PLANET_SCANNER, SUPERCAPITAL);
    public static final Block PLANET_SCANNER_STRATEGIC_BLOCK = instrument(PLANET_SCANNER, STRATEGIC);
    public static final Block DEEP_PLANET_SCANNER_BLOCK = instrument(DEEP_PLANET_SCANNER, STANDARD);
    public static final Block DEEP_PLANET_SCANNER_LIGHT_BLOCK = instrument(DEEP_PLANET_SCANNER, LIGHT);
    public static final Block DEEP_PLANET_SCANNER_CAPITAL_BLOCK = instrument(DEEP_PLANET_SCANNER, CAPITAL);
    public static final Block DEEP_PLANET_SCANNER_SUPERCAPITAL_BLOCK = instrument(DEEP_PLANET_SCANNER, SUPERCAPITAL);
    public static final Block DEEP_PLANET_SCANNER_STRATEGIC_BLOCK = instrument(DEEP_PLANET_SCANNER, STRATEGIC);
    public static final Block STELLAR_SCANNER_BLOCK = instrument(STELLAR_SCANNER, STANDARD);
    public static final Block STELLAR_SCANNER_LIGHT_BLOCK = instrument(STELLAR_SCANNER, LIGHT);
    public static final Block STELLAR_SCANNER_CAPITAL_BLOCK = instrument(STELLAR_SCANNER, CAPITAL);
    public static final Block STELLAR_SCANNER_SUPERCAPITAL_BLOCK = instrument(STELLAR_SCANNER, SUPERCAPITAL);
    public static final Block STELLAR_SCANNER_STRATEGIC_BLOCK = instrument(STELLAR_SCANNER, STRATEGIC);
    public static final Block SPACE_SENSOR_BLOCK = instrument(SPACE_SENSOR, STANDARD);
    public static final Block SPACE_SENSOR_LIGHT_BLOCK = instrument(SPACE_SENSOR, LIGHT);
    public static final Block SPACE_SENSOR_CAPITAL_BLOCK = instrument(SPACE_SENSOR, CAPITAL);
    public static final Block SPACE_SENSOR_SUPERCAPITAL_BLOCK = instrument(SPACE_SENSOR, SUPERCAPITAL);
    public static final Block SPACE_SENSOR_STRATEGIC_BLOCK = instrument(SPACE_SENSOR, STRATEGIC);

    private SurveyInstrumentRegistrations() {
    }

    /** Registers every block, its item, and its creative-tab entry exactly once. */
    public static void registerAll() {
        List<Block> tab = new ArrayList<>();
        register(SensorIds.LONG_RANGE_ARRAY, LONG_RANGE_ARRAY_BLOCK, tab);
        register(SensorIds.LONG_RANGE_ARRAY_LIGHT, LONG_RANGE_ARRAY_LIGHT_BLOCK, tab);
        register(SensorIds.LONG_RANGE_ARRAY_CAPITAL, LONG_RANGE_ARRAY_CAPITAL_BLOCK, tab);
        register(SensorIds.LONG_RANGE_ARRAY_SUPERCAPITAL, LONG_RANGE_ARRAY_SUPERCAPITAL_BLOCK, tab);
        register(SensorIds.LONG_RANGE_ARRAY_STRATEGIC, LONG_RANGE_ARRAY_STRATEGIC_BLOCK, tab);
        register(SensorIds.PLANET_SCANNER, PLANET_SCANNER_BLOCK, tab);
        register(SensorIds.PLANET_SCANNER_LIGHT, PLANET_SCANNER_LIGHT_BLOCK, tab);
        register(SensorIds.PLANET_SCANNER_CAPITAL, PLANET_SCANNER_CAPITAL_BLOCK, tab);
        register(SensorIds.PLANET_SCANNER_SUPERCAPITAL, PLANET_SCANNER_SUPERCAPITAL_BLOCK, tab);
        register(SensorIds.PLANET_SCANNER_STRATEGIC, PLANET_SCANNER_STRATEGIC_BLOCK, tab);
        register(SensorIds.DEEP_PLANET_SCANNER, DEEP_PLANET_SCANNER_BLOCK, tab);
        register(SensorIds.DEEP_PLANET_SCANNER_LIGHT, DEEP_PLANET_SCANNER_LIGHT_BLOCK, tab);
        register(SensorIds.DEEP_PLANET_SCANNER_CAPITAL, DEEP_PLANET_SCANNER_CAPITAL_BLOCK, tab);
        register(SensorIds.DEEP_PLANET_SCANNER_SUPERCAPITAL, DEEP_PLANET_SCANNER_SUPERCAPITAL_BLOCK, tab);
        register(SensorIds.DEEP_PLANET_SCANNER_STRATEGIC, DEEP_PLANET_SCANNER_STRATEGIC_BLOCK, tab);
        register(SensorIds.STELLAR_SCANNER, STELLAR_SCANNER_BLOCK, tab);
        register(SensorIds.STELLAR_SCANNER_LIGHT, STELLAR_SCANNER_LIGHT_BLOCK, tab);
        register(SensorIds.STELLAR_SCANNER_CAPITAL, STELLAR_SCANNER_CAPITAL_BLOCK, tab);
        register(SensorIds.STELLAR_SCANNER_SUPERCAPITAL, STELLAR_SCANNER_SUPERCAPITAL_BLOCK, tab);
        register(SensorIds.STELLAR_SCANNER_STRATEGIC, STELLAR_SCANNER_STRATEGIC_BLOCK, tab);
        register(SensorIds.SPACE_SENSOR, SPACE_SENSOR_BLOCK, tab);
        register(SensorIds.SPACE_SENSOR_LIGHT, SPACE_SENSOR_LIGHT_BLOCK, tab);
        register(SensorIds.SPACE_SENSOR_CAPITAL, SPACE_SENSOR_CAPITAL_BLOCK, tab);
        register(SensorIds.SPACE_SENSOR_SUPERCAPITAL, SPACE_SENSOR_SUPERCAPITAL_BLOCK, tab);
        register(SensorIds.SPACE_SENSOR_STRATEGIC, SPACE_SENSOR_STRATEGIC_BLOCK, tab);
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.REDSTONE_BLOCKS).register(entries -> tab.forEach(
                entries::accept));
    }

    private static void register(ResourceLocation id, Block block, List<Block> tab) {
        Registry.register(BuiltInRegistries.BLOCK, id, block);
        Registry.register(BuiltInRegistries.ITEM, id, new BlockItem(block, new FabricItemSettings()));
        tab.add(block);
    }

    private static Block longRange(ComponentGrade grade) {
        return block(MapColor.COLOR_CYAN, grade, ComponentClassStats.longRangeArray(grade));
    }

    private static Block instrument(SurveyInstrumentClasses.Kind type, ComponentGrade grade) {
        return block(MapColor.COLOR_BLUE, grade, ComponentClassStats.surveyInstrument(type, grade));
    }

    private static Block block(MapColor color, ComponentGrade grade, ComponentClassTooltip tooltip) {
        float strength = switch (grade) {
            case LIGHT -> 2.25f;
            case STANDARD -> 3.0f;
            default -> 4.5f;
        };
        return new SensorArrayBlock(BlockBehaviour.Properties.of()
                .mapColor(color)
                .strength(strength, strength * 3)
                .sound(SoundType.METAL)
                .requiresCorrectToolForDrops(), tooltip);
    }
}
