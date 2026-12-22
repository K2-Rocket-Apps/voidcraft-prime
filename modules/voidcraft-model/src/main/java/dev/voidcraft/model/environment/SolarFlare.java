package dev.voidcraft.model.environment;

import dev.voidcraft.model.celestial.CelestialKey;
import java.util.Objects;
import java.util.Optional;

/**
 * A star's recurring flare. The schedule is a pure function of the sky's clock, so a restart keeps it
 * and nothing is saved. It starts when {@code (tick + phaseTicks) % periodTicks == 0}, is warned for
 * {@code warningTicks} before, and follows a half sine up to its peak and back over {@code durationTicks}.
 *
 * @param star the flaring star
 * @param periodTicks ticks between eruptions
 * @param phaseTicks offset of the cycle
 * @param warningTicks advance warning
 * @param durationTicks how long it erupts
 * @param peakLuminosityPermille light multiplier at the peak, 1000 to 10000
 * @param peakRadiationPermille ionizing multiplier at the peak, 1000 to 10000
 */
public record SolarFlare(
        CelestialKey star,
        long periodTicks,
        long phaseTicks,
        long warningTicks,
        long durationTicks,
        int peakLuminosityPermille,
        int peakRadiationPermille) {

    public SolarFlare {
        Objects.requireNonNull(star, "star");
        if (periodTicks < 1 || phaseTicks < 0 || warningTicks < 0 || durationTicks < 1
                || warningTicks + durationTicks > periodTicks) {
            throw new IllegalArgumentException("flare on " + star + " needs warning + duration within its period");
        }
        requireMultiplier(peakLuminosityPermille, "luminosity");
        requireMultiplier(peakRadiationPermille, "radiation");
    }

    private static void requireMultiplier(int permille, String name) {
        if (permille < 1_000 || permille > 10_000) {
            throw new IllegalArgumentException("flare " + name + " multiplier must be in [1000, 10000]");
        }
    }

    /**
     * The flare at a sky tick.
     *
     * @param tick the sky's clock
     * @return empty when the star is quiet
     */
    public Optional<FlareStatus> at(long tick) {
        long into = Math.floorMod(tick + phaseTicks, periodTicks);
        if (into < durationTicks) {
            double strength = Math.sin(Math.PI * into / durationTicks);
            return Optional.of(new FlareStatus(star, FlareStatus.Stage.ACTIVE, durationTicks - into,
                    multiplier(peakLuminosityPermille, strength), multiplier(peakRadiationPermille, strength)));
        }
        long until = periodTicks - into;
        if (until <= warningTicks) {
            return Optional.of(new FlareStatus(star, FlareStatus.Stage.WARNING, until, 1_000, 1_000));
        }
        return Optional.empty();
    }

    private static int multiplier(int peak, double strength) {
        return (int) Math.round(1_000 + (peak - 1_000) * strength);
    }
}
