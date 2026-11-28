package dev.voidcraft.adapter.fabric.atmosphere;

import dev.voidcraft.adapter.fabric.content.ComponentClassBlock;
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

/** Registers the placeable atmosphere blocks, the sealing palette, and the airlock controller. */
public final class AtmosphereRegistrations {

    public static final Block PRESSURE_DOOR_BLOCK = new AtmosphereDoorBlock(
            blockProperties(MapColor.COLOR_LIGHT_BLUE, 3.0f, 9.0f, SoundType.METAL));
    public static final Block BLAST_DOOR_BLOCK = new AtmosphereDoorBlock(
            blockProperties(MapColor.COLOR_GRAY, 5.0f, 12.0f, SoundType.METAL));
    public static final Block LIFE_SUPPORT_UNIT_BLOCK = lifeSupport(3.0f, 9.0f, ComponentGrade.STANDARD);

    /** Issue #271's classes: half and four times a standard unit's gas and watts. */
    public static final Block LIFE_SUPPORT_UNIT_LIGHT_BLOCK = lifeSupport(2.25f, 7.0f, ComponentGrade.LIGHT);
    public static final Block LIFE_SUPPORT_UNIT_CAPITAL_BLOCK = lifeSupport(4.5f, 13.5f, ComponentGrade.CAPITAL);
    public static final Block LIFE_SUPPORT_UNIT_SUPERCAPITAL_BLOCK =
            lifeSupport(4.5f, 13.5f, ComponentGrade.SUPERCAPITAL);
    public static final Block LIFE_SUPPORT_UNIT_STRATEGIC_BLOCK = lifeSupport(4.5f, 13.5f, ComponentGrade.STRATEGIC);
    public static final Block BULKHEAD_PLATING_BLOCK = block(
            MapColor.COLOR_GRAY, 5.0f, 12.0f, SoundType.METAL);
    public static final Block VIEWPORT_PANEL_BLOCK = block(
            MapColor.COLOR_LIGHT_BLUE, 2.0f, 6.0f, SoundType.GLASS);
    public static final Block ATMOSPHERE_VENT_BLOCK = new dev.voidcraft.adapter.fabric.audio.AmbientBlock(
            blockProperties(MapColor.COLOR_LIGHT_GRAY, 2.0f, 6.0f, SoundType.METAL));

    /**
     * Issue #129's airlock controller: an ordinary solid machine block.
     *
     * <p>It has no blockstate property and no {@code use} handler. A cycle is commanded through the
     * station protocol and decided on the server; a block that opened its own lock when right-clicked
     * would be a second command path into the one decision this whole issue exists to keep in one
     * place. A door block's hand goes to the server's door intake instead (ADR-0049 D8), which never
     * opens the hull: that stays this controller's cycle.
     */
    public static final Block AIRLOCK_CONTROLLER_BLOCK = block(
            MapColor.COLOR_CYAN, 4.0f, 10.0f, SoundType.METAL);

    private AtmosphereRegistrations() {
    }

    /** Registers all seven blocks, their items, and their Redstone creative-tab entries. */
    public static void registerAll() {
        registerBlock(AtmosphereIds.PRESSURE_DOOR, PRESSURE_DOOR_BLOCK);
        registerBlock(AtmosphereIds.BLAST_DOOR, BLAST_DOOR_BLOCK);
        registerBlock(AtmosphereIds.LIFE_SUPPORT_UNIT, LIFE_SUPPORT_UNIT_BLOCK);
        registerBlock(AtmosphereIds.BULKHEAD_PLATING, BULKHEAD_PLATING_BLOCK);
        registerBlock(AtmosphereIds.VIEWPORT_PANEL, VIEWPORT_PANEL_BLOCK);
        registerBlock(AtmosphereIds.ATMOSPHERE_VENT, ATMOSPHERE_VENT_BLOCK);
        registerBlock(AtmosphereIds.AIRLOCK_CONTROLLER, AIRLOCK_CONTROLLER_BLOCK);
        registerBlock(AtmosphereIds.LIFE_SUPPORT_UNIT_LIGHT, LIFE_SUPPORT_UNIT_LIGHT_BLOCK);
        registerBlock(AtmosphereIds.LIFE_SUPPORT_UNIT_CAPITAL, LIFE_SUPPORT_UNIT_CAPITAL_BLOCK);
        registerBlock(AtmosphereIds.LIFE_SUPPORT_UNIT_SUPERCAPITAL, LIFE_SUPPORT_UNIT_SUPERCAPITAL_BLOCK);
        registerBlock(AtmosphereIds.LIFE_SUPPORT_UNIT_STRATEGIC, LIFE_SUPPORT_UNIT_STRATEGIC_BLOCK);
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.REDSTONE_BLOCKS).register(entries -> {
            entries.accept(PRESSURE_DOOR_BLOCK);
            entries.accept(BLAST_DOOR_BLOCK);
            entries.accept(LIFE_SUPPORT_UNIT_BLOCK);
            entries.accept(BULKHEAD_PLATING_BLOCK);
            entries.accept(VIEWPORT_PANEL_BLOCK);
            entries.accept(ATMOSPHERE_VENT_BLOCK);
            entries.accept(AIRLOCK_CONTROLLER_BLOCK);
            entries.accept(LIFE_SUPPORT_UNIT_LIGHT_BLOCK);
            entries.accept(LIFE_SUPPORT_UNIT_CAPITAL_BLOCK);
            entries.accept(LIFE_SUPPORT_UNIT_SUPERCAPITAL_BLOCK);
            entries.accept(LIFE_SUPPORT_UNIT_STRATEGIC_BLOCK);
        });
    }

    private static void registerBlock(ResourceLocation id, Block block) {
        Registry.register(BuiltInRegistries.BLOCK, id, block);
        Registry.register(BuiltInRegistries.ITEM, id, new BlockItem(block, new FabricItemSettings()));
    }

    private static Block block(MapColor color, float strength, float resistance, SoundType sound) {
        return new Block(blockProperties(color, strength, resistance, sound));
    }

    private static Block lifeSupport(float strength, float resistance, ComponentGrade grade) {
        return new ComponentClassBlock(
                blockProperties(MapColor.COLOR_GREEN, strength, resistance, SoundType.METAL),
                ComponentClassStats.lifeSupport(grade));
    }

    private static BlockBehaviour.Properties blockProperties(
            MapColor color, float strength, float resistance, SoundType sound) {
        return BlockBehaviour.Properties.of()
                .mapColor(color)
                .strength(strength, resistance)
                .sound(sound)
                .requiresCorrectToolForDrops();
    }
}
