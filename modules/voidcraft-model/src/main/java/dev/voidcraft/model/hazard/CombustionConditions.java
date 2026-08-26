package dev.voidcraft.model.hazard;

/** Local authoritative atmosphere facts a fire needs, without exposing topology implementation. */
public record CombustionConditions(boolean known, double oxygenFraction, double pressurePascals) {

    public CombustionConditions {
        if (!Double.isFinite(oxygenFraction) || oxygenFraction < 0.0 || oxygenFraction > 1.0) {
            throw new IllegalArgumentException("oxygen fraction must be in [0, 1]");
        }
        if (!Double.isFinite(pressurePascals) || pressurePascals < 0.0) {
            throw new IllegalArgumentException("pressure must be finite and non-negative");
        }
    }
}
