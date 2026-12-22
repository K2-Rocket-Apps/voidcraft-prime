package dev.voidcraft.model.environment;

/**
 * One ship's hull and interior temperatures.
 *
 * <p>Both are integer millidegrees Celsius above 0 °C, so a step is integer state. There is one
 * pair per ship. Compartment gradients are a later source, not a field here. The floor is 0 °C,
 * the free-space rest of this model; a later planetary-cold source can extend it.
 *
 * @param hullMillicelsius hull temperature, millidegrees Celsius above 0 °C
 * @param interiorMillicelsius interior temperature, millidegrees Celsius above 0 °C
 */
public record ShipThermalState(int hullMillicelsius, int interiorMillicelsius) {

    /** The floor, 0 °C. */
    public static final int FLOOR = 0;

    public ShipThermalState {
        if (hullMillicelsius < 0 || interiorMillicelsius < 0) {
            throw new IllegalArgumentException(
                    "temperatures must be non-negative millidegrees Celsius, got hull " + hullMillicelsius
                            + " interior " + interiorMillicelsius);
        }
    }

    /**
     * Both temperatures at the tuning's comfort point.
     *
     * @param tuning the comfort temperature
     * @return a ship that has been sitting in free space
     */
    public static ShipThermalState comfortable(EnvironmentTuning tuning) {
        int millicelsius = millicelsius(tuning.comfortCelsius());
        return new ShipThermalState(millicelsius, millicelsius);
    }

    /**
     * A state at two Celsius temperatures, rounded to millidegrees.
     *
     * @param hullCelsius hull temperature
     * @param interiorCelsius interior temperature
     * @return the state
     */
    public static ShipThermalState atCelsius(double hullCelsius, double interiorCelsius) {
        return new ShipThermalState(millicelsius(hullCelsius), millicelsius(interiorCelsius));
    }

    /**
     * Hull temperature in Celsius.
     *
     * @return hull millidegrees / 1000
     */
    public double hullCelsius() {
        return hullMillicelsius / 1000.0;
    }

    /**
     * Interior temperature in Celsius.
     *
     * @return interior millidegrees / 1000
     */
    public double interiorCelsius() {
        return interiorMillicelsius / 1000.0;
    }

    static int millicelsius(double celsius) {
        if (!Double.isFinite(celsius) || celsius < 0.0) {
            throw new IllegalArgumentException("celsius must be finite and non-negative, got " + celsius);
        }
        double scaled = celsius * 1000.0;
        if (scaled >= Integer.MAX_VALUE) {
            return Integer.MAX_VALUE;
        }
        return (int) Math.round(scaled);
    }
}
