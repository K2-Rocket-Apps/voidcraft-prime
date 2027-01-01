package dev.voidcraft.adapter.fabric.gravity.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.voidcraft.adapter.fabric.gravity.CrewGravityServerMoves;
import dev.voidcraft.adapter.fabric.gravity.CrewTravel;
import dev.voidcraft.adapter.fabric.gravity.HeldCrewTravel;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Issue #513: hears every position packet the server sends a player, after it is queued, so that what the
 * gravity hook sends next reaches the client behind it.
 *
 * <p>The send is the one point every server move passes: vanilla's {@code teleport}, and Valkyrien Skies'
 * own replacement of it for a target in a shipyard, which cancels vanilla's method at its head and would
 * skip an injection at its tail. Both have set the player's new position before they send.
 *
 * <p>It also keeps the movement handler's fall check off a player the field holds: the server has placed them on her
 * deck through her current transform, ahead of the position their client sends, so the height the handler sees them
 * drop between the two is her motion, not a fall (Issue #513). ADR-0079 already clears a held player's fall distance
 * every tick.
 *
 * <p>A move the handler answers a movement packet with goes to where their ship has them now, not to where the packet
 * before it had them. That is Valkyrien Skies' answer to every packet from beside a ship the client has not loaded yet,
 * and vanilla's to one it does not believe or to a move the client has not acknowledged for a second.
 *
 * <p>And it measures hunger and travel statistics by what the player walked, not by what the ship flew
 * ({@link CrewTravel}), and turns the jump the handler gives the server's copy of them to her deck
 * ({@link HeldCrewTravel}).
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ServerGamePacketListenerGravityMixin {

    @Shadow
    public ServerPlayer player;

    @Unique
    private final CrewTravel voidcraft$travel = new CrewTravel();
    /** Whether a movement packet is being handled. Server thread only. */
    @Unique
    private boolean voidcraft$answering;

    @Inject(method = "send(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketSendListener;)V",
            at = @At("TAIL"))
    private void voidcraft$serverMovedThePlayer(Packet<?> packet, PacketSendListener listener,
            CallbackInfo callback) {
        if (packet instanceof ClientboundPlayerPositionPacket) {
            CrewGravityServerMoves.moved(player, voidcraft$answering);
            // Includes relative moves and commands which bypass teleport(DDDFF).
            voidcraft$resetStep();
        }
    }

    @WrapMethod(method = "handleMovePlayer")
    private void voidcraft$answerAMove(ServerboundMovePlayerPacket packet, Operation<Void> handle) {
        if (!player.server.isSameThread()) {
            // The network thread, which only hands the packet over.
            handle.call(packet);
            return;
        }
        voidcraft$answering = true;
        try {
            handle.call(packet);
        } finally {
            voidcraft$answering = false;
        }
    }

    @WrapMethod(method = "teleport(DDDFF)V")
    private void voidcraft$correctThemToWhereSheIs(double x, double y, double z, float yaw, float pitch,
            Operation<Void> teleport) {
        Vec3 to = new Vec3(x, y, z);
        if (voidcraft$answering) {
            to = CrewGravityServerMoves.standing(player).orElse(to);
        }
        teleport.call(to.x, to.y, to.z, yaw, pitch);
        voidcraft$resetStep();
    }

    @Unique
    private void voidcraft$resetStep() {
        if (CrewGravityServerMoves.holds(player)) {
            // The client may answer before the next tick, and vanilla's own pass over the blocks they are in then takes
            // the way here for a step.
            player.xOld = player.getX();
            player.yOld = player.getY();
            player.zOld = player.getZ();
        }
    }

    @WrapOperation(method = "handleMovePlayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayer;onGround()Z"))
    private boolean voidcraft$leavingTheDeck(ServerPlayer moved, Operation<Boolean> onGround,
            ServerboundMovePlayerPacket packet) {
        boolean grounded = onGround.call(moved);
        if (!grounded || packet.isOnGround()) {
            return grounded;
        }
        Vec3 here = moved.position();
        Vec3 to = new Vec3(packet.getX(here.x), packet.getY(here.y), packet.getZ(here.z));
        // A held jump is judged from the deck report following this packet. Never also jump by world Y.
        return !HeldCrewTravel.takeOff(moved, to.subtract(here));
    }

    @WrapOperation(method = "handleMovePlayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayer;jumpFromGround()V"))
    private void voidcraft$jumpOffTheirDeck(ServerPlayer moved, Operation<Void> jump) {
        HeldCrewTravel.jump(moved, () -> jump.call(moved));
    }

    @WrapOperation(method = "handleMovePlayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayer;doCheckFallDamage(DDDZ)V"))
    private void voidcraft$heldCrewDoNotFall(ServerPlayer moved, double dx, double dy, double dz, boolean onGround,
            Operation<Void> check, ServerboundMovePlayerPacket packet) {
        if (CrewGravityServerMoves.holds(moved)) {
            moved.resetFallDistance();
            return;
        }
        check.call(moved, dx, dy, dz, onGround);
    }

    @WrapOperation(method = "handleMovePlayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayer;checkMovementStatistics(DDD)V"))
    private void voidcraft$countOnlyTheirOwnSteps(ServerPlayer moved, double dx, double dy, double dz,
            Operation<Void> check) {
        Vec3 walked = voidcraft$travel.walked(moved, new Vec3(dx, dy, dz));
        check.call(moved, walked.x, walked.y, walked.z);
    }
}
