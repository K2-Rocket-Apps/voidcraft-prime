package dev.voidcraft.adapter.fabric.client.space;

import dev.voidcraft.adapter.fabric.client.ship.ClientShipEngine;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.adapter.fabric.space.SpaceDimension;
import dev.voidcraft.client.space.WeightlessMotion;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;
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
 * <p><b>Touching</b> is a geometric probe each tick — the player's box moved {@link #CONTACT_MARGIN}
 * in each of the six world directions, against ship blocks (through {@link ClientShipEngine#touching},
 * which also gives the hull's velocity there) and world blocks — not the last move's collision
 * flags. A review found that a player who stopped against a wall set no flag on their next,
 * zero-length move, lost contact, and could never push off again. The directions that touch are the
 * faces a push must point away from. While touching, sneak holds on and the move keys or jump push
 * off; otherwise collision does what collision does. Creative flight, spectators, riders, sleepers,
 * elytra flight, water and lava keep vanilla.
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
                || player.isSleeping() || player.isFallFlying()
                // Water and lava keep vanilla's travel, with its drag: a review found that replacing
                // it let held jump in water add speed without limit, a jetpack out of any tank.
                || player.isInWater() || player.isInLava()) {
            return false;
        }
        Vec3 velocity = player.getDeltaMovement();
        Optional<WeightlessMotion.Surface> surface = surfaceTouched(player);
        WorldVector next = WeightlessMotion.next(new WorldVector(velocity.x, velocity.y, velocity.z), surface,
                player.input.shiftKeyDown, surface.isPresent() ? push(player, input) : Optional.empty());
        Vec3 motion = new Vec3(next.x(), next.y(), next.z());
        player.setDeltaMovement(motion);
        // Vanilla's move zeroes whatever a collision blocked, which is the slide along a surface; that
        // velocity is kept, so a player who slid past an edge does not resume their old diagonal.
        player.move(MoverType.SELF, motion);
        player.calculateEntityAnimation(false);
        return true;
    }

    /** The six world directions a face can be touched in. */
    private static final Vec3[] DIRECTIONS = {
        new Vec3(1, 0, 0), new Vec3(-1, 0, 0), new Vec3(0, 1, 0),
        new Vec3(0, -1, 0), new Vec3(0, 0, 1), new Vec3(0, 0, -1)
    };

    /** What the player touches: the faces, and the touched hull's velocity relative to them. */
    private static Optional<WeightlessMotion.Surface> surfaceTouched(LocalPlayer player) {
        AABB box = player.getBoundingBox();
        if (player.isCrouching()) {
            // A crouch lowers the box's top; a player holding a ceiling must not let go by sneaking.
            box = box.expandTowards(0, 0.3, 0);
        }
        List<WorldVector> faces = new ArrayList<>(2);
        Optional<ClientShipEngine.Touch> hull = Optional.empty();
        boolean standingOnHull = false;
        for (Vec3 direction : DIRECTIONS) {
            AABB probe = box.move(direction.scale(CONTACT_MARGIN));
            Optional<ClientShipEngine.Touch> ship = ClientShips.engine().touching(player.level(), probe);
            if (ship.isPresent() || !player.level().noCollision(player, probe)) {
                faces.add(new WorldVector(direction.x, direction.y, direction.z));
                if (hull.isEmpty()) {
                    hull = ship;
                }
                standingOnHull |= ship.isPresent() && direction.y < 0;
            }
        }
        if (faces.isEmpty()) {
            return Optional.empty();
        }
        // Valkyrien Skies drags a player who stands on a hull by that hull's own motion: a review
        // found holding on to the deck under your feet added the ship's velocity a second time. On a
        // hull underfoot the touch is relative to a frame that already moves with it.
        WorldVector velocity = WorldVector.ZERO;
        if (hull.isPresent() && !standingOnHull) {
            velocity = new WorldVector(hull.get().velocityX(), hull.get().velocityY(), hull.get().velocityZ());
        }
        return Optional.of(new WeightlessMotion.Surface(velocity, faces));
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
