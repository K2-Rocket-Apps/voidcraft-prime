package dev.voidcraft.adapter.fabric.gravity;

import java.util.Objects;
import java.util.Optional;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;

/** How far a player aboard a ship went on their own feet, for vanilla's hunger and travel statistics. */
public final class CrewTravel {

    /**
     * What carries a player.
     *
     * @param ship the ship's engine id
     * @param feet their feet in her frame, empty while the server has not been told
     * @param turn from her axes to the axes they walk in
     */
    public record Deck(long ship, Optional<Vec3> feet, Quaterniondc turn) {

        public Deck {
            Objects.requireNonNull(feet, "feet");
            turn = new Quaterniond(Objects.requireNonNull(turn, "turn"));
        }
    }

    Vec3 walked(Optional<Deck> now, Vec3 moved) {
        return moved;
    }
}
