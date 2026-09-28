package dev.voidcraft.adapter.fabric.transit;

import dev.voidcraft.application.transit.TurboliftGateway;
import dev.voidcraft.application.transit.TurboliftRide;
import dev.voidcraft.application.transit.TurboliftRider;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.transit.TurboliftStop;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiConsumer;
import net.fabricmc.fabric.api.item.v1.FabricItemSettings;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder;
import net.fabricmc.fabric.api.screenhandler.v1.ExtendedScreenHandlerType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;

/**
 * Registers the turbolift pad (Issue #281): its block, item, block entity, and the car's menu, and
 * holds the gateway the composition root installs for each server run.
 */
public final class TurboliftRegistrations {

    /** The most stops a panel shows, which is also the most a client is ever sent. */
    public static final int MAX_BUTTONS = TurboliftStop.MAX_STOPS_PER_CAR;

    /** The pad block. */
    public static final Block TURBOLIFT_BLOCK = new TurboliftPadBlock(BlockBehaviour.Properties.of()
            .mapColor(MapColor.COLOR_LIGHT_BLUE)
            .strength(3.0f, 9.0f)
            .sound(SoundType.METAL)
            .lightLevel(state -> 7)
            .requiresCorrectToolForDrops());

    private static BlockEntityType<TurboliftPadBlockEntity> padBlockEntityType;
    private static MenuType<TurboliftMenu> menuType;
    private static volatile TurboliftGateway gateway;
    private static volatile BiConsumer<ServerPlayer, TurboliftRide.Arrived> arrivals = (rider, arrived) -> { };

    private TurboliftRegistrations() {
    }

    /** Registers the block, item, block entity type, menu type, and creative-tab entry, once. */
    public static void registerAll() {
        Registry.register(BuiltInRegistries.BLOCK, TurboliftIds.TURBOLIFT, TURBOLIFT_BLOCK);
        Registry.register(BuiltInRegistries.ITEM, TurboliftIds.TURBOLIFT,
                new BlockItem(TURBOLIFT_BLOCK, new FabricItemSettings()));
        padBlockEntityType = Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE, TurboliftIds.TURBOLIFT,
                FabricBlockEntityTypeBuilder.create(TurboliftPadBlockEntity::new, TURBOLIFT_BLOCK).build());
        menuType = Registry.register(BuiltInRegistries.MENU, TurboliftIds.TURBOLIFT,
                new ExtendedScreenHandlerType<>(TurboliftMenu::client));
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.FUNCTIONAL_BLOCKS)
                .register(entries -> entries.accept(TURBOLIFT_BLOCK));
    }

    /**
     * Installs this server run's gateway.
     *
     * @param installed the gateway
     */
    public static void install(TurboliftGateway installed) {
        gateway = Objects.requireNonNull(installed, "installed");
    }

    /**
     * Installs what is told of each rider who has just been moved, after the move: ADR-0079's
     * artificial gravity lands a held rider on the pad in the ship's own frame.
     *
     * @param listener told of each arrival, on the server thread
     */
    public static void onArrival(BiConsumer<ServerPlayer, TurboliftRide.Arrived> listener) {
        arrivals = Objects.requireNonNull(listener, "listener");
    }

    /** Forgets the gateway when the server stops. */
    public static void clear() {
        gateway = null;
        arrivals = (rider, arrived) -> { };
    }

    static void arrived(ServerPlayer rider, TurboliftRide.Arrived arrived) {
        arrivals.accept(rider, arrived);
    }

    /**
     * @param player a player
     * @return them as the gateway reads a rider: where the server has their eye
     */
    static TurboliftRider riderOf(ServerPlayer player) {
        return new TurboliftRider(dev.voidcraft.model.actor.ActorKeys.fromUuid(player.getUUID()),
                new dev.voidcraft.model.space.WorldPoint(player.getX(), player.getEyeY(), player.getZ()),
                player.getEyeHeight());
    }

    /** @return the live gateway, empty between server runs */
    public static Optional<TurboliftGateway> gateway() {
        return Optional.ofNullable(gateway);
    }

    /** @return the pad's block entity type */
    public static BlockEntityType<TurboliftPadBlockEntity> padBlockEntityType() {
        return padBlockEntityType;
    }

    /** @return the car panel's menu type */
    public static MenuType<TurboliftMenu> menuType() {
        return menuType;
    }

    /**
     * The name a builder gave the pad a level stores at a cell.
     *
     * <p>The cell is a ship-local cell, and a ship's blocks are stored at exactly that position:
     * {@code ShipLocatorPort.shipOwningPlacedBlock} answers a stored position with the same cell
     * as the ship-local one ({@code CoordinateSpace.MODEL}). A pad not loaded answers empty, and is
     * then labelled by its deck.
     *
     * @param server the running server
     * @param dimension the dimension the ship's blocks are stored in
     * @param cell the pad's cell
     * @return its name, empty when it has none or is not loaded
     */
    public static Optional<String> labelAt(MinecraftServer server, DimensionKey dimension, BlockCell cell) {
        Optional<ServerLevel> level = levelOf(server, dimension);
        if (level.isEmpty()) {
            return Optional.empty();
        }
        BlockPos pos = new BlockPos(cell.x(), cell.y(), cell.z());
        if (!level.orElseThrow().isLoaded(pos)) {
            return Optional.empty();
        }
        return level.orElseThrow().getBlockEntity(pos) instanceof TurboliftPadBlockEntity pad
                ? pad.label() : Optional.empty();
    }

    /**
     * Names a pad, as a renamed item placed there would have.
     *
     * @param level the level storing it
     * @param pos its stored position
     * @param name the name
     * @return true when a pad was there to name
     */
    public static boolean nameAt(ServerLevel level, BlockPos pos, String name) {
        if (level.getBlockEntity(pos) instanceof TurboliftPadBlockEntity pad) {
            pad.setLabel(name);
            return true;
        }
        return false;
    }

    static DimensionKey dimensionOf(ServerLevel level) {
        ResourceLocation location = level.dimension().location();
        return new DimensionKey(location.getNamespace(), location.getPath());
    }

    static Optional<ServerLevel> levelOf(MinecraftServer server, DimensionKey dimension) {
        return Optional.ofNullable(server.getLevel(ResourceKey.create(Registries.DIMENSION,
                new ResourceLocation(dimension.namespace(), dimension.path()))));
    }
}
