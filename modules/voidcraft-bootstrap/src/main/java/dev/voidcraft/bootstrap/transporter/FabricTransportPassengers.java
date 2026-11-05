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

    /**
     * @param server the running server
     * @param state ship frames
     */
    public FabricTransportPassengers(MinecraftServer server, ShipStatePort state) {
        this.server = Objects.requireNonNull(server, "server");
        this.state = Objects.requireNonNull(state, "state");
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
