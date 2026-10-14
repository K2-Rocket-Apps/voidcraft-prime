package dev.voidcraft.adapter.fabric.seat;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.application.seat.SeatGateway;
import dev.voidcraft.application.seat.SeatStand;
import dev.voidcraft.contract.seat.SeatCodec;
import dev.voidcraft.contract.seat.SeatCommand;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.StationRoles;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiConsumer;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.item.v1.FabricItemSettings;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricEntityTypeBuilder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Registers the physical chairs (ADR-0125, ADR-0126): their blocks, items, block entity types, the seat entity, and
 * the seat channel's server receiver; and holds the gateway the composition root installs for each server run.
 */
public final class SeatRegistrations {

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/seat");
    private static final SeatCodec CODEC = new SeatCodec();

    /** A single-seat ship's Conn chair. EXCLUSIVE: one pilot holds the whole ship. */
    public static final CommandSeatBlock CONN_SEAT_BLOCK =
            new CommandSeatBlock(chairProperties(), StationRoles.CONN, ControlSharing.EXCLUSIVE);

    /** A crewed bridge's Captain's chair. EXCLUSIVE, as the Captain's console is. */
    public static final CommandSeatBlock COMMAND_CHAIR_BLOCK =
            new CommandSeatBlock(chairProperties(), StationRoles.CAPTAIN, ControlSharing.EXCLUSIVE);

    /** The Conn seat's backrest. No item: it is placed with its seat. */
    public static final SeatBackBlock CONN_SEAT_BACK_BLOCK = new SeatBackBlock(chairProperties().noLootTable());

    /** The Captain's chair's backrest. No item: it is placed with its seat. */
    public static final SeatBackBlock COMMAND_CHAIR_BACK_BLOCK = new SeatBackBlock(chairProperties().noLootTable());

    private static BlockEntityType<BridgeStationBlockEntity> connSeatType;
    private static BlockEntityType<BridgeStationBlockEntity> commandChairType;
    private static EntityType<VoidcraftSeatEntity> seatEntityType;
    private static volatile SeatGateway gateway;
    private static volatile BiConsumer<ServerPlayer, SeatStand> stood = (player, stand) -> { };

    private SeatRegistrations() {
    }

