package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;

/**
 * A sensor environment that adds a candidate's stealth concealment to whatever the space between already takes
 * away (ADR-0148 D7): a camouflaged or cloaked ship weakens every return from her, saturating at a total loss.
 */
public final class StealthSensorEnvironment implements SensorEnvironment {

    private final SensorEnvironment base;
    private final StealthSignature signature;

    /**
     * @param base the environment's own attenuation
     * @param signature what each candidate's hull fields conceal
     */
    public StealthSensorEnvironment(SensorEnvironment base, StealthSignature signature) {
        this.base = Objects.requireNonNull(base, "base");
        this.signature = Objects.requireNonNull(signature, "signature");
    }

    @Override
    public int attenuationPermille(ShipKey observer, SensorCandidate candidate) {
        int environment = Math.max(0, Math.min(1000, base.attenuationPermille(observer, candidate)));
        int concealed = Math.max(0, Math.min(999, signature.concealmentPermille(candidate.ship())));
        // Losses compound: what the field lets through is then thinned by the space between.
        long passed = (1000L - environment) * (1000L - concealed) / 1000L;
        return (int) Math.max(0L, Math.min(1000L, 1000L - passed));
    }
}
