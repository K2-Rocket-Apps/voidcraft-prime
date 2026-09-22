package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.StationRoles;
import net.fabricmc.fabric.api.item.v1.FabricItemSettings;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder;
import net.fabricmc.fabric.api.screenhandler.v1.ScreenHandlerRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;

/**
 * Registers the physical bridge station blocks, items, block entity type, and menu types.
 *
 * <p>Called once from {@code VoidcraftBootstrap.onInitialize()}, the common entrypoint: none of
 * these registries are client-only, so registering them there (rather than only when a server
 * starts) is what makes the blocks placeable and the menus openable on a dedicated server.
 */
public final class BridgeRegistrations {

    /** The physical Helm console block. */
    public static final Block HELM_CONSOLE_BLOCK = new BridgeStationBlock(
            consoleProperties(), StationRoles.HELM, ControlSharing.EXCLUSIVE);

    /** The physical Engineering console block. */
    public static final Block ENGINEERING_CONSOLE_BLOCK = new BridgeStationBlock(
            consoleProperties(), StationRoles.ENGINEERING, ControlSharing.SHARED);

    /**
     * The physical Tactical console block.
     *
     * <p>Shared rather than exclusive: {@link ControlSharing#EXCLUSIVE} exists for Helm's single
     * flight token, and nothing Tactical does holds one. Two operators at two Tactical consoles
     * each designate their own target and see their own locks, because a designation and the locks
     * it produces are per observer (Issue #36) rather than per hull.
     */
    public static final Block TACTICAL_CONSOLE_BLOCK = new BridgeStationBlock(
            consoleProperties(), StationRoles.TACTICAL, ControlSharing.SHARED);

    /** The physical external-view instrument block. */
    public static final Block VIEWPORT_BLOCK = new BridgeViewportBlock(consoleProperties());

    private static BlockEntityType<BridgeStationBlockEntity> helmStationBlockEntityType;
    private static BlockEntityType<BridgeStationBlockEntity> engineeringStationBlockEntityType;
    private static BlockEntityType<BridgeStationBlockEntity> tacticalStationBlockEntityType;
    private static BlockEntityType<BridgeViewportBlockEntity> viewportBlockEntityType;
    private static MenuType<EngineeringConsoleMenu> engineeringMenuType;
    private static MenuType<HelmConsoleMenu> helmMenuType;
    private static MenuType<TacticalConsoleMenu> tacticalMenuType;
    private static MenuType<BridgeViewportMenu> viewportMenuType;

    private BridgeRegistrations() {
    }

