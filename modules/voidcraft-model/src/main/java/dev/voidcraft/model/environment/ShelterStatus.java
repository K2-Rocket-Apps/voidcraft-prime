package dev.voidcraft.model.environment;

import java.util.Objects;

/**
 * Why a sample is lower than the star alone would make it.
 *
 * @param id the shelter
 * @param label what the crew reads
 * @param kind what does the screening
 * @param coveragePermille how much of the shelter applied, 1 to 1000
 * @param unshelteredSolar the flux that would have reached the ship, solar constants
 */
public record ShelterStatus(String id, String label, ShelterKind kind, int coveragePermille, double unshelteredSolar) {

    public ShelterStatus {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(label, "label");
        Objects.requireNonNull(kind, "kind");
        if (coveragePermille < 0 || coveragePermille > 1_000) {
            throw new IllegalArgumentException("coveragePermille must be in [0, 1000], got " + coveragePermille);
        }
        if (!Double.isFinite(unshelteredSolar) || unshelteredSolar < 0.0) {
            throw new IllegalArgumentException("unshelteredSolar must be finite and non-negative");
        }
    }
}
