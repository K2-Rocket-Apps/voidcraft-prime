package dev.voidcraft.domain.survey;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.environment.SolarFlare;
import java.util.Objects;
import java.util.Optional;

/**
 * What a solar system scanner tells its crew of a star's next flare (plan 8.7, ADR-0184 D5): the eruption coming
 * within its class's horizon, which is further ahead than the star's own warning, or the one under way. Read from
 * the flare's schedule, a pure function of the sky's clock, so a forecast is never wrong and costs nothing to make.
 *
 * @param star the flaring star
 * @param ticks ticks until it erupts, or, when {@code active}, ticks it has left
 * @param active whether it is erupting now
 */
public record FlareForecast(CelestialKey star, long ticks, boolean active) {

    /** Checks the parts. */
    public FlareForecast {
        Objects.requireNonNull(star, "star");
        if (ticks < 0) {
            throw new IllegalArgumentException("ticks must not be negative");
        }
    }

    /**
     * @param flare the star's flare
     * @param tick the sky's clock
     * @param horizonTicks how far ahead the scanner sees; 0 sees nothing ahead, only an eruption under way
     * @return the forecast, empty when the star is quiet within the horizon (or nothing is fitted to see it)
     */
    public static Optional<FlareForecast> of(SolarFlare flare, long tick, long horizonTicks) {
        Objects.requireNonNull(flare, "flare");
        if (horizonTicks <= 0) {
            return Optional.empty();
        }
        long into = Math.floorMod(tick + flare.phaseTicks(), flare.periodTicks());
        if (into < flare.durationTicks()) {
            return Optional.of(new FlareForecast(flare.star(), flare.durationTicks() - into, true));
        }
        long until = flare.periodTicks() - into;
        return until <= horizonTicks ? Optional.of(new FlareForecast(flare.star(), until, false)) : Optional.empty();
    }
}