    /** Registers every block, item, block entity type, and menu type this issue adds. */
    public static void registerAll() {
        Registry.register(BuiltInRegistries.BLOCK, BridgeIds.HELM_CONSOLE, HELM_CONSOLE_BLOCK);
        Registry.register(BuiltInRegistries.BLOCK, BridgeIds.ENGINEERING_CONSOLE, ENGINEERING_CONSOLE_BLOCK);
        Registry.register(BuiltInRegistries.BLOCK, BridgeIds.TACTICAL_CONSOLE, TACTICAL_CONSOLE_BLOCK);
        Registry.register(BuiltInRegistries.BLOCK, BridgeIds.VIEWPORT, VIEWPORT_BLOCK);

        Registry.register(BuiltInRegistries.ITEM, BridgeIds.HELM_CONSOLE,
                new BlockItem(HELM_CONSOLE_BLOCK, new FabricItemSettings()));
        Registry.register(BuiltInRegistries.ITEM, BridgeIds.ENGINEERING_CONSOLE,
                new BlockItem(ENGINEERING_CONSOLE_BLOCK, new FabricItemSettings()));
        Registry.register(BuiltInRegistries.ITEM, BridgeIds.TACTICAL_CONSOLE,
                new BlockItem(TACTICAL_CONSOLE_BLOCK, new FabricItemSettings()));
        Registry.register(BuiltInRegistries.ITEM, BridgeIds.VIEWPORT,
                new BlockItem(VIEWPORT_BLOCK, new FabricItemSettings()));

        // Helm and Engineering each need their own BlockEntityType: a block entity is
        // reconstructed from saved NBT on every chunk load, which calls this factory with no
        // reference to which physical block is present, so one shared type with one hardcoded
        // role would silently reassign every Helm console to Engineering on the next reload.
        helmStationBlockEntityType = Registry.register(
                BuiltInRegistries.BLOCK_ENTITY_TYPE,
                BridgeIds.HELM_CONSOLE,
                FabricBlockEntityTypeBuilder.create(
                                (pos, state) -> new BridgeStationBlockEntity(
                                        helmStationBlockEntityType, pos, state,
                                        StationRoles.HELM, ControlSharing.EXCLUSIVE),
                                HELM_CONSOLE_BLOCK)
                        .build());
        engineeringStationBlockEntityType = Registry.register(
                BuiltInRegistries.BLOCK_ENTITY_TYPE,
                BridgeIds.ENGINEERING_CONSOLE,
                FabricBlockEntityTypeBuilder.create(
                                (pos, state) -> new BridgeStationBlockEntity(
                                        engineeringStationBlockEntityType, pos, state,
                                        StationRoles.ENGINEERING, ControlSharing.SHARED),
                                ENGINEERING_CONSOLE_BLOCK)
                        .build());
        tacticalStationBlockEntityType = Registry.register(
                BuiltInRegistries.BLOCK_ENTITY_TYPE,
                BridgeIds.TACTICAL_CONSOLE,
                FabricBlockEntityTypeBuilder.create(
                                (pos, state) -> new BridgeStationBlockEntity(
                                        tacticalStationBlockEntityType, pos, state,
                                        StationRoles.TACTICAL, ControlSharing.SHARED),
                                TACTICAL_CONSOLE_BLOCK)
                        .build());
        viewportBlockEntityType = Registry.register(
                BuiltInRegistries.BLOCK_ENTITY_TYPE,
                BridgeIds.VIEWPORT,
                FabricBlockEntityTypeBuilder.create(BridgeViewportBlockEntity::new, VIEWPORT_BLOCK).build());

        // ScreenHandlerRegistry.registerSimple performs its own registry registration; wrapping
        // its result in a second Registry.register call would register the id twice.
        engineeringMenuType =
                ScreenHandlerRegistry.registerSimple(BridgeIds.ENGINEERING_CONSOLE, EngineeringConsoleMenu::new);
        helmMenuType = ScreenHandlerRegistry.registerSimple(BridgeIds.HELM_CONSOLE, HelmConsoleMenu::new);
        tacticalMenuType =
                ScreenHandlerRegistry.registerSimple(BridgeIds.TACTICAL_CONSOLE, TacticalConsoleMenu::new);
        viewportMenuType = ScreenHandlerRegistry.registerSimple(BridgeIds.VIEWPORT, BridgeViewportMenu::new);

        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.REDSTONE_BLOCKS).register(entries -> {
            entries.accept(HELM_CONSOLE_BLOCK);
            entries.accept(ENGINEERING_CONSOLE_BLOCK);
            entries.accept(TACTICAL_CONSOLE_BLOCK);
            entries.accept(VIEWPORT_BLOCK);
        });
    }

    /**
     * The Helm console's block entity type.
     *
     * @return the type
     */
    public static BlockEntityType<BridgeStationBlockEntity> helmStationBlockEntityType() {
        return helmStationBlockEntityType;
    }

    /**
     * The Engineering console's block entity type.
     *
     * @return the type
     */
    public static BlockEntityType<BridgeStationBlockEntity> engineeringStationBlockEntityType() {
        return engineeringStationBlockEntityType;
    }

    /**
     * The Tactical console's block entity type.
     *
     * @return the type
     */
    public static BlockEntityType<BridgeStationBlockEntity> tacticalStationBlockEntityType() {
        return tacticalStationBlockEntityType;
    }

    /**
     * The viewport block entity type.
     *
     * @return the type
     */
    public static BlockEntityType<BridgeViewportBlockEntity> viewportBlockEntityType() {
        return viewportBlockEntityType;
    }

    /**
     * The Engineering console menu type.
     *
     * @return the type
     */
    public static MenuType<EngineeringConsoleMenu> engineeringMenuType() {
        return engineeringMenuType;
    }

    /**
     * The Helm console menu type.
     *
     * @return the type
     */
    public static MenuType<HelmConsoleMenu> helmMenuType() {
        return helmMenuType;
    }

    /**
     * The Tactical console menu type.
     *
     * @return the type
     */
    public static MenuType<TacticalConsoleMenu> tacticalMenuType() {
        return tacticalMenuType;
    }

    /**
     * The viewport menu type.
     *
     * @return the type
     */
    public static MenuType<BridgeViewportMenu> viewportMenuType() {
        return viewportMenuType;
    }

    private static BlockBehaviour.Properties consoleProperties() {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.COLOR_CYAN)
                .strength(3.5f, 6.0f)
                .sound(SoundType.METAL)
                .lightLevel(state -> state.hasProperty(BridgeStationBlock.ALERT_LEVEL)
                        ? state.getValue(BridgeStationBlock.ALERT_LEVEL) * 5
                        : 3)
                .requiresCorrectToolForDrops();
    }
}
