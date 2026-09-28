package dev.voidcraft.adapter.fabric.transit;

import dev.voidcraft.application.transit.TurboliftCar;
import dev.voidcraft.application.transit.TurboliftGateway;
import dev.voidcraft.application.transit.TurboliftRide;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.transit.TurboliftFault;
import dev.voidcraft.model.transit.TurboliftStop;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.screenhandler.v1.ExtendedScreenHandlerFactory;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/**
 * A turbolift car's panel (Issue #281, ADR-0075).
 *
 * <p>The server's menu keeps the list of stops it offered and the pad it was opened on. A button id
 * is only an index into that list, so the one thing a client can say is "the third stop you showed
 * me"; the gateway then re-checks the ride against authoritative state — the pad, the rider's
 * reach, the destination's service and headroom, the cooldown — and answers with where the rider's
 * feet go in the world now, or why not. The rider is moved here, on the server thread, and nobody
 * else is.
 */
public final class TurboliftMenu extends AbstractContainerMenu {

    private final BlockPos pos;
    private final TurboliftStop here;
    private final List<TurboliftStop> stops;
    private final Level level;

    private TurboliftMenu(int syncId, BlockPos pos, TurboliftStop here, List<TurboliftStop> stops, Level level) {
        super(TurboliftRegistrations.menuType(), syncId);
        this.pos = pos;
        this.here = here;
        this.stops = List.copyOf(stops);
        this.level = level;
    }

    /**
     * What opens a car's panel for one player.
     *
     * @param pos where the level stores the pad
     * @param car the car the gateway resolved there
     * @return the menu factory
     */
    static ExtendedScreenHandlerFactory factory(BlockPos pos, TurboliftCar car) {
        return new ExtendedScreenHandlerFactory() {
            @Override
            public void writeScreenOpeningData(ServerPlayer target, FriendlyByteBuf buf) {
                write(buf, pos, car.here(), car.stops());
            }

            @Override
            public Component getDisplayName() {
                return Component.translatable("screen.voidcraft.turbolift.title");
            }

            @Override
            public AbstractContainerMenu createMenu(int syncId, Inventory inventory, Player opener) {
                return new TurboliftMenu(syncId, pos, car.here(), car.stops(), opener.level());
            }
        };
    }

    /**
     * The client's menu, from what the server wrote when it opened it.
     *
     * @param syncId the sync id
     * @param inventory the player's inventory
     * @param buf the opening data
     * @return the menu
     */
    static TurboliftMenu client(int syncId, Inventory inventory, FriendlyByteBuf buf) {
        BlockPos pos = buf.readBlockPos();
        int hereIndex = buf.readVarInt();
        int count = Math.min(buf.readVarInt(), TurboliftRegistrations.MAX_BUTTONS);
        List<TurboliftStop> stops = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            stops.add(readStop(buf));
        }
        TurboliftStop here = stops.get(Math.max(0, Math.min(hereIndex, stops.size() - 1)));
        return new TurboliftMenu(syncId, pos, here, stops, inventory.player.level());
    }

    static void write(FriendlyByteBuf buf, BlockPos pos, TurboliftStop here, List<TurboliftStop> stops) {
        buf.writeBlockPos(pos);
        buf.writeVarInt(stops.indexOf(here));
        buf.writeVarInt(stops.size());
        for (TurboliftStop stop : stops) {
            buf.writeLong(stop.padKey());
            buf.writeInt(stop.cell().x());
            buf.writeInt(stop.cell().y());
            buf.writeInt(stop.cell().z());
            buf.writeVarInt(stop.deck());
            buf.writeUtf(stop.label(), TurboliftStop.MAX_LABEL_LENGTH);
        }
    }

    private static TurboliftStop readStop(FriendlyByteBuf buf) {
        long key = buf.readLong();
        BlockCell cell = new BlockCell(buf.readInt(), buf.readInt(), buf.readInt());
        int deck = buf.readVarInt();
        String label = buf.readUtf(TurboliftStop.MAX_LABEL_LENGTH);
        return new TurboliftStop(key, cell, deck, label);
    }

    /** @return the stop this car is at */
    public TurboliftStop here() {
        return here;
    }

    /** @return every stop, this one included, in deck order */
    public List<TurboliftStop> stops() {
        return stops;
    }

    @Override
    public boolean clickMenuButton(Player player, int id) {
        if (id < 0 || id >= stops.size()) {
            return false;
        }
        TurboliftStop wanted = stops.get(id);
        if (wanted.equals(here)) {
            return false;
        }
        if (!(level instanceof ServerLevel server) || !(player instanceof ServerPlayer rider)) {
            // The client's copy never moves anyone; it only reports the press.
            return true;
        }
        Optional<TurboliftGateway> gateway = TurboliftRegistrations.gateway();
        if (gateway.isEmpty()) {
            return false;
        }
        TurboliftRide ride = gateway.orElseThrow().ride(ActorKeys.fromUuid(rider.getUUID()),
                TurboliftRegistrations.dimensionOf(server), new BlockCell(pos.getX(), pos.getY(), pos.getZ()),
                wanted.padKey(), server.getServer().getTickCount());
        if (ride instanceof TurboliftRide.Refused refused) {
            refuse(rider, refused.fault());
            return false;
        }
        TurboliftRide.Arrived arrived = (TurboliftRide.Arrived) ride;
        Optional<ServerLevel> destination = TurboliftRegistrations.levelOf(server.getServer(), arrived.dimension());
        if (destination.isEmpty()) {
            refuse(rider, TurboliftFault.SHIP_UNAVAILABLE);
            return false;
        }
        WorldPoint feet = arrived.feet();
        rider.closeContainer();
        rider.teleportTo(destination.orElseThrow(), feet.x(), feet.y(), feet.z(), rider.getYRot(), rider.getXRot());
        rider.resetFallDistance();
        TurboliftRegistrations.arrived(rider, arrived);
        destination.orElseThrow().playSound(null, feet.x(), feet.y(), feet.z(), SoundEvents.BEACON_POWER_SELECT,
                SoundSource.PLAYERS, 0.5f, 1.6f);
        rider.displayClientMessage(Component.translatable("voidcraft.turbolift.arrived", arrived.stop().label()),
                true);
        return true;
    }

    private static void refuse(ServerPlayer rider, TurboliftFault fault) {
        rider.displayClientMessage(Component.translatable(fault.translationKey()), true);
    }

    @Override
    public boolean stillValid(Player player) {
        if (!(level.getBlockState(pos).getBlock() instanceof TurboliftPadBlock)) {
            return false;
        }
        if (!(level instanceof ServerLevel server)) {
            return true;
        }
        return TurboliftRegistrations.gateway()
                .map(gateway -> gateway.withinReach(ActorKeys.fromUuid(player.getUUID()),
                        TurboliftRegistrations.dimensionOf(server),
                        new BlockCell(pos.getX(), pos.getY(), pos.getZ())))
                .orElse(false);
    }

    @Override
    public ItemStack quickMoveStack(Player player, int slotIndex) {
        return ItemStack.EMPTY;
    }
}
