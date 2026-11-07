package dev.voidcraft.bootstrap.transporter;

import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.transporter.TransportOperations;
import dev.voidcraft.domain.transporter.TransportPassengerPort;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Where the server holds each player, in a ship's model space (ADR-0152): the passenger port over the server's own
 * entity positions and the ship's live frame. Spectators and the dead are nobody's passengers.
 */
public final class FabricTransportPassengers implements TransportPassengerPort {

    private final MinecraftServer server;
    private final ShipStatePort state;
    private final java.util.function.Function<UUID, Optional<dev.voidcraft.model.ship.ShipKey>> aboard;
    private final java.util.function.Predicate<UUID> roomInEmergency;

    /**
     * @param server the running server
     * @param state ship frames
     */
    public FabricTransportPassengers(MinecraftServer server, ShipStatePort state) {
        this(server, state, player -> Optional.empty());
    }

    /**
     * @param server the running server
     * @param state ship frames
     * @param aboard the ship the server counts a player aboard (ADR-0148's occupancy), for a recall's shield path
     */
    public FabricTransportPassengers(MinecraftServer server, ShipStatePort state,
            java.util.function.Function<UUID, Optional<dev.voidcraft.model.ship.ShipKey>> aboard) {
        this(server, state, aboard, player -> false);
    }

    /**
     * @param server the running server
     * @param state ship frames
     * @param aboard the ship the server counts a player aboard (ADR-0148's occupancy), for a recall's shield path
     * @param roomInEmergency whether the room a player stands in is open to vacuum or burning (plan section 9.2)
     */
    public FabricTransportPassengers(MinecraftServer server, ShipStatePort state,
            java.util.function.Function<UUID, Optional<dev.voidcraft.model.ship.ShipKey>> aboard,
            java.util.function.Predicate<UUID> roomInEmergency) {
        this.server = Objects.requireNonNull(server, "server");
        this.state = Objects.requireNonNull(state, "state");
        this.aboard = Objects.requireNonNull(aboard, "aboard");
        this.roomInEmergency = Objects.requireNonNull(roomInEmergency, "roomInEmergency");
    }

    /**
     * Where a player is, for a recall (ADR-0152 Amendment 8): their feet, their health, their suit's oxygen while
     * its tank is being drawn on (below full; there is no per-player vacuum flag to read), and whether the room the
     * server counts them in is open to vacuum or burning (Amendment 15).
     */
    @Override
    public Optional<Presence> locate(UUID actor) {
        ServerPlayer player = server.getPlayerList().getPlayer(Objects.requireNonNull(actor, "actor"));
        if (player == null || !player.isAlive() || player.isRemoved() || player.isSpectator()) {
            return Optional.empty();
        }
        ResourceLocation level = player.level().dimension().location();
        double health = player.getMaxHealth() <= 0 ? 1.0 : player.getHealth() / player.getMaxHealth();
        double oxygen = -1;
        net.minecraft.world.item.ItemStack chest = player.getItemBySlot(
                net.minecraft.world.entity.EquipmentSlot.CHEST);
        if (chest.getItem() instanceof dev.voidcraft.adapter.fabric.lifesupport.SpaceSuitItem suit && suit.hasTank()) {
            int ticks = dev.voidcraft.adapter.fabric.lifesupport.SpaceSuitItem.tankTicks(chest);
            int capacity = dev.voidcraft.model.lifesupport.VacuumExposure.TANK_CAPACITY_TICKS;
            if (ticks < capacity) {
                oxygen = ticks / (double) capacity;
            }
        }
        return Optional.of(new Presence(actor, new DimensionKey(level.getNamespace(), level.getPath()),
                new WorldPoint(player.getX(), player.getY(), player.getZ()), player.getYRot(), aboard.apply(actor),
                health, oxygen, roomInEmergency.test(actor)));
    }

    @Override
    public List<Passenger> standingOn(ShipHandle ship, BlockCell pad) {
        Objects.requireNonNull(pad, "pad");
        ShipResult<ShipFrame> frame = state.frameOf(Objects.requireNonNull(ship, "ship"));
        if (!frame.isAvailable()) {
            return List.of();
        }
        List<Passenger> found = new ArrayList<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            Optional<Passenger> passenger = passengerOf(player, frame.orElseThrow());
            if (passenger.isPresent() && TransportOperations.standingOn(pad, passenger.orElseThrow().feet())) {
                found.add(passenger.orElseThrow());
            }
        }
        return found;
    }

    @Override
    public Optional<Passenger> find(UUID actor, ShipHandle ship) {
        ServerPlayer player = server.getPlayerList().getPlayer(Objects.requireNonNull(actor, "actor"));
        ShipResult<ShipFrame> frame = state.frameOf(Objects.requireNonNull(ship, "ship"));
        if (player == null || !frame.isAvailable()) {
            return Optional.empty();
        }
        return passengerOf(player, frame.orElseThrow());
    }

    private static Optional<Passenger> passengerOf(ServerPlayer player, ShipFrame frame) {
        if (!player.isAlive() || player.isRemoved() || player.isSpectator()) {
            return Optional.empty();
        }
        ResourceLocation level = player.level().dimension().location();
        DimensionKey dimension = frame.dimension();
        if (!dimension.namespace().equals(level.getNamespace()) || !dimension.path().equals(level.getPath())) {
            return Optional.empty();
        }
        ModelPoint feet = frame.toModel(new WorldPoint(player.getX(), player.getY(), player.getZ()));
        return Optional.of(new Passenger(player.getUUID(), feet, player.getYRot()));
    }
}
