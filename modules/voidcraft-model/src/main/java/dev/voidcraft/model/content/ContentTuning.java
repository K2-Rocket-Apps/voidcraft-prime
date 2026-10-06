package dev.voidcraft.model.content;

import dev.voidcraft.model.celestial.CelestialKey;
import java.util.Set;

/**
 * What an operator may turn without writing content (ADR-0108 D3): how dense procedural content is,
 * and which types are switched off.
 *
 * <p>A multiplier changes density only. Because placement is a threshold on a per-slot hash, raising
 * it adds objects and lowering it removes them, and no surviving object moves or is renamed.
 *
 * @param densityMultiplierPermille scales every distribution's density, in thousandths: 1000 leaves
 *     it alone, 2000 doubles it, 0 places nothing
 * @param disabledTypes types whose objects are not placed or projected, though the types stay defined
 */
public record ContentTuning(int densityMultiplierPermille, Set<CelestialKey> disabledTypes) {

    /** The largest multiplier: four times the authored density. */
    public static final int MAX_MULTIPLIER_PERMILLE = 4_000;

    public ContentTuning {
        if (densityMultiplierPermille < 0 || densityMultiplierPermille > MAX_MULTIPLIER_PERMILLE) {
            throw new IllegalArgumentException("densityMultiplierPermille must be in [0, "
                    + MAX_MULTIPLIER_PERMILLE + "], got " + densityMultiplierPermille);
        }
        disabledTypes = Set.copyOf(disabledTypes);
    }

    /** @return the authored density and nothing disabled */
    public static ContentTuning none() {
        return new ContentTuning(1_000, Set.of());
    }
}
