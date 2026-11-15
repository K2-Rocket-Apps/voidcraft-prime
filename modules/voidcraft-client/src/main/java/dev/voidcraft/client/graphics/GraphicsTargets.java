package dev.voidcraft.client.graphics;

/**
 * Validated per-system graphics targets. Ceilings match bounded render paths; lower values are conservative
 * settings, not measured performance guarantees.
 *
 * @param coveragePercent desired share of the adaptive viewscreen coverage
 * @param hologramPixelsPerMetre target texture density for seat holograms
 * @param impactSequences concurrent projectile impact sequences
 * @param trailPoints concurrent torpedo trail points
 * @param shieldEffects concurrent shield impact effects across the client
 * @param hullSparksPerTick hull impact spark budget per client tick
 */
public record GraphicsTargets(int coveragePercent, int hologramPixelsPerMetre, int impactSequences, int trailPoints,
        int shieldEffects, int hullSparksPerTick) {
    public GraphicsTargets {
        if (coveragePercent < 25 || coveragePercent > 100 || hologramPixelsPerMetre < 300
                || hologramPixelsPerMetre > 1200 || impactSequences < 1 || impactSequences > 24
                || trailPoints < 1 || trailPoints > 512 || shieldEffects < 6 || shieldEffects > 24
                || hullSparksPerTick < 12 || hullSparksPerTick > 36) {
            throw new IllegalArgumentException("renderer target is outside the supported safety limits");
        }
    }
    public GraphicsTargets withCoveragePercent(int value) {
        return new GraphicsTargets(value, hologramPixelsPerMetre, impactSequences, trailPoints,
                shieldEffects, hullSparksPerTick);
    }

    public GraphicsTargets withHologramPixelsPerMetre(int value) {
        return new GraphicsTargets(coveragePercent, value, impactSequences, trailPoints, shieldEffects,
                hullSparksPerTick);
    }

    public GraphicsTargets withImpactSequences(int value) {
        return new GraphicsTargets(coveragePercent, hologramPixelsPerMetre, value, trailPoints,
                shieldEffects, hullSparksPerTick);
    }

    public GraphicsTargets withTrailPoints(int value) {
        return new GraphicsTargets(coveragePercent, hologramPixelsPerMetre, impactSequences, value,
                shieldEffects, hullSparksPerTick);
    }

    public GraphicsTargets withShieldEffects(int value) {
        return new GraphicsTargets(coveragePercent, hologramPixelsPerMetre, impactSequences,
                trailPoints, value, hullSparksPerTick);
    }

    public GraphicsTargets withHullSparksPerTick(int value) {
        return new GraphicsTargets(coveragePercent, hologramPixelsPerMetre, impactSequences,
                trailPoints, shieldEffects, value);
    }

}