    private static BlockBehaviour.Properties chairProperties() {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.COLOR_GRAY)
                .strength(3.0f, 9.0f)
                .sound(SoundType.METAL)
                .noOcclusion()
                .lightLevel(state -> 3)
                .requiresCorrectToolForDrops();
    }

    /** Registers the blocks, items, block entity types, entity type, channel receiver and creative entries, once. */
    public static void registerAll() {
        Registry.register(BuiltInRegistries.BLOCK, SeatIds.CONN_SEAT, CONN_SEAT_BLOCK);
        Registry.register(BuiltInRegistries.BLOCK, SeatIds.COMMAND_CHAIR, COMMAND_CHAIR_BLOCK);
        Registry.register(BuiltInRegistries.BLOCK, SeatIds.CONN_SEAT_BACK, CONN_SEAT_BACK_BLOCK);
        Registry.register(BuiltInRegistries.BLOCK, SeatIds.COMMAND_CHAIR_BACK, COMMAND_CHAIR_BACK_BLOCK);
        Registry.register(BuiltInRegistries.ITEM, SeatIds.CONN_SEAT,
                new BlockItem(CONN_SEAT_BLOCK, new FabricItemSettings()));
        Registry.register(BuiltInRegistries.ITEM, SeatIds.COMMAND_CHAIR,
                new BlockItem(COMMAND_CHAIR_BLOCK, new FabricItemSettings()));
        // One type per chair, as every console role has its own: a block entity is rebuilt from saved NBT with no
        // reference to which block is present, so a shared type would reassign one chair's role to the other's.
        connSeatType = Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE, SeatIds.CONN_SEAT,
                FabricBlockEntityTypeBuilder.create((pos, state) -> new BridgeStationBlockEntity(
                        connSeatType, pos, state, StationRoles.CONN, ControlSharing.EXCLUSIVE),
                        CONN_SEAT_BLOCK).build());
        commandChairType = Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE, SeatIds.COMMAND_CHAIR,
                FabricBlockEntityTypeBuilder.create((pos, state) -> new BridgeStationBlockEntity(
                        commandChairType, pos, state, StationRoles.CAPTAIN, ControlSharing.EXCLUSIVE),
                        COMMAND_CHAIR_BLOCK).build());
        seatEntityType = Registry.register(BuiltInRegistries.ENTITY_TYPE, SeatIds.SEAT_ENTITY,
                FabricEntityTypeBuilder.<VoidcraftSeatEntity>create(MobCategory.MISC, VoidcraftSeatEntity::new)
                        .dimensions(EntityDimensions.fixed(0.25f, 0.25f))
                        .disableSaving()
                        .disableSummon()
                        .fireImmune()
                        .trackRangeBlocks(64)
                        .trackedUpdateRate(10)
                        .build());
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.FUNCTIONAL_BLOCKS).register(entries -> {
            entries.accept(CONN_SEAT_BLOCK);
            entries.accept(COMMAND_CHAIR_BLOCK);
        });
        ServerPlayNetworking.registerGlobalReceiver(SeatIds.SEAT_COMMAND, (server, player, handler, buf, sender) -> {
            byte[] bytes;
            try {
                bytes = buf.readByteArray(SeatCodec.MAX_COMMAND_BYTES);
            } catch (RuntimeException oversized) {
                bytes = null;
            }
            Optional<SeatCommand> command = decode(bytes, player);
            // Decoded on the network thread; acted on only on the server thread.
            command.ifPresent(request -> server.execute(() -> SeatService.handle(player, request)));
        });
    }

    private static Optional<SeatCommand> decode(byte[] bytes, ServerPlayer player) {
        if (bytes == null) {
            LOG.debug("dropped an oversized seat command from {}", player.getGameProfile().getName());
            return Optional.empty();
        }
        try {
            return Optional.of(CODEC.decodeCommand(bytes));
        } catch (IllegalArgumentException malformed) {
            LOG.debug("dropped a malformed seat command from {}: {}", player.getGameProfile().getName(),
                    malformed.getMessage());
            return Optional.empty();
        } catch (RuntimeException malformed) {
            LOG.debug("dropped an unreadable seat command from {}", player.getGameProfile().getName());
            return Optional.empty();
        }
    }

    /**
     * Installs this server run's seat gateway and the hook told whenever a player is stood up through a ship's frame
     * (the composition root passes the crew-gravity placement, ADR-0075).
     *
     * @param installed the gateway
     * @param onStood what to tell when a player is put on the deck
     */
    public static void install(SeatGateway installed, BiConsumer<ServerPlayer, SeatStand> onStood) {
        gateway = Objects.requireNonNull(installed, "installed");
        stood = Objects.requireNonNull(onStood, "onStood");
    }

    /** Forgets this server run's gateway when it stops. */
    public static void uninstall() {
        gateway = null;
        stood = (player, stand) -> { };
        SeatService.reset();
    }

    static Optional<SeatGateway> gateway() {
        return Optional.ofNullable(gateway);
    }

    static void stood(ServerPlayer player, SeatStand stand) {
        stood.accept(player, stand);
    }

    /** @return the seat entity type */
    public static EntityType<VoidcraftSeatEntity> seatEntityType() {
        return seatEntityType;
    }

    /**
     * @param seat a chair's seat block
     * @return its backrest block
     */
    static SeatBackBlock backOf(CommandSeatBlock seat) {
        return seat == COMMAND_CHAIR_BLOCK ? COMMAND_CHAIR_BACK_BLOCK : CONN_SEAT_BACK_BLOCK;
    }

    /**
     * @param block a chair block
     * @return its block entity type
     */
    public static BlockEntityType<BridgeStationBlockEntity> blockEntityTypeFor(Block block) {
        if (block == CONN_SEAT_BLOCK) {
            return connSeatType;
        }
        if (block == COMMAND_CHAIR_BLOCK) {
            return commandChairType;
        }
        throw new IllegalArgumentException("not a chair: " + block);
    }
}
