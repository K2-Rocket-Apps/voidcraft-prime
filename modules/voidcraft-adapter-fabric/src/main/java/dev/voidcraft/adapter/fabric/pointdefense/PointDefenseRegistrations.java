package dev.voidcraft.adapter.fabric.pointdefense;

import dev.voidcraft.adapter.fabric.content.ComponentClassTooltip;
import dev.voidcraft.adapter.fabric.content.ComponentClassStats;
import dev.voidcraft.model.component.ComponentGrade;
import net.fabricmc.fabric.api.item.v1.FabricItemSettings;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;

/** Registers Issue #132's placeable point-defense mount block. */
public final class PointDefenseRegistrations {

    public static final Block MOUNT_BLOCK =
            mount(MapColor.COLOR_YELLOW, 3.0f, 9.0f, ComponentClassStats.pointDefense(ComponentGrade.STANDARD));

    /** Issue #271's classes: a light, automatic-only mount and a capital one. */
    public static final Block MOUNT_LIGHT_BLOCK =
            mount(MapColor.COLOR_YELLOW, 2.25f, 7.0f, ComponentClassStats.pointDefense(ComponentGrade.LIGHT));
    public static final Block MOUNT_CAPITAL_BLOCK =
            mount(MapColor.COLOR_YELLOW, 4.5f, 13.5f, ComponentClassStats.pointDefense(ComponentGrade.CAPITAL));
    public static final Block MOUNT_SUPERCAPITAL_BLOCK =
            mount(MapColor.COLOR_YELLOW, 4.5f, 13.5f, ComponentClassStats.pointDefense(ComponentGrade.SUPERCAPITAL));
    public static final Block MOUNT_STRATEGIC_BLOCK =
            mount(MapColor.COLOR_YELLOW, 4.5f, 13.5f, ComponentClassStats.pointDefense(ComponentGrade.STRATEGIC));

    private PointDefenseRegistrations() {
    }

    /** Registers the mount block exactly once at common initialization. */
    public static void registerAll() {
        Registry.register(BuiltInRegistries.BLOCK, PointDefenseIds.MOUNT, MOUNT_BLOCK);
        Registry.register(BuiltInRegistries.ITEM, PointDefenseIds.MOUNT,
                new BlockItem(MOUNT_BLOCK, new FabricItemSettings()));
        registerClassVariant(PointDefenseIds.MOUNT_LIGHT, MOUNT_LIGHT_BLOCK);
        registerClassVariant(PointDefenseIds.MOUNT_CAPITAL, MOUNT_CAPITAL_BLOCK);
        registerClassVariant(PointDefenseIds.MOUNT_SUPERCAPITAL, MOUNT_SUPERCAPITAL_BLOCK);
        registerClassVariant(PointDefenseIds.MOUNT_STRATEGIC, MOUNT_STRATEGIC_BLOCK);
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.REDSTONE_BLOCKS).register(entries -> {
            entries.accept(MOUNT_BLOCK);
            entries.accept(MOUNT_LIGHT_BLOCK);
            entries.accept(MOUNT_CAPITAL_BLOCK);
            entries.accept(MOUNT_SUPERCAPITAL_BLOCK);
            entries.accept(MOUNT_STRATEGIC_BLOCK);
        });
    }

    private static void registerClassVariant(net.minecraft.resources.ResourceLocation id, Block block) {
        Registry.register(BuiltInRegistries.BLOCK, id, block);
        Registry.register(BuiltInRegistries.ITEM, id, new BlockItem(block, new FabricItemSettings()));
    }

    private static PointDefenseMountBlock mount(
            MapColor color, float strength, float resistance, ComponentClassTooltip tooltip) {
        return new PointDefenseMountBlock(BlockBehaviour.Properties.of()
                .mapColor(color)
                .strength(strength, resistance)
                .sound(SoundType.METAL)
                .requiresCorrectToolForDrops(), tooltip);
    }
}
