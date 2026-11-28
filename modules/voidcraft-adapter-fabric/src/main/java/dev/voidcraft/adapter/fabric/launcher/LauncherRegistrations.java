package dev.voidcraft.adapter.fabric.launcher;

import dev.voidcraft.adapter.fabric.content.ComponentClassBlock;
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

/**
 * Registers Issue #132's two placeable launcher blocks.
 *
 * <p>The launcher mount is faced, exactly like a weapon mount. The magazine has no facing — {@code
 * LauncherDiscoveryRules}' magazine rule carries no orientation-derived state, mirroring {@code
 * ShieldRegistrations}' own faceless emitter — so it is a plain {@link Block}.
 */
public final class LauncherRegistrations {

    public static final Block LAUNCHER_MOUNT_BLOCK =
            mount(MapColor.COLOR_ORANGE, 3.5f, 10.0f, ComponentClassStats.launcherMount(ComponentGrade.STANDARD));
    public static final Block MAGAZINE_BLOCK =
            magazine(MapColor.COLOR_GRAY, 3.0f, 9.0f, ComponentClassStats.magazine(ComponentGrade.STANDARD));

    /** Issue #271's classes: a light missile rack and a capital heavy torpedo tube, each with its magazine. */
    public static final Block LAUNCHER_MOUNT_LIGHT_BLOCK =
            mount(MapColor.COLOR_ORANGE, 2.5f, 8.0f, ComponentClassStats.launcherMount(ComponentGrade.LIGHT));
    public static final Block LAUNCHER_MOUNT_CAPITAL_BLOCK =
            mount(MapColor.COLOR_ORANGE, 5.0f, 15.0f, ComponentClassStats.launcherMount(ComponentGrade.CAPITAL));
    public static final Block LAUNCHER_MOUNT_SUPERCAPITAL_BLOCK =
            mount(MapColor.COLOR_ORANGE, 5.0f, 15.0f, ComponentClassStats.launcherMount(ComponentGrade.SUPERCAPITAL));
    public static final Block LAUNCHER_MOUNT_STRATEGIC_BLOCK =
            mount(MapColor.COLOR_ORANGE, 5.0f, 15.0f, ComponentClassStats.launcherMount(ComponentGrade.STRATEGIC));
    public static final Block MAGAZINE_LIGHT_BLOCK =
            magazine(MapColor.COLOR_GRAY, 2.25f, 7.0f, ComponentClassStats.magazine(ComponentGrade.LIGHT));
    public static final Block MAGAZINE_CAPITAL_BLOCK =
            magazine(MapColor.COLOR_GRAY, 4.5f, 13.5f, ComponentClassStats.magazine(ComponentGrade.CAPITAL));
    public static final Block MAGAZINE_SUPERCAPITAL_BLOCK =
            magazine(MapColor.COLOR_GRAY, 4.5f, 13.5f, ComponentClassStats.magazine(ComponentGrade.SUPERCAPITAL));
    public static final Block MAGAZINE_STRATEGIC_BLOCK =
            magazine(MapColor.COLOR_GRAY, 4.5f, 13.5f, ComponentClassStats.magazine(ComponentGrade.STRATEGIC));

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
        registerClassVariant(LauncherIds.LAUNCHER_MOUNT_LIGHT, LAUNCHER_MOUNT_LIGHT_BLOCK);
        registerClassVariant(LauncherIds.LAUNCHER_MOUNT_CAPITAL, LAUNCHER_MOUNT_CAPITAL_BLOCK);
        registerClassVariant(LauncherIds.LAUNCHER_MOUNT_SUPERCAPITAL, LAUNCHER_MOUNT_SUPERCAPITAL_BLOCK);
        registerClassVariant(LauncherIds.LAUNCHER_MOUNT_STRATEGIC, LAUNCHER_MOUNT_STRATEGIC_BLOCK);
        registerClassVariant(LauncherIds.MAGAZINE_LIGHT, MAGAZINE_LIGHT_BLOCK);
        registerClassVariant(LauncherIds.MAGAZINE_CAPITAL, MAGAZINE_CAPITAL_BLOCK);
        registerClassVariant(LauncherIds.MAGAZINE_SUPERCAPITAL, MAGAZINE_SUPERCAPITAL_BLOCK);
        registerClassVariant(LauncherIds.MAGAZINE_STRATEGIC, MAGAZINE_STRATEGIC_BLOCK);
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.REDSTONE_BLOCKS).register(entries -> {
            entries.accept(LAUNCHER_MOUNT_BLOCK);
            entries.accept(MAGAZINE_BLOCK);
            entries.accept(LAUNCHER_MOUNT_LIGHT_BLOCK);
            entries.accept(LAUNCHER_MOUNT_CAPITAL_BLOCK);
            entries.accept(LAUNCHER_MOUNT_SUPERCAPITAL_BLOCK);
            entries.accept(LAUNCHER_MOUNT_STRATEGIC_BLOCK);
            entries.accept(MAGAZINE_LIGHT_BLOCK);
            entries.accept(MAGAZINE_CAPITAL_BLOCK);
            entries.accept(MAGAZINE_SUPERCAPITAL_BLOCK);
            entries.accept(MAGAZINE_STRATEGIC_BLOCK);
        });
    }

    private static void registerClassVariant(net.minecraft.resources.ResourceLocation id, Block block) {
        Registry.register(BuiltInRegistries.BLOCK, id, block);
        Registry.register(BuiltInRegistries.ITEM, id, new BlockItem(block, new FabricItemSettings()));
    }

    private static LauncherMountBlock mount(
            MapColor color, float strength, float resistance, ComponentClassTooltip tooltip) {
        return new LauncherMountBlock(BlockBehaviour.Properties.of()
                .mapColor(color)
                .strength(strength, resistance)
                .sound(SoundType.METAL)
                .requiresCorrectToolForDrops(), tooltip);
    }

    private static Block magazine(MapColor color, float strength, float resistance, ComponentClassTooltip tooltip) {
        return new ComponentClassBlock(BlockBehaviour.Properties.of()
                .mapColor(color)
                .strength(strength, resistance)
                .sound(SoundType.METAL)
                .requiresCorrectToolForDrops(), tooltip);
    }
}
