package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import net.fabricmc.fabric.api.item.v1.FabricItemSettings;
import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder;
import net.fabricmc.fabric.api.screenhandler.v1.ScreenHandlerRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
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
     * <p>Issue #163 shipped this {@link ControlSharing#SHARED}, because at the time nothing
     * Tactical did held a lease: a designation and the locks it produces are per observer (Issue
     * #36), not per hull, so two operators at two consoles never fought over anything. Issue #135
     * changes that premise — shield overcharge, weapon/launcher fire, and point-defense mode are
     * all hull-wide effects submitted through this same console — so Tactical now holds exactly
     * the kind of single contested lease {@link ControlSharing#EXCLUSIVE} exists for, the same
     * reason Helm's one pilot does not share the stick. See ADR-0047 Decision D1.
     */
    public static final Block TACTICAL_CONSOLE_BLOCK = new BridgeStationBlock(
            consoleProperties(), StationRoles.TACTICAL, ControlSharing.EXCLUSIVE);

    /** The physical Science console block. Several science operators may share the deck. */
    public static final Block SCIENCE_CONSOLE_BLOCK = new BridgeStationBlock(
            consoleProperties(), StationRoles.SCIENCE, ControlSharing.SHARED);

    /** The physical Captain console block. One command seat, matching Captain's takeover role. */
    public static final Block CAPTAIN_CONSOLE_BLOCK = new BridgeStationBlock(
            consoleProperties(), StationRoles.CAPTAIN, ControlSharing.EXCLUSIVE);

    /**
     * The physical Damage Control console block. {@link ControlSharing#SHARED}'s own javadoc names
     * two damage-control operators working the same deck as its canonical example.
     */
    public static final Block DAMAGE_CONTROL_CONSOLE_BLOCK = new BridgeStationBlock(
            consoleProperties(), StationRoles.DAMAGE_CONTROL, ControlSharing.SHARED);

    /** The physical external-view instrument block. */
    public static final Block VIEWPORT_BLOCK = new BridgeViewportBlock(consoleProperties());

    /** The physical hull-mounted exterior camera. */
    public static final Block HULL_CAMERA_BLOCK = new HullCameraBlock(consoleProperties());

    /** The physical exterior viewscreen tile. */
    public static final Block VIEWSCREEN_BLOCK = new ViewscreenBlock(consoleProperties());

    /**
     * The main viewer's console (ADR-0078): one-click views, tracking and zoom for the ship's screens.
     * {@link ControlSharing#SHARED}: two officers may work two viewer consoles, and every press is still
     * admitted against the pressing seat's own lease.
     */
    public static final Block VIEWSCREEN_CONSOLE_BLOCK = new BridgeStationBlock(
            consoleProperties(), StationRoles.VIEWSCREEN, ControlSharing.SHARED);

    /**
     * The Operations console (ADR-0119): the tractor beams, off Tactical. {@link ControlSharing#SHARED}: a beam
     * is commanded per emitter and every press is admitted against the pressing seat's own lease, so two
     * operators may work two consoles.
     */
    public static final Block OPERATIONS_CONSOLE_BLOCK = new BridgeStationBlock(
            consoleProperties(), StationRoles.OPERATIONS, ControlSharing.SHARED);

    /**
     * The Computer Station (ADR-0136 D3): COMMAND and VIEWSCREEN, shared so several crew can talk to the computer at
     * once. Every press and every Lumen request is still admitted against the seat's own lease.
     */
    public static final Block COMPUTER_STATION_BLOCK = new BridgeStationBlock(
            consoleProperties(), StationRoles.COMPUTER, ControlSharing.SHARED);

    /**
     * The Automation Console (ADR-0147): the AUTOMATION domain and the shared viewer, shared so several crew can read
     * and edit the ship's rules at once. Every edit is still admitted against the seat's own lease.
     */
    public static final Block AUTOMATION_CONSOLE_BLOCK = new BridgeStationBlock(
            consoleProperties(), StationRoles.AUTOMATION, ControlSharing.SHARED);

    /**
     * The Defense Console (ADR-0148): the DEFENSE domain, exclusive like the Tactical console, since the cloak and the
     * hull's polarization are one officer's decision at a time.
     */
    public static final Block DEFENSE_CONSOLE_BLOCK = new BridgeStationBlock(
            consoleProperties(), StationRoles.DEFENSE, ControlSharing.EXCLUSIVE);

    /**
     * The Transporter Operations console (ADR-0152): the TRANSPORTER domain, exclusive, since a transport is one
     * operator's sequence at a time.
     */
    public static final Block TRANSPORTER_CONSOLE_BLOCK = new BridgeStationBlock(
            consoleProperties(), StationRoles.TRANSPORTER, ControlSharing.EXCLUSIVE);

    private static BlockEntityType<BridgeStationBlockEntity> transporterConsoleBlockEntityType;
    private static MenuType<TransporterConsoleMenu> transporterConsoleMenuType;
    private static BlockEntityType<BridgeStationBlockEntity> helmStationBlockEntityType;
    private static BlockEntityType<BridgeStationBlockEntity> engineeringStationBlockEntityType;
    private static BlockEntityType<BridgeStationBlockEntity> tacticalStationBlockEntityType;
    private static BlockEntityType<BridgeStationBlockEntity> scienceStationBlockEntityType;
    private static BlockEntityType<BridgeStationBlockEntity> captainStationBlockEntityType;
    private static BlockEntityType<BridgeStationBlockEntity> damageControlStationBlockEntityType;
    private static BlockEntityType<BridgeViewportBlockEntity> viewportBlockEntityType;
    private static BlockEntityType<ViewscreenBlockEntity> viewscreenBlockEntityType;
    private static BlockEntityType<BridgeStationBlockEntity> viewscreenConsoleBlockEntityType;
    private static BlockEntityType<BridgeStationBlockEntity> operationsStationBlockEntityType;
    private static BlockEntityType<BridgeStationBlockEntity> computerStationBlockEntityType;
    private static BlockEntityType<BridgeStationBlockEntity> automationConsoleBlockEntityType;
    private static MenuType<EngineeringConsoleMenu> engineeringMenuType;
    private static MenuType<HelmConsoleMenu> helmMenuType;
    private static MenuType<TacticalConsoleMenu> tacticalMenuType;
    private static MenuType<ScienceConsoleMenu> scienceMenuType;
    private static MenuType<CaptainConsoleMenu> captainMenuType;
    private static MenuType<DamageControlConsoleMenu> damageControlMenuType;
    private static MenuType<BridgeViewportMenu> viewportMenuType;
    private static MenuType<ViewscreenMenu> viewscreenMenuType;
    private static MenuType<ViewscreenConsoleMenu> viewscreenConsoleMenuType;
    private static MenuType<OperationsConsoleMenu> operationsMenuType;
    private static MenuType<ComputerStationMenu> computerStationMenuType;
    private static MenuType<AutomationConsoleMenu> automationConsoleMenuType;
    private static BlockEntityType<BridgeStationBlockEntity> defenseConsoleBlockEntityType;
    private static MenuType<DefenseConsoleMenu> defenseConsoleMenuType;

    private BridgeRegistrations() {
    }

    /** Registers every block, item, block entity type, and menu type this issue adds. */
    public static void registerAll() {
        TargetSetPacket.register();
        TacticalGunPacket.register();
        TacticalFleetChannel.register();
        Registry.register(BuiltInRegistries.BLOCK, BridgeIds.HELM_CONSOLE, HELM_CONSOLE_BLOCK);
        Registry.register(BuiltInRegistries.BLOCK, BridgeIds.ENGINEERING_CONSOLE, ENGINEERING_CONSOLE_BLOCK);
        Registry.register(BuiltInRegistries.BLOCK, BridgeIds.TACTICAL_CONSOLE, TACTICAL_CONSOLE_BLOCK);
        Registry.register(BuiltInRegistries.BLOCK, BridgeIds.SCIENCE_CONSOLE, SCIENCE_CONSOLE_BLOCK);
        Registry.register(BuiltInRegistries.BLOCK, BridgeIds.CAPTAIN_CONSOLE, CAPTAIN_CONSOLE_BLOCK);
        Registry.register(
                BuiltInRegistries.BLOCK, BridgeIds.DAMAGE_CONTROL_CONSOLE, DAMAGE_CONTROL_CONSOLE_BLOCK);
        Registry.register(BuiltInRegistries.BLOCK, BridgeIds.VIEWPORT, VIEWPORT_BLOCK);
        Registry.register(BuiltInRegistries.BLOCK, BridgeIds.HULL_CAMERA, HULL_CAMERA_BLOCK);
        Registry.register(BuiltInRegistries.BLOCK, BridgeIds.VIEWSCREEN, VIEWSCREEN_BLOCK);
        Registry.register(BuiltInRegistries.BLOCK, BridgeIds.VIEWSCREEN_CONSOLE, VIEWSCREEN_CONSOLE_BLOCK);
        Registry.register(BuiltInRegistries.BLOCK, BridgeIds.OPERATIONS_CONSOLE, OPERATIONS_CONSOLE_BLOCK);
        Registry.register(BuiltInRegistries.BLOCK, BridgeIds.COMPUTER_STATION, COMPUTER_STATION_BLOCK);
        Registry.register(BuiltInRegistries.BLOCK, BridgeIds.AUTOMATION_CONSOLE, AUTOMATION_CONSOLE_BLOCK);
        Registry.register(BuiltInRegistries.BLOCK, BridgeIds.DEFENSE_CONSOLE, DEFENSE_CONSOLE_BLOCK);
        Registry.register(BuiltInRegistries.BLOCK, BridgeIds.TRANSPORTER_CONSOLE, TRANSPORTER_CONSOLE_BLOCK);

        Registry.register(BuiltInRegistries.ITEM, BridgeIds.HELM_CONSOLE,
                new BlockItem(HELM_CONSOLE_BLOCK, new FabricItemSettings()));
        Registry.register(BuiltInRegistries.ITEM, BridgeIds.ENGINEERING_CONSOLE,
                new BlockItem(ENGINEERING_CONSOLE_BLOCK, new FabricItemSettings()));
        Registry.register(BuiltInRegistries.ITEM, BridgeIds.TACTICAL_CONSOLE,
                new BlockItem(TACTICAL_CONSOLE_BLOCK, new FabricItemSettings()));
        Registry.register(BuiltInRegistries.ITEM, BridgeIds.SCIENCE_CONSOLE,
                new BlockItem(SCIENCE_CONSOLE_BLOCK, new FabricItemSettings()));
        Registry.register(BuiltInRegistries.ITEM, BridgeIds.CAPTAIN_CONSOLE,
                new BlockItem(CAPTAIN_CONSOLE_BLOCK, new FabricItemSettings()));
        Registry.register(BuiltInRegistries.ITEM, BridgeIds.DAMAGE_CONTROL_CONSOLE,
                new BlockItem(DAMAGE_CONTROL_CONSOLE_BLOCK, new FabricItemSettings()));
        Registry.register(BuiltInRegistries.ITEM, BridgeIds.VIEWPORT,
                new BlockItem(VIEWPORT_BLOCK, new FabricItemSettings()));
        Registry.register(BuiltInRegistries.ITEM, BridgeIds.HULL_CAMERA,
                new BlockItem(HULL_CAMERA_BLOCK, new FabricItemSettings()));
        Registry.register(BuiltInRegistries.ITEM, BridgeIds.VIEWSCREEN,
                new BlockItem(VIEWSCREEN_BLOCK, new FabricItemSettings()));
        Registry.register(BuiltInRegistries.ITEM, BridgeIds.VIEWSCREEN_CONSOLE,
                new BlockItem(VIEWSCREEN_CONSOLE_BLOCK, new FabricItemSettings()));
        Registry.register(BuiltInRegistries.ITEM, BridgeIds.OPERATIONS_CONSOLE,
                new BlockItem(OPERATIONS_CONSOLE_BLOCK, new FabricItemSettings()));
        Registry.register(BuiltInRegistries.ITEM, BridgeIds.COMPUTER_STATION,
                new BlockItem(COMPUTER_STATION_BLOCK, new FabricItemSettings()));
        Registry.register(BuiltInRegistries.ITEM, BridgeIds.AUTOMATION_CONSOLE,
                new BlockItem(AUTOMATION_CONSOLE_BLOCK, new FabricItemSettings()));
        Registry.register(BuiltInRegistries.ITEM, BridgeIds.DEFENSE_CONSOLE,
                new BlockItem(DEFENSE_CONSOLE_BLOCK, new FabricItemSettings()));
        Registry.register(BuiltInRegistries.ITEM, BridgeIds.TRANSPORTER_CONSOLE,
                new BlockItem(TRANSPORTER_CONSOLE_BLOCK, new FabricItemSettings()));

        // Every role needs its own BlockEntityType: a block entity is reconstructed from saved
        // NBT on every chunk load, which calls this factory with no reference to which physical
        // block is present, so one shared type with one hardcoded role would silently reassign
        // every console of one role to another on the next reload.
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
                                        StationRoles.TACTICAL, ControlSharing.EXCLUSIVE),
                                TACTICAL_CONSOLE_BLOCK)
                        .build());
        scienceStationBlockEntityType = Registry.register(
                BuiltInRegistries.BLOCK_ENTITY_TYPE,
                BridgeIds.SCIENCE_CONSOLE,
                FabricBlockEntityTypeBuilder.create(
                                (pos, state) -> new BridgeStationBlockEntity(
                                        scienceStationBlockEntityType, pos, state,
                                        StationRoles.SCIENCE, ControlSharing.SHARED),
                                SCIENCE_CONSOLE_BLOCK)
                        .build());
        captainStationBlockEntityType = Registry.register(
                BuiltInRegistries.BLOCK_ENTITY_TYPE,
                BridgeIds.CAPTAIN_CONSOLE,
                FabricBlockEntityTypeBuilder.create(
                                (pos, state) -> new BridgeStationBlockEntity(
                                        captainStationBlockEntityType, pos, state,
                                        StationRoles.CAPTAIN, ControlSharing.EXCLUSIVE),
                                CAPTAIN_CONSOLE_BLOCK)
                        .build());
        damageControlStationBlockEntityType = Registry.register(
                BuiltInRegistries.BLOCK_ENTITY_TYPE,
                BridgeIds.DAMAGE_CONTROL_CONSOLE,
                FabricBlockEntityTypeBuilder.create(
                                (pos, state) -> new BridgeStationBlockEntity(
                                        damageControlStationBlockEntityType, pos, state,
                                        StationRoles.DAMAGE_CONTROL, ControlSharing.SHARED),
                                DAMAGE_CONTROL_CONSOLE_BLOCK)
                        .build());
        viewscreenConsoleBlockEntityType = Registry.register(
                BuiltInRegistries.BLOCK_ENTITY_TYPE,
                BridgeIds.VIEWSCREEN_CONSOLE,
                FabricBlockEntityTypeBuilder.create(
                                (pos, state) -> new BridgeStationBlockEntity(
                                        viewscreenConsoleBlockEntityType, pos, state,
                                        StationRoles.VIEWSCREEN, ControlSharing.SHARED),
                                VIEWSCREEN_CONSOLE_BLOCK)
                        .build());
        operationsStationBlockEntityType = Registry.register(
                BuiltInRegistries.BLOCK_ENTITY_TYPE,
                BridgeIds.OPERATIONS_CONSOLE,
                FabricBlockEntityTypeBuilder.create(
                                (pos, state) -> new BridgeStationBlockEntity(
                                        operationsStationBlockEntityType, pos, state,
                                        StationRoles.OPERATIONS, ControlSharing.SHARED),
                                OPERATIONS_CONSOLE_BLOCK)
                        .build());
        computerStationBlockEntityType = Registry.register(
                BuiltInRegistries.BLOCK_ENTITY_TYPE,
                BridgeIds.COMPUTER_STATION,
                FabricBlockEntityTypeBuilder.create(
                                (pos, state) -> new BridgeStationBlockEntity(
                                        computerStationBlockEntityType, pos, state,
                                        StationRoles.COMPUTER, ControlSharing.SHARED),
                                COMPUTER_STATION_BLOCK)
                        .build());
        automationConsoleBlockEntityType = Registry.register(
                BuiltInRegistries.BLOCK_ENTITY_TYPE,
                BridgeIds.AUTOMATION_CONSOLE,
                FabricBlockEntityTypeBuilder.create(
                                (pos, state) -> new BridgeStationBlockEntity(
                                        automationConsoleBlockEntityType, pos, state,
                                        StationRoles.AUTOMATION, ControlSharing.SHARED),
                                AUTOMATION_CONSOLE_BLOCK)
                        .build());
        defenseConsoleBlockEntityType = Registry.register(
                BuiltInRegistries.BLOCK_ENTITY_TYPE,
                BridgeIds.DEFENSE_CONSOLE,
                FabricBlockEntityTypeBuilder.create(
                                (pos, state) -> new BridgeStationBlockEntity(
                                        defenseConsoleBlockEntityType, pos, state,
                                        StationRoles.DEFENSE, ControlSharing.EXCLUSIVE),
                                DEFENSE_CONSOLE_BLOCK)
                        .build());
        transporterConsoleBlockEntityType = Registry.register(
                BuiltInRegistries.BLOCK_ENTITY_TYPE,
                BridgeIds.TRANSPORTER_CONSOLE,
                FabricBlockEntityTypeBuilder.create(
                                (pos, state) -> new BridgeStationBlockEntity(
                                        transporterConsoleBlockEntityType, pos, state,
                                        StationRoles.TRANSPORTER, ControlSharing.EXCLUSIVE),
                                TRANSPORTER_CONSOLE_BLOCK)
                        .build());
        viewportBlockEntityType = Registry.register(
                BuiltInRegistries.BLOCK_ENTITY_TYPE,
                BridgeIds.VIEWPORT,
                FabricBlockEntityTypeBuilder.create(BridgeViewportBlockEntity::new, VIEWPORT_BLOCK).build());
        viewscreenBlockEntityType = Registry.register(
                BuiltInRegistries.BLOCK_ENTITY_TYPE,
                BridgeIds.VIEWSCREEN,
                FabricBlockEntityTypeBuilder.create(ViewscreenBlockEntity::new, VIEWSCREEN_BLOCK).build());

        // ScreenHandlerRegistry.registerSimple performs its own registry registration; wrapping
        // its result in a second Registry.register call would register the id twice.
        engineeringMenuType =
                ScreenHandlerRegistry.registerSimple(BridgeIds.ENGINEERING_CONSOLE, EngineeringConsoleMenu::new);
        helmMenuType = ScreenHandlerRegistry.registerSimple(BridgeIds.HELM_CONSOLE, HelmConsoleMenu::new);
        tacticalMenuType =
                ScreenHandlerRegistry.registerSimple(BridgeIds.TACTICAL_CONSOLE, TacticalConsoleMenu::new);
        scienceMenuType =
                ScreenHandlerRegistry.registerSimple(BridgeIds.SCIENCE_CONSOLE, ScienceConsoleMenu::new);
        captainMenuType =
                ScreenHandlerRegistry.registerSimple(BridgeIds.CAPTAIN_CONSOLE, CaptainConsoleMenu::new);
        damageControlMenuType = ScreenHandlerRegistry.registerSimple(
                BridgeIds.DAMAGE_CONTROL_CONSOLE, DamageControlConsoleMenu::new);
        viewportMenuType = ScreenHandlerRegistry.registerSimple(BridgeIds.VIEWPORT, BridgeViewportMenu::new);
        viewscreenMenuType = ScreenHandlerRegistry.registerSimple(BridgeIds.VIEWSCREEN, ViewscreenMenu::new);
        viewscreenConsoleMenuType = ScreenHandlerRegistry.registerSimple(
                BridgeIds.VIEWSCREEN_CONSOLE, ViewscreenConsoleMenu::new);
        operationsMenuType = ScreenHandlerRegistry.registerSimple(
                BridgeIds.OPERATIONS_CONSOLE, OperationsConsoleMenu::new);
        computerStationMenuType = ScreenHandlerRegistry.registerSimple(
                BridgeIds.COMPUTER_STATION, ComputerStationMenu::new);
        automationConsoleMenuType = ScreenHandlerRegistry.registerSimple(
                BridgeIds.AUTOMATION_CONSOLE, AutomationConsoleMenu::new);
        defenseConsoleMenuType = ScreenHandlerRegistry.registerSimple(
                BridgeIds.DEFENSE_CONSOLE, DefenseConsoleMenu::new);
        transporterConsoleMenuType = ScreenHandlerRegistry.registerSimple(
                BridgeIds.TRANSPORTER_CONSOLE, TransporterConsoleMenu::new);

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
     * The Science console's block entity type.
     *
     * @return the type
     */
    public static BlockEntityType<BridgeStationBlockEntity> scienceStationBlockEntityType() {
        return scienceStationBlockEntityType;
    }

    /**
     * The Captain console's block entity type.
     *
     * @return the type
     */
    public static BlockEntityType<BridgeStationBlockEntity> captainStationBlockEntityType() {
        return captainStationBlockEntityType;
    }

    /**
     * The Damage Control console's block entity type.
     *
     * @return the type
     */
    public static BlockEntityType<BridgeStationBlockEntity> damageControlStationBlockEntityType() {
        return damageControlStationBlockEntityType;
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
     * The viewscreen block entity type.
     *
     * @return the registered type
     */
    public static BlockEntityType<ViewscreenBlockEntity> viewscreenBlockEntityType() {
        return viewscreenBlockEntityType;
    }

    /**
     * This role's registered block entity type, the single dispatch point {@link
     * BridgeStationBlock#newBlockEntity} uses so a seventh role added later changes one place.
     *
     * @param role the console's role
     * @return the matching block entity type
     * @throws IllegalArgumentException if the role has no registered console block entity type
     */
    public static BlockEntityType<BridgeStationBlockEntity> stationBlockEntityTypeFor(StationRole role) {
        if (role.equals(StationRoles.HELM)) {
            return helmStationBlockEntityType;
        } else if (role.equals(StationRoles.ENGINEERING)) {
            return engineeringStationBlockEntityType;
        } else if (role.equals(StationRoles.TACTICAL)) {
            return tacticalStationBlockEntityType;
        } else if (role.equals(StationRoles.SCIENCE)) {
            return scienceStationBlockEntityType;
        } else if (role.equals(StationRoles.CAPTAIN)) {
            return captainStationBlockEntityType;
        } else if (role.equals(StationRoles.DAMAGE_CONTROL)) {
            return damageControlStationBlockEntityType;
        } else if (role.equals(StationRoles.VIEWSCREEN)) {
            return viewscreenConsoleBlockEntityType;
        } else if (role.equals(StationRoles.OPERATIONS)) {
            return operationsStationBlockEntityType;
        } else if (role.equals(StationRoles.COMPUTER)) {
            // ADR-0136 D3. Without this branch the Computer Station could not be placed at all: newBlockEntity
            // threw, and every built-in hull's fit step failed with it (ConsoleBlockEntityRegistrationTest).
            return computerStationBlockEntityType;
        } else if (role.equals(StationRoles.AUTOMATION)) {
            // ADR-0147: without this branch the Automation Console could not be placed, and every hull fitted with
            // one would fail its fit step.
            return automationConsoleBlockEntityType;
        } else if (role.equals(StationRoles.DEFENSE)) {
            // ADR-0148: without this branch the Defense Console could not be placed.
            return defenseConsoleBlockEntityType;
        } else if (role.equals(StationRoles.TRANSPORTER)) {
            // ADR-0152: without this branch the Transporter Operations console could not be placed.
            return transporterConsoleBlockEntityType;
        }
        throw new IllegalArgumentException("no registered bridge station block entity type for " + role);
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
     * The Operations console menu type (ADR-0119).
     *
     * @return the type
     */
    public static MenuType<OperationsConsoleMenu> operationsMenuType() {
        return operationsMenuType;
    }

    /**
     * The Computer Station's menu type (ADR-0136).
     *
     * @return the type
     */
    public static MenuType<ComputerStationMenu> computerStationMenuType() {
        return computerStationMenuType;
    }

    /**
     * The Transporter Operations console's menu type (ADR-0152).
     *
     * @return the type
     */
    public static MenuType<TransporterConsoleMenu> transporterConsoleMenuType() {
        return transporterConsoleMenuType;
    }

    /**
     * The Transporter Operations console's block entity type (ADR-0152).
     *
     * @return the type
     */
    public static BlockEntityType<BridgeStationBlockEntity> transporterConsoleBlockEntityType() {
        return transporterConsoleBlockEntityType;
    }

    /**
     * The Defense Console's menu type (ADR-0148).
     *
     * @return the type
     */
    public static MenuType<DefenseConsoleMenu> defenseConsoleMenuType() {
        return defenseConsoleMenuType;
    }

    /**
     * The Defense Console's block entity type (ADR-0148).
     *
     * @return the type
     */
    public static BlockEntityType<BridgeStationBlockEntity> defenseConsoleBlockEntityType() {
        return defenseConsoleBlockEntityType;
    }

    /**
     * The Automation Console's menu type (ADR-0147).
     *
     * @return the type
     */
    public static MenuType<AutomationConsoleMenu> automationConsoleMenuType() {
        return automationConsoleMenuType;
    }

    /**
     * The Automation Console's block entity type (ADR-0147).
     *
     * @return the type
     */
    public static BlockEntityType<BridgeStationBlockEntity> automationConsoleBlockEntityType() {
        return automationConsoleBlockEntityType;
    }

    /**
     * The Computer Station's block entity type (ADR-0136).
     *
     * @return the type
     */
    public static BlockEntityType<BridgeStationBlockEntity> computerStationBlockEntityType() {
        return computerStationBlockEntityType;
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
     * The Science console menu type.
     *
     * @return the type
     */
    public static MenuType<ScienceConsoleMenu> scienceMenuType() {
        return scienceMenuType;
    }

    /**
     * The Captain console menu type.
     *
     * @return the type
     */
    public static MenuType<CaptainConsoleMenu> captainMenuType() {
        return captainMenuType;
    }

    /**
     * The Damage Control console menu type.
     *
     * @return the type
     */
    public static MenuType<DamageControlConsoleMenu> damageControlMenuType() {
        return damageControlMenuType;
    }

    /**
     * The viewport menu type.
     *
     * @return the type
     */
    public static MenuType<BridgeViewportMenu> viewportMenuType() {
        return viewportMenuType;
    }

    /**
     * The full-screen viewscreen menu type.
     *
     * @return the registered type
     */
    public static MenuType<ViewscreenMenu> viewscreenMenuType() {
        return viewscreenMenuType;
    }

    /**
     * The Operations console's block entity type (ADR-0119).
     *
     * @return the registered type
     */
    public static BlockEntityType<BridgeStationBlockEntity> operationsStationBlockEntityType() {
        return operationsStationBlockEntityType;
    }

    /**
     * The viewscreen console's block entity type.
     *
     * @return the registered type
     */
    public static BlockEntityType<BridgeStationBlockEntity> viewscreenConsoleBlockEntityType() {
        return viewscreenConsoleBlockEntityType;
    }

    /**
     * The viewscreen console's menu type.
     *
     * @return the registered type
     */
    public static MenuType<ViewscreenConsoleMenu> viewscreenConsoleMenuType() {
        return viewscreenConsoleMenuType;
    }

    private static BlockBehaviour.Properties consoleProperties() {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.COLOR_CYAN)
                .strength(3.5f, 6.0f)
                .sound(SoundType.METAL)
                .lightLevel(state -> state.hasProperty(BridgeStationBlock.ALERT_LEVEL)
                        ? dev.voidcraft.model.presentation.EmissiveAppearance.alertLight(
                                state.getValue(BridgeStationBlock.ALERT_LEVEL))
                        : 3)
                .requiresCorrectToolForDrops();
    }
}
