package dev.voidcraft.model.sensor;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/**
 * Everything a scanning implementation is given about one candidate target.
 *
 * <p>This is the declared input contract for the sensor issue that follows: geometry, range,
 * occlusion, environment, and how long the target has been held. Issue #34 does not compute any of
 * these — it fixes what they are called and what they mean, so the knowledge model and the
 * eventual scanner cannot disagree about, say, whether attenuation is a fraction or a decibel.
 *
 * <p>Nothing here is disclosed. These are server-side inputs; an observer never learns the
 * attenuation that cost them a tier.
 *
 * @param target the candidate ship
 * @param rangeMetres distance from the observing suite, non-negative
 * @param aspectDegrees angle off the suite's boresight, 0 to 180
 * @param occluded whether line of sight is blocked
 * @param attenuationPermille how much the environment weakens the return, 0 to 1000
 * @param emissionPermille how loudly the target is advertising itself, 0 to 1000
 * @param heldTicks how long this observer has continuously held the target, non-negative
 * @param at the tick this input describes
 */
public record ObservationInput(
        ShipKey target,
        double rangeMetres,
        double aspectDegrees,
        boolean occluded,
        int attenuationPermille,
        int emissionPermille,
        int heldTicks,
        TickStamp at) {

    public ObservationInput {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(at, "at");
        if (!Double.isFinite(rangeMetres) || rangeMetres < 0.0) {
            throw new IllegalArgumentException("range must be finite and non-negative");
        }
        if (!Double.isFinite(aspectDegrees) || aspectDegrees < 0.0 || aspectDegrees > 180.0) {
            throw new IllegalArgumentException("aspect must be 0..180 degrees, got " + aspectDegrees);
        }
        requirePermille(attenuationPermille, "attenuationPermille");
        requirePermille(emissionPermille, "emissionPermille");
        if (heldTicks < 0) {
            throw new IllegalArgumentException("held ticks must not be negative, got " + heldTicks);
        }
    }

    /**
     * Whether the suite's envelope admits this target at all.
     *
     * <p>Deliberately the only decision this issue makes about geometry: inside range, inside arc,
     * not occluded. What depth the return earns, how attenuation and emission trade off, and how
     * a sweep is scheduled are the sensor issue's, and inventing them here would be the
     * speculative complexity the working agreement forbids.
     *
     * @param capability the observing suite
     * @return true when the target is a candidate
     */
    public boolean withinEnvelope(SensorCapability capability) {
        Objects.requireNonNull(capability, "capability");
        return !occluded
                && rangeMetres <= capability.rangeMetres()
                && aspectDegrees <= capability.arcDegrees() / 2.0;
    }

    private static void requirePermille(int value, String name) {
        if (value < 0 || value > 1000) {
            throw new IllegalArgumentException(name + " must be 0..1000, got " + value);
        }
    }
}
