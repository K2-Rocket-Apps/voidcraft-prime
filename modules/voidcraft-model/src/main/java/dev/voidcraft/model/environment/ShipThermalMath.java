package dev.voidcraft.model.environment;

import java.util.OptionalDouble;

/**
 * Ship heat as a damped approach to a flux-defined equilibrium.
 *
 * <p>The equilibrium is comfort plus a configured rise per unblocked solar constant. A real
 * hull's thermal mass would make a flyby do nothing on a play session, so the time constant is
 * gameplay data (tens of seconds), while the flux that drives the target is
 * {@link StellarFlux}'s inverse square. Interior temperature follows the hull and does not see
 * the star directly.
 */
public final class ShipThermalMath {

    private ShipThermalMath() {
    }

    /**
     * The temperature a ship settles at if the flux and the block do not change.
     *
     * @param solarMultiples bolometric flux relative to the solar constant, summed over sources
     * @param thermalBlockPermille fraction stopped, 0 to 1000
     * @param tuning the rise per solar constant and the comfort temperature
     * @return Celsius
     */
    public static double equilibriumCelsius(
            double solarMultiples, int thermalBlockPermille, EnvironmentTuning tuning) {
        return tuning.comfortCelsius() + tuning.degreesPerSolar() * transmitted(solarMultiples, thermalBlockPermille);
    }

    /**
     * Steps the hull toward its equilibrium and the interior toward the hull, analytically.
     *
     * @param state the temperatures at the start of the interval
     * @param solarMultiples bolometric flux relative to the solar constant
     * @param thermalBlockPermille fraction stopped
     * @param elapsedSeconds the interval, zero returns the same temperatures
     * @param tuning time constants and the clamp
     * @return the temperatures at the end of the interval
     */
    public static ShipThermalState advance(
            ShipThermalState state,
            double solarMultiples,
            int thermalBlockPermille,
            double elapsedSeconds,
            EnvironmentTuning tuning) {
        return advance(state, solarMultiples, thermalBlockPermille, elapsedSeconds, tuning,
                tuning.comfortCelsius(), 0.0);
    }

    /**
     * As {@link #advance(ShipThermalState, double, int, double, EnvironmentTuning)}, shedding toward
     * {@code baseCelsius} (the air on a world, comfort in space) with reactor loops cooling the interior.
     *
     * @param state the temperatures at the start of the interval
     * @param solarMultiples heat flux relative to the solar constant
     * @param thermalBlockPermille fraction stopped
     * @param elapsedSeconds the interval
     * @param tuning time constants and the clamp
     * @param baseCelsius what the hull settles to with no flux
     * @param coolingCelsius degrees the cooling loops take off the interior, never below the base
     * @return the temperatures at the end of the interval
     */
    public static ShipThermalState advance(
            ShipThermalState state,
            double solarMultiples,
            int thermalBlockPermille,
            double elapsedSeconds,
            EnvironmentTuning tuning,
            double baseCelsius,
            double coolingCelsius) {
        requireElapsed(elapsedSeconds);
        double target = baseCelsius
                + tuning.degreesPerSolar() * transmitted(solarMultiples, thermalBlockPermille);
        double hull = approach(state.hullCelsius(), target, elapsedSeconds, tuning.hullTimeConstantSeconds());
        double cooled = cooled(hull, baseCelsius, coolingCelsius);
        double interior = approach(
                state.interiorCelsius(), cooled, elapsedSeconds, tuning.interiorTimeConstantSeconds());
        return ShipThermalState.atCelsius(clamp(hull, tuning), clamp(interior, tuning));
    }

    /**
     * The temperature behind the hull once the reactor loops have taken their share.
     *
     * @param hullCelsius the hull
     * @param baseCelsius what the hull settles to with no flux; the loops never cool below it
     * @param coolingCelsius degrees the loops take off
     * @return Celsius
     */
    public static double cooled(double hullCelsius, double baseCelsius, double coolingCelsius) {
        return Math.max(Math.min(hullCelsius, baseCelsius), hullCelsius - coolingCelsius);
    }

