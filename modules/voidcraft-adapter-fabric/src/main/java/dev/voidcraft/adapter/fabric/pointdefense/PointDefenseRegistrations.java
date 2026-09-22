package dev.voidcraft.adapter.fabric.pointdefense;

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

    public static final Block MOUNT_BLOCK = mount(MapColor.COLOR_YELLOW, 3.0f, 9.0f);

    private PointDefenseRegistrations() {
    }

    /** Registers the mount block exactly once at common initialization. */
    public static void registerAll() {
        Registry.register(BuiltInRegistries.BLOCK, PointDefenseIds.MOUNT, MOUNT_BLOCK);
        Registry.register(BuiltInRegistries.ITEM, PointDefenseIds.MOUNT,
                new BlockItem(MOUNT_BLOCK, new FabricItemSettings()));
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.REDSTONE_BLOCKS).register(entries ->
                entries.accept(MOUNT_BLOCK));
    }

    private static PointDefenseMountBlock mount(MapColor color, float strength, float resistance) {
        return new PointDefenseMountBlock(BlockBehaviour.Properties.of()
                .mapColor(color)
                .strength(strength, resistance)
                .sound(SoundType.METAL)
                .requiresCorrectToolForDrops());
    }
}
