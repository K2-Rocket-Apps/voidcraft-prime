package dev.voidcraft.adapter.fabric.hangar;

import dev.voidcraft.application.hangar.HangarControl;
import dev.voidcraft.model.space.DimensionKey;
import java.util.Objects;
import java.util.Optional;
import net.fabricmc.fabric.api.item.v1.FabricItemSettings;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.screenhandler.v1.ExtendedScreenHandlerType;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;

/**
 * Registers the hangar console (ADR-0076) — its block, item and panel menu — and holds the
 * {@link HangarControl} the composition root installs for each server run that has developer
 * tooling switched on. A server without it leaves the console offline, and says so.
 */
public final class HangarRegistrations {

    /** The console block. */
    public static final Block HANGAR_CONSOLE_BLOCK = new HangarConsoleBlock(BlockBehaviour.Properties.of()
            .mapColor(MapColor.COLOR_ORANGE)
            .strength(3.0f, 9.0f)
            .sound(SoundType.METAL)
            .lightLevel(state -> 5)
            .requiresCorrectToolForDrops());

    private static MenuType<HangarMenu> menuType;
    private static volatile HangarControl control;

    private HangarRegistrations() {
    }

    /** Registers the block, item, menu type and creative-tab entry, once. */
    public static void registerAll() {
        Registry.register(BuiltInRegistries.BLOCK, HangarIds.HANGAR_CONSOLE, HANGAR_CONSOLE_BLOCK);
        Registry.register(BuiltInRegistries.ITEM, HangarIds.HANGAR_CONSOLE,
                new BlockItem(HANGAR_CONSOLE_BLOCK, new FabricItemSettings()));
        menuType = Registry.register(BuiltInRegistries.MENU, HangarIds.HANGAR_CONSOLE,
                new ExtendedScreenHandlerType<>(HangarMenu::client));
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.FUNCTIONAL_BLOCKS)
                .register(entries -> entries.accept(HANGAR_CONSOLE_BLOCK));
    }

    /**
     * Installs this server run's hangar control.
     *
     * @param installed the control
     */
    public static void install(HangarControl installed) {
        control = Objects.requireNonNull(installed, "installed");
    }

    /** Forgets the control when the server stops. */
    public static void clear() {
        control = null;
    }

    /** @return the live control, empty on a server without developer tooling or between runs */
    public static Optional<HangarControl> control() {
        return Optional.ofNullable(control);
    }

    /** @return the panel's menu type */
    public static MenuType<HangarMenu> menuType() {
        return menuType;
    }

    static DimensionKey dimensionOf(ServerLevel level) {
        ResourceLocation location = level.dimension().location();
        return new DimensionKey(location.getNamespace(), location.getPath());
    }
}
