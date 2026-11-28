package dev.voidcraft.adapter.fabric.repair;

import dev.voidcraft.model.repair.RepairTools;
import net.fabricmc.fabric.api.item.v1.FabricItemSettings;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;

/** Registers Issue #33's placeable repair materials and reusable repair tools. */
public final class RepairRegistrations {

    public static final Block HULL_PLATING_BLOCK = block(MapColor.METAL, 5.0f, 12.0f);
    public static final Block POWER_CONDUIT_BLOCK = new PowerConduitBlock(blockProperties(
            MapColor.COLOR_ORANGE, 2.5f, 8.0f).noOcclusion());
    public static final Block POWER_CONDUIT_SUPERCAPITAL_BLOCK = new PowerConduitBlock(blockProperties(
            MapColor.COLOR_PURPLE, 4.0f, 12.0f).noOcclusion());
    public static final Block POWER_CONDUIT_STRATEGIC_BLOCK = new PowerConduitBlock(blockProperties(
            MapColor.COLOR_CYAN, 5.0f, 16.0f).noOcclusion());
    public static final Block COOLANT_CONDUIT_BLOCK = block(MapColor.COLOR_LIGHT_BLUE, 2.5f, 8.0f, true);
    public static final Block EMERGENCY_CABLE_BLOCK = block(MapColor.COLOR_YELLOW, 1.5f, 4.0f);

    public static final Item COMPONENT_PARTS = new Item(new FabricItemSettings());
    public static final Item CONSOLE_PARTS = new Item(new FabricItemSettings());
    public static final Item FIRE_SUPPRESSANT = new Item(new FabricItemSettings());
    public static final RepairToolItem HULL_SEALER = new RepairToolItem(
            RepairTools.HULL_SEALER, new FabricItemSettings().stacksTo(1));
    public static final RepairToolItem CONDUIT_SPLICER = new RepairToolItem(
            RepairTools.CONDUIT_SPLICER, new FabricItemSettings().stacksTo(1));
    public static final RepairToolItem COMPONENT_KIT = new RepairToolItem(
            RepairTools.COMPONENT_KIT, new FabricItemSettings().stacksTo(1));
    public static final RepairToolItem CONSOLE_KIT = new RepairToolItem(
            RepairTools.CONSOLE_KIT, new FabricItemSettings().stacksTo(1));
    public static final RepairToolItem COOLANT_PATCH = new RepairToolItem(
            RepairTools.COOLANT_PATCH, new FabricItemSettings().stacksTo(1));
    public static final RepairToolItem FIRE_SUPPRESSION = new RepairToolItem(
            RepairTools.FIRE_SUPPRESSION, new FabricItemSettings().stacksTo(1));
    public static final RepairToolItem CABLE_SPOOL = new RepairToolItem(
            RepairTools.CABLE_SPOOL, new FabricItemSettings().stacksTo(1));

    private RepairRegistrations() {
    }

    /** Registers every physical content entry exactly once at common initialization. */
    public static void registerAll() {
        registerBlock(RepairIds.HULL_PLATING, HULL_PLATING_BLOCK);
        registerBlock(RepairIds.POWER_CONDUIT, POWER_CONDUIT_BLOCK);
        registerBlock(RepairIds.POWER_CONDUIT_SUPERCAPITAL, POWER_CONDUIT_SUPERCAPITAL_BLOCK);
        registerBlock(RepairIds.POWER_CONDUIT_STRATEGIC, POWER_CONDUIT_STRATEGIC_BLOCK);
        registerBlock(RepairIds.COOLANT_CONDUIT, COOLANT_CONDUIT_BLOCK);
        registerBlock(RepairIds.EMERGENCY_CABLE, EMERGENCY_CABLE_BLOCK);
        Registry.register(BuiltInRegistries.ITEM, RepairIds.COMPONENT_PARTS, COMPONENT_PARTS);
        Registry.register(BuiltInRegistries.ITEM, RepairIds.CONSOLE_PARTS, CONSOLE_PARTS);
        Registry.register(BuiltInRegistries.ITEM, RepairIds.FIRE_SUPPRESSANT, FIRE_SUPPRESSANT);
        Registry.register(BuiltInRegistries.ITEM, RepairIds.HULL_SEALER, HULL_SEALER);
        Registry.register(BuiltInRegistries.ITEM, RepairIds.CONDUIT_SPLICER, CONDUIT_SPLICER);
        Registry.register(BuiltInRegistries.ITEM, RepairIds.COMPONENT_KIT, COMPONENT_KIT);
        Registry.register(BuiltInRegistries.ITEM, RepairIds.CONSOLE_KIT, CONSOLE_KIT);
        Registry.register(BuiltInRegistries.ITEM, RepairIds.COOLANT_PATCH, COOLANT_PATCH);
        Registry.register(BuiltInRegistries.ITEM, RepairIds.FIRE_SUPPRESSION, FIRE_SUPPRESSION);
        Registry.register(BuiltInRegistries.ITEM, RepairIds.CABLE_SPOOL, CABLE_SPOOL);
    }

    private static void registerBlock(net.minecraft.resources.ResourceLocation id, Block block) {
        Registry.register(BuiltInRegistries.BLOCK, id, block);
        Registry.register(BuiltInRegistries.ITEM, id, new BlockItem(block, new FabricItemSettings()));
    }

    private static Block block(MapColor color, float strength, float resistance) {
        return block(color, strength, resistance, false);
    }

    private static Block block(MapColor color, float strength, float resistance, boolean openModel) {
        BlockBehaviour.Properties properties = blockProperties(color, strength, resistance);
        if (openModel) {
            properties.noOcclusion();
        }
        return new Block(properties);
    }

    private static BlockBehaviour.Properties blockProperties(MapColor color, float strength, float resistance) {
        return BlockBehaviour.Properties.of()
                .mapColor(color)
                .strength(strength, resistance)
                .sound(SoundType.METAL)
                .requiresCorrectToolForDrops();
    }
}
