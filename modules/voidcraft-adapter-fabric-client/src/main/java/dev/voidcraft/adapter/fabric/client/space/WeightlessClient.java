package dev.voidcraft.adapter.fabric.client.space;

import dev.voidcraft.adapter.fabric.space.SpaceDimension;
import dev.voidcraft.client.space.WeightlessMotion;
import dev.voidcraft.model.space.WorldVector;
import java.util.Optional;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;

/**
 * ADR-0107 D1 on the client: the local player's movement in voidcraft:space when no artificial
 * gravity holds them — pure drift, by {@link WeightlessMotion}.
 *
 * <p>Movement is the client's to simulate, as it is for every player (ADR-0079 D3 records why), so
 * zero-g is here rather than on the server. It runs only when ADR-0079's ship-frame movement did
 * not: {@code PlayerTravelGravityMixin} asks the crew gravity client first and this second.
 *
 * <p>"Touching something" is the previous tick's collision flags: a player who moved into a block,
 * or rests on one, is in contact. Keys only matter then: forward and back push along the look
 * direction, strafe across it, jump up and sneak down; with no key held, contact grabs and the
 * drift stops. Creative flight, spectators, riders, sleepers and elytra flight keep vanilla.
 */
public final class WeightlessClient {

    private WeightlessClient() {
    }

    /**
     * @param player the local player
     * @param input vanilla's travel input: strafe in x, forward in z
     * @return whether this tick's movement was handled here, so vanilla's must not run
     */
    public static boolean travel(LocalPlayer player, Vec3 input) {
        if (!player.level().dimension().equals(SpaceDimension.LEVEL)
                || player.getAbilities().flying || player.isSpectator() || player.isPassenger()
                || player.isSleeping() || player.isFallFlying()) {
            return false;
        }
        Vec3 velocity = player.getDeltaMovement();
        boolean contact = player.onGround() || player.horizontalCollision || player.verticalCollision;
        WorldVector next = WeightlessMotion.next(new WorldVector(velocity.x, velocity.y, velocity.z), contact,
                contact ? push(player, input) : Optional.empty());
        Vec3 motion = new Vec3(next.x(), next.y(), next.z());
        player.setDeltaMovement(motion);
        player.move(MoverType.SELF, motion);
        // Entity.move may zero the vertical component on landing; the drift is what WeightlessMotion
        // decided, and the next tick's contact flags are what stop it against a surface.
        player.setDeltaMovement(motion);
        player.calculateEntityAnimation(false);
        return true;
    }

    private static Optional<WorldVector> push(LocalPlayer player, Vec3 input) {
        Vec3 look = player.getViewVector(1.0f);
        // Vanilla strafe input is positive to the left; yaw - 90 is the direction on the left hand.
        Vec3 left = Vec3.directionFromRotation(0.0f, player.getYRot() - 90.0f);
        double up = (player.input.jumping ? 1.0 : 0.0) - (player.input.shiftKeyDown ? 1.0 : 0.0);
        Vec3 sum = look.scale(input.z).add(left.scale(input.x)).add(0.0, up, 0.0);
        if (sum.lengthSqr() < 1.0e-12) {
            return Optional.empty();
        }
        return Optional.of(new WorldVector(sum.x, sum.y, sum.z));
    }
}
