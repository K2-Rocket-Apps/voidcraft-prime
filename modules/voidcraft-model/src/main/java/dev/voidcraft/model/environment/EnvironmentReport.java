package dev.voidcraft.model.environment;

import dev.voidcraft.model.ship.ShipKey;
import java.util.Locale;
import java.util.Objects;

/**
 * The text {@code /voidcraftdev inspect environment} prints, and the fields a later console reads.
 *
 * <p>Every number comes from the sample the caller already holds. Nothing here measures a ship.
 */
public final class EnvironmentReport {

    private EnvironmentReport() {
    }

    /**
     * One line for one ship.
     *
     * @param ship the ship
     * @param thermal temperatures
     * @param dose representative dose
     * @param doseRateNanoGrayPerSecond the transmitted rate
     * @param exposure the sample, or {@link StellarExposure#NONE}
     * @param protection the block that was applied
     * @param tuning band thresholds
     * @return the report
     */
    public static String text(
            ShipKey ship,
            ShipThermalState thermal,
            CrewDoseState dose,
            double doseRateNanoGrayPerSecond,
            StellarExposure exposure,
            EnvironmentProtection protection,
            EnvironmentTuning tuning) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(thermal, "thermal");
        Objects.requireNonNull(dose, "dose");
        Objects.requireNonNull(exposure, "exposure");
        Objects.requireNonNull(protection, "protection");
        Objects.requireNonNull(tuning, "tuning");
        ThermalBand hull = ThermalBand.of(thermal.hullCelsius(), tuning);
        RadiationBand radiation = RadiationBand.of(
                doseRateNanoGrayPerSecond, dose.accumulatedNanoGray(), tuning);
        return String.format(Locale.ROOT,
                "environment ship=%d hull=%.1fC interior=%.1fC band=%s dose=%dnGy rate=%.1fnGy/s "
                        + "solar=%.3f radIndex=%d thermalBlock=%d radiationBlock=%d radiation=%s nearest=%s shelter=%s",
                ship.value(),
                thermal.hullCelsius(),
                thermal.interiorCelsius(),
                hull,
                dose.accumulatedNanoGray(),
                doseRateNanoGrayPerSecond,
                exposure.solarMultiples(),
                exposure.radiationIndexPermille(),
                protection.thermalBlockPermille(),
                protection.radiationBlockPermille(),
                radiation,
                exposure.nearest().map(key -> key.toString()).orElse("none"),
                exposure.shelter()
                        .map(shelter -> String.format(Locale.ROOT, "%s:%d unsheltered=%.3f",
                                shelter.id(), shelter.coveragePermille(), shelter.unshelteredSolar()))
                        .orElse("none"));
    }
}
