package dev.voidcraft.model.environment;

import dev.voidcraft.model.celestial.CelestialKey;
import java.util.Objects;

/**
 * One star's flare as it stands now.
 *
 * @param star the flaring star
 * @param stage warned or erupting
 * @param ticksRemaining to the eruption while warned, to its end while erupting
 * @param luminosityPermille multiplier on the star's light, 1000 is quiet
 * @param radiationPermille multiplier on the star's ionizing index, 1000 is quiet
 */
public record FlareStatus(
        CelestialKey star, Stage stage, long ticksRemaining, int luminosityPermille, int radiationPermille) {

    /** Where the flare is in its cycle. */
    public enum Stage {
        WARNING,
        ACTIVE
    }

    public FlareStatus {
        Objects.requireNonNull(star, "star");
        Objects.requireNonNull(stage, "stage");
    }
}
