package dev.voidcraft.adapter.fabric.gravity;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

/**
 * How far a player aboard a ship went on their own feet, for vanilla's hunger and travel statistics.
 *
 * <p>Vanilla measures each movement packet from where the server's copy of the player was. Aboard a ship the server
 * has already carried that copy on with her, ahead of the position the client sent, so every packet measured her
 * speed times the lag: a crew member who sprinted along a corridor at 100 m/s starved as if they had run beside her.
 * Aboard, the distance is therefore the step between two points of her own frame. Off every ship nothing changes.
 *
 * <p>One instance per connection; the ports are set once by the composition root. Server thread only.
 */
public final class CrewTravel {

    /** Nobody walks as far as vanilla's own "moved too quickly" limit in one step, whoever moved them. */
    static final double LONGEST_STEP = 10;

    /**
     * What carries a player.
     *
     * @param ship the ship's engine id
     * @param feet their feet in her frame, empty while the server has not been told
     * @param turn from her axes to the axes they walk in: none when her field holds them, her attitude when the
     *     world's gravity does
     * @param moves how often the server has moved them so far
     */
    public record Deck(long ship, Optional<Vec3> feet, Quaterniondc turn, long moves) {

        public Deck {
            Objects.requireNonNull(feet, "feet");
            turn = new Quaterniond(Objects.requireNonNull(turn, "turn"));
        }
    }

    private static volatile Function<ServerPlayer, Optional<Deck>> decks = player -> Optional.empty();

    private Optional<Deck> last = Optional.empty();

    /** @param carrying what carries a player, empty when no ship does */
    public static void carriedBy(Function<ServerPlayer, Optional<Deck>> carrying) {
        decks = Objects.requireNonNull(carrying, "carrying");
    }

    /**
     * @param player a player whose movement packet has just been applied
     * @param moved how far that moved the server's copy of them
     * @return how far they went by themselves
     */
    public Vec3 walked(ServerPlayer player, Vec3 moved) {
        return walked(decks.apply(player), moved);
    }

    Vec3 walked(Optional<Deck> now, Vec3 moved) {
        Optional<Deck> before = last;
        last = now;
        if (now.isEmpty() && before.isEmpty()) {
            return moved;
        }
        if (now.isEmpty() || before.isEmpty() || now.get().ship() != before.get().ship()
                || now.get().moves() != before.get().moves()
                || now.get().feet().isEmpty() || before.get().feet().isEmpty()) {
            // Stepped aboard, off, or across: the two points have no frame in common. Or a lift took them.
            return Vec3.ZERO;
        }
        Vec3 step = now.get().feet().get().subtract(before.get().feet().get());
        if (step.lengthSqr() > LONGEST_STEP * LONGEST_STEP) {
            return Vec3.ZERO;
        }
        Vector3d felt = now.get().turn().transform(new Vector3d(step.x, step.y, step.z));
        return new Vec3(felt.x, felt.y, felt.z);
    }
}