    /**
     * Game watts to hold this thermal block against the flux. Zero when nothing is blocked.
     *
     * @param solarMultiples bolometric flux relative to the solar constant
     * @param thermalBlockPermille fraction stopped
     * @param tuning {@link EnvironmentTuning#shieldWattsAtOneSolar()}
     * @return rounded watts, saturating at {@link Integer#MAX_VALUE}
     */
    public static int shieldGameWatts(double solarMultiples, int thermalBlockPermille, EnvironmentTuning tuning) {
        double transmittedBlock = transmitted(solarMultiples, 1_000 - thermalBlockPermille);
        if (transmittedBlock <= 0.0 || tuning.shieldWattsAtOneSolar() == 0) {
            return 0;
        }
        double watts = tuning.shieldWattsAtOneSolar() * transmittedBlock;
        if (watts >= Integer.MAX_VALUE) {
            return Integer.MAX_VALUE;
        }
        return (int) Math.round(watts);
    }

    /**
     * Seconds until a rising or falling exponential reaches a threshold.
     *
     * @param currentCelsius the temperature now
     * @param targetCelsius the equilibrium
     * @param thresholdCelsius the band edge
     * @param timeConstantSeconds the approach time constant
     * @return empty when the target is on the safe side of the threshold; zero when the current
     *     temperature is already there
     */
    public static OptionalDouble secondsUntilCelsius(
            double currentCelsius, double targetCelsius, double thresholdCelsius, double timeConstantSeconds) {
        if (!Double.isFinite(currentCelsius) || !Double.isFinite(targetCelsius) || !Double.isFinite(thresholdCelsius)) {
            throw new IllegalArgumentException("temperatures must be finite");
        }
        if (!Double.isFinite(timeConstantSeconds) || timeConstantSeconds <= 0.0) {
            throw new IllegalArgumentException("timeConstantSeconds must be positive");
        }
        if (currentCelsius >= thresholdCelsius) {
            return OptionalDouble.of(0.0);
        }
        if (targetCelsius <= thresholdCelsius) {
            return OptionalDouble.empty();
        }
        double ratio = (thresholdCelsius - targetCelsius) / (currentCelsius - targetCelsius);
        if (ratio <= 0.0 || ratio >= 1.0) {
            return OptionalDouble.empty();
        }
        return OptionalDouble.of(-timeConstantSeconds * Math.log(ratio));
    }

    /**
     * Unblocked solar constants.
     *
     * @param solarMultiples flux relative to the solar constant
     * @param thermalBlockPermille fraction stopped
     * @return the product
     */
    public static double transmitted(double solarMultiples, int thermalBlockPermille) {
        if (!Double.isFinite(solarMultiples) || solarMultiples < 0.0) {
            throw new IllegalArgumentException(
                    "solarMultiples must be finite and non-negative, got " + solarMultiples);
        }
        EnvironmentProtection.requirePermille(thermalBlockPermille, "thermalBlockPermille");
        return solarMultiples * (1_000 - thermalBlockPermille) / 1_000.0;
    }

    private static double approach(double current, double target, double elapsedSeconds, double timeConstant) {
        if (elapsedSeconds == 0.0) {
            return current;
        }
        double alpha = 1.0 - Math.exp(-elapsedSeconds / timeConstant);
        return current + (target - current) * alpha;
    }

    private static double clamp(double celsius, EnvironmentTuning tuning) {
        return Math.min(tuning.maxCelsius(), Math.max(0.0, celsius));
    }

    private static void requireElapsed(double elapsedSeconds) {
        if (!Double.isFinite(elapsedSeconds) || elapsedSeconds < 0.0) {
            throw new IllegalArgumentException(
                    "elapsedSeconds must be finite and non-negative, got " + elapsedSeconds);
        }
    }
}
