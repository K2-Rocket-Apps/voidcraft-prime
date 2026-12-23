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

    /**
     * What the ship's own equipment did with the last ledger (issue #1055): each lit face's energy and what its shield
     * face and polarized section took, the surveyed hull, the lit side's ionizing stop, strikes and scorch.
     *
     * @param load the last ledger
     * @param hull the surveyed faces
     * @param hullStop the lit side's ionizing stop, empty before a survey
     * @param strikes strikes submitted since this run began
     * @param scorched hull cells environmental strikes have damaged
     * @param hottestRoom the hottest room, NaN when none
     * @return the text
     */
    public static String equipment(EnvironmentLoad load, HullFaces hull, java.util.OptionalInt hullStop,
            long strikes, int scorched, double hottestRoom) {
        Objects.requireNonNull(load, "load");
        Objects.requireNonNull(hull, "hull");
        Objects.requireNonNull(hullStop, "hullStop");
        StringBuilder faces = new StringBuilder();
        for (EnvironmentLoad.FaceLoad face : load.faces()) {
            if (faces.length() > 0) {
                faces.append(',');
            }
            faces.append(String.format(Locale.ROOT, "%s:%d/s:shield%d:field%d:hull%d",
                    face.face(),
                    load.seconds() > 0.0 ? Math.round(face.incoming() / load.seconds()) : 0L,
                    Math.round(face.shieldFraction() * 1_000.0),
                    Math.round(face.fieldFraction() * 1_000.0),
                    Math.round(face.passFraction() * 1_000.0)));
        }
        long patches = hull.faces().values().stream().mapToLong(face -> face.patches().size()).sum();
        return String.format(Locale.ROOT,
                "faces=[%s] surveyed=%s patches=%d hullStop=%s strikes=%d scorched=%d hottestRoom=%s",
                faces.length() == 0 ? "none" : faces,
                hull.surveyed() ? "gen" + hull.generation() : "no",
                patches,
                hullStop.isPresent() ? Integer.toString(hullStop.getAsInt()) : "unsurveyed",
                strikes,
                scorched,
                Double.isNaN(hottestRoom) ? "none" : String.format(Locale.ROOT, "%.1fC", hottestRoom));
    }
}
