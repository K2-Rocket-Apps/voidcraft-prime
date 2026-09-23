package dev.voidcraft.adapter.fabric.launcher;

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

/**
 * Registers Issue #132's two placeable launcher blocks.
 *
 * <p>The launcher mount is faced, exactly like a weapon mount. The magazine has no facing — {@code
 * LauncherDiscoveryRules}' magazine rule carries no orientation-derived state, mirroring {@code
 * ShieldRegistrations}' own faceless emitter — so it is a plain {@link Block}.
 */
public final class LauncherRegistrations {

    public static final Block LAUNCHER_MOUNT_BLOCK = mount(MapColor.COLOR_ORANGE, 3.5f, 10.0f);
    public static final Block MAGAZINE_BLOCK = magazine(MapColor.COLOR_GRAY, 3.0f, 9.0f);

    private LauncherRegistrations() {
    }

    /** Registers both launcher blocks exactly once at common initialization. */
    public static void registerAll() {
        Registry.register(BuiltInRegistries.BLOCK, LauncherIds.LAUNCHER_MOUNT, LAUNCHER_MOUNT_BLOCK);
        Registry.register(BuiltInRegistries.ITEM, LauncherIds.LAUNCHER_MOUNT,
                new BlockItem(LAUNCHER_MOUNT_BLOCK, new FabricItemSettings()));
        Registry.register(BuiltInRegistries.BLOCK, LauncherIds.MAGAZINE, MAGAZINE_BLOCK);
        Registry.register(BuiltInRegistries.ITEM, LauncherIds.MAGAZINE,
                new BlockItem(MAGAZINE_BLOCK, new FabricItemSettings()));
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.REDSTONE_BLOCKS).register(entries -> {
            entries.accept(LAUNCHER_MOUNT_BLOCK);
            entries.accept(MAGAZINE_BLOCK);
        });
    }

    private static LauncherMountBlock mount(MapColor color, float strength, float resistance) {
        return new LauncherMountBlock(BlockBehaviour.Properties.of()
                .mapColor(color)
                .strength(strength, resistance)
                .sound(SoundType.METAL)
                .requiresCorrectToolForDrops());
    }

    private static Block magazine(MapColor color, float strength, float resistance) {
        return new Block(BlockBehaviour.Properties.of()
                .mapColor(color)
                .strength(strength, resistance)
                .sound(SoundType.METAL)
                .requiresCorrectToolForDrops());
    }
}
