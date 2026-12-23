package dev.voidcraft.adapter.fabric.gravity;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;

/**
 * One tick of the server's copy of a player a ship's field holds, in place of vanilla's {@code travel}.
 *
 * <p>Their client moves them. Vanilla runs the same movement on the server's copy as well and throws the place away,
 * but not the motion: the copy stands upright in the world, so on a deck that leans far enough it stands on nothing
 * and falls, at up to 2.7 blocks a tick, and the next thing that hurt them sent that to their client, which threw them
 * off the ship.
 *
 * <p>Server thread only; the port is set once by the composition root.
 */
public final class HeldCrewTravel {

    /**
     * Where a held player stands.
     *
     * @param ship her engine id
     * @param feet their feet in her frame, as the server last accepted them
     * @param attitude her attitude, from her axes to the world's
     */
    public record Footing(long ship, Vec3 feet, Quaterniondc attitude) {

        public Footing {
            Objects.requireNonNull(feet, "feet");
            attitude = new Quaterniond(Objects.requireNonNull(attitude, "attitude"));
        }
    }

    private static volatile Function<ServerPlayer, Optional<Footing>> footings = player -> Optional.empty();

    private HeldCrewTravel() {
    }

    /** @param standing where a player a field holds stands, empty when none does */
    public static void standingAt(Function<ServerPlayer, Optional<Footing>> standing) {
        footings = Objects.requireNonNull(standing, "standing");
    }

    /**
     * @param player a player on the server
     * @return true when a field holds them and this was their tick, so vanilla's must not run
     */
    public static boolean travel(ServerPlayer player) {
        Optional<Footing> footing = footings.apply(player);
        footing.ifPresent(at ->
                player.setDeltaMovement(HeldCrewMotion.after(player.getDeltaMovement(), at.attitude())));
        return footing.isPresent();
    }
}
