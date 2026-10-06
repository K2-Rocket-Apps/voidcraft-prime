package dev.voidcraft.adapter.fabric.client.space;

import dev.voidcraft.adapter.fabric.space.SpaceDimension;
import dev.voidcraft.adapter.vs.client.space.VsClientShipContact;
import dev.voidcraft.client.space.WeightlessMotion;
import dev.voidcraft.model.space.WorldVector;
import java.util.Optional;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * ADR-0107 D1 on the client: the local player's movement in voidcraft:space when no artificial
 * gravity holds them — pure drift, by {@link WeightlessMotion}.
 *
 * <p>Movement is the client's to simulate, as it is for every player (ADR-0079 D3 records why), so
 * zero-g is here rather than on the server. It runs only when ADR-0079's ship-frame movement did
 * not: {@code PlayerTravelGravityMixin} asks the crew gravity client first and this second.
 *
 * <p><b>Touching</b> is a geometric probe each tick — the player's box grown by
 * {@link #CONTACT_MARGIN} against ship blocks (through {@link VsClientShipContact}, which also gives
 * the hull's velocity there) and then world blocks — not the last move's collision flags. A review
 * found that a player who stopped against a wall set no flag on their next, zero-length move, lost
 * contact, and could never push off again. While touching, sneak holds on and the move keys or
 * jump push off the way the player looks; otherwise collision does what collision does. Creative
 * flight, spectators, riders, sleepers and elytra flight keep vanilla.
 */
public final class WeightlessClient {

    /** How close a block must be to count as touching it. */
    static final double CONTACT_MARGIN = 0.06;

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
        Optional<WorldVector> surface = surfaceTouched(player);
        WorldVector next = WeightlessMotion.next(new WorldVector(velocity.x, velocity.y, velocity.z), surface,
                player.input.shiftKeyDown, surface.isPresent() ? push(player, input) : Optional.empty());
        Vec3 motion = new Vec3(next.x(), next.y(), next.z());
        player.setDeltaMovement(motion);
        player.move(MoverType.SELF, motion);
        // Entity.move zeroes a landing's vertical component; the drift is what WeightlessMotion
        // decided, and collision has already kept the player out of whatever they hit.
        player.setDeltaMovement(motion);
        player.calculateEntityAnimation(false);
        return true;
    }

    /** The velocity of what the player is touching, in metres per tick, or empty when nothing. */
    private static Optional<WorldVector> surfaceTouched(LocalPlayer player) {
        AABB probe = player.getBoundingBox().inflate(CONTACT_MARGIN);
        Optional<VsClientShipContact.Touch> ship = VsClientShipContact.touching(player.level(), probe);
        if (ship.isPresent()) {
            return Optional.of(new WorldVector(ship.get().velocityX(), ship.get().velocityY(),
                    ship.get().velocityZ()));
        }
        return player.level().noCollision(player, probe) ? Optional.empty() : Optional.of(WorldVector.ZERO);
    }

    private static Optional<WorldVector> push(LocalPlayer player, Vec3 input) {
        Vec3 look = player.getViewVector(1.0f);
        // Vanilla strafe input is positive to the left; yaw - 90 is the direction on the left hand.
        Vec3 left = Vec3.directionFromRotation(0.0f, player.getYRot() - 90.0f);
        double up = player.input.jumping ? 1.0 : 0.0;
        Vec3 sum = look.scale(input.z).add(left.scale(input.x)).add(0.0, up, 0.0);
        if (sum.lengthSqr() < 1.0e-12) {
            return Optional.empty();
        }
        return Optional.of(new WorldVector(sum.x, sum.y, sum.z));
    }
}
