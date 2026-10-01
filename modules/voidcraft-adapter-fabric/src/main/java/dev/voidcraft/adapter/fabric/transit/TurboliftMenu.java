package dev.voidcraft.adapter.fabric.transit;

import dev.voidcraft.application.transit.TurboliftCar;
import dev.voidcraft.application.transit.TurboliftGateway;
import dev.voidcraft.application.transit.TurboliftRide;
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
 *
 * <p>A client is sent only what its panel shows: each stop's label and deck, and which one it is
 * at. A pad's key and ship-local cell stay on the server, because a ship's interior layout is
 * exactly what ADR-0033 and ADR-0040 keep from anyone who is not meant to have it.
 */
public final class TurboliftMenu extends AbstractContainerMenu {

    /**
     * One stop as a panel shows it.
     *
     * @param label its label
     * @param deck its deck, counted from the top
     */
    public record Shown(String label, int deck) {
    }

    private final BlockPos pos;
    private final int hereIndex;
    private final List<Shown> shown;
    /** The stops themselves, on the server's menu only; the client's copy holds none. */
    private final List<TurboliftStop> stops;
    private final Level level;

    private TurboliftMenu(int syncId, BlockPos pos, int hereIndex, List<Shown> shown, List<TurboliftStop> stops,
            Level level) {
        super(TurboliftRegistrations.menuType(), syncId);
        this.pos = pos;
        this.hereIndex = hereIndex;
        this.shown = List.copyOf(shown);
        this.stops = List.copyOf(stops);
        this.level = level;
    }

    private static List<Shown> shownOf(List<TurboliftStop> stops) {
        return stops.stream().map(stop -> new Shown(stop.label(), stop.deck())).toList();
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
                write(buf, pos, car.stops().indexOf(car.here()), shownOf(car.stops()));
            }

            @Override
            public Component getDisplayName() {
                return Component.translatable("screen.voidcraft.turbolift.title");
            }

            @Override
            public AbstractContainerMenu createMenu(int syncId, Inventory inventory, Player opener) {
                return new TurboliftMenu(syncId, pos, car.stops().indexOf(car.here()), shownOf(car.stops()),
                        car.stops(), opener.level());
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
        List<Shown> shown = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int deck = buf.readVarInt();
            shown.add(new Shown(buf.readUtf(TurboliftStop.MAX_LABEL_LENGTH), deck));
        }
        return new TurboliftMenu(syncId, pos, Math.max(0, Math.min(hereIndex, shown.size() - 1)), shown, List.of(),
                inventory.player.level());
    }

    static void write(FriendlyByteBuf buf, BlockPos pos, int hereIndex, List<Shown> shown) {
        buf.writeBlockPos(pos);
        buf.writeVarInt(hereIndex);
        buf.writeVarInt(shown.size());
        for (Shown stop : shown) {
            buf.writeVarInt(stop.deck());
            buf.writeUtf(stop.label(), TurboliftStop.MAX_LABEL_LENGTH);
        }
    }

    /** @return which of {@link #shown()} this car is at */
    public int hereIndex() {
        return hereIndex;
    }

    /** @return every stop as the panel shows it, this one included, in deck order */
    public List<Shown> shown() {
        return shown;
    }

    @Override
    public boolean clickMenuButton(Player player, int id) {
        if (id < 0 || id >= shown.size() || id == hereIndex) {
            return false;
        }
        if (!(level instanceof ServerLevel server) || !(player instanceof ServerPlayer rider)) {
            // The client's copy never moves anyone; it only reports the press.
            return true;
        }
        TurboliftStop wanted = stops.get(id);
        Optional<TurboliftGateway> gateway = TurboliftRegistrations.gateway();
        if (gateway.isEmpty()) {
            return false;
        }
        TurboliftRide ride = gateway.orElseThrow().ride(TurboliftRegistrations.riderOf(rider),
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
        // Loaded first: a panel left open on a pad whose chunk unloaded closes, rather than loading it.
        if (!level.isLoaded(pos) || !(level.getBlockState(pos).getBlock() instanceof TurboliftPadBlock)) {
            return false;
        }
        if (!(level instanceof ServerLevel server) || !(player instanceof ServerPlayer rider)) {
            return true;
        }
        return TurboliftRegistrations.gateway()
                .map(gateway -> gateway.standingOn(TurboliftRegistrations.riderOf(rider),
                        TurboliftRegistrations.dimensionOf(server),
                        new BlockCell(pos.getX(), pos.getY(), pos.getZ())))
                .orElse(false);
    }

    @Override
    public ItemStack quickMoveStack(Player player, int slotIndex) {
        return ItemStack.EMPTY;
    }
}
