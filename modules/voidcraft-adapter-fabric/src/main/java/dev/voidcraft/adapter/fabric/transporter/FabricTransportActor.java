package dev.voidcraft.adapter.fabric.transporter;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.transporter.ActorMove;
import dev.voidcraft.model.transporter.TransportAnchor;
import java.util.Objects;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/**
 * Moves one player for a transport, once (ADR-0152, plan section 19.2): closes their open container, teleports them to
 * the resolved point in the destination level, resets their fall, gives them the arrival velocity, and tells the
 * arrival listener which ship's deck they now stand on so crew gravity holds them to it, as a turbolift arrival does.
 * It never retries: a failure throws and the passenger is wherever this left them.
 */
public final class FabricTransportActor {

    /** Told of every arrival aboard a ship. */
    @FunctionalInterface
    public interface Arrivals {

        /**
         * @param player the passenger, already moved
         * @param ship the ship whose deck they arrived on
         * @param feet their feet in that ship's model space
         */
        void arrived(ServerPlayer player, ShipKey ship, ModelPoint feet);
    }

    private final MinecraftServer server;
    private final Arrivals arrivals;

    /**
     * @param server the running server
     * @param arrivals told of each arrival aboard a ship
     */
    public FabricTransportActor(MinecraftServer server, Arrivals arrivals) {
        this.server = Objects.requireNonNull(server, "server");
        this.arrivals = Objects.requireNonNull(arrivals, "arrivals");
    }

    /**
     * @param move the move
     * @throws IllegalStateException when the passenger or the destination level is not there
     */
    public void relocate(ActorMove move) {
        Objects.requireNonNull(move, "move");
        ServerPlayer player = server.getPlayerList().getPlayer(move.actor());
        if (player == null || player.isRemoved() || !player.isAlive()) {
            throw new IllegalStateException("passenger " + move.actor() + " is not on the server");
        }
        ServerLevel level = levelOf(move.destinationDimension());
        if (level == null) {
            throw new IllegalStateException("no level " + move.destinationDimension());
        }
        WorldPoint feet = move.resolvedFeet();
        player.closeContainer();
        player.teleportTo(level, feet.x(), feet.y(), feet.z(), (float) move.yawDegrees(), player.getXRot());
        player.resetFallDistance();
        // Metres a second to blocks a tick: the passenger leaves with the deck they arrive on.
        player.setDeltaMovement(new Vec3(move.arrivalVelocity().x() / 20.0, move.arrivalVelocity().y() / 20.0,
                move.arrivalVelocity().z() / 20.0));
        player.hurtMarked = true;
        if (move.to() instanceof TransportAnchor.Ship ship) {
            arrivals.arrived(player, ship.ship(), ship.feet());
        }
    }

    private ServerLevel levelOf(DimensionKey dimension) {
        return server.getLevel(ResourceKey.create(Registries.DIMENSION,
                new ResourceLocation(dimension.namespace(), dimension.path())));
    }
}
