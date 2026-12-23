package dev.voidcraft.model.environment;

/**
 * One environmental sample integrated across an interval.
 *
 * <p>Sources supply {@code solarMultiples} and a radiation index; the ship's own shields, polarization and hull say
 * what of them got through ({@link EnvironmentProtection}). This record is what a ship stores and what a console is
 * allowed to show. It does not apply harm: harm reaches a ship only as damage-pipeline strikes built from the energy
 * that got through.
 *
 * @param thermal hull and interior temperatures at the end of the interval
 * @param dose the crew dose at the end of the interval, for the person this sample follows
 * @param solarMultiples the flux the sample integrated, relative to the solar constant
 * @param doseRateNanoGrayPerSecond the transmitted rate at the end of the interval
 * @param hullBand the hull's band
 * @param interiorBand the interior's band
 * @param radiationBand the dose band
 */
public record EnvironmentTick(
        ShipThermalState thermal,
        CrewDoseState dose,
        double solarMultiples,
        double doseRateNanoGrayPerSecond,
        ThermalBand hullBand,
        ThermalBand interiorBand,
        RadiationBand radiationBand) {

    /**
     * Integrates heat and dose for one ship-level sample.
     *
     * @param thermal temperatures at the start
     * @param dose accumulated dose at the start
     * @param solarMultiples bolometric flux relative to the solar constant
     * @param radiationIndexPermille the dominating source's ionizing index
     * @param protection what the ship's shields and polarization stopped this interval
     * @param hullAttenuationPermille what the hull stops for crew inside; a caller without a hull passes 0
     * @param elapsedSeconds the interval
     * @param tuning thresholds and rates
     * @return the sample
     */
    public static EnvironmentTick integrate(
            ShipThermalState thermal,
            CrewDoseState dose,
            double solarMultiples,
            int radiationIndexPermille,
            EnvironmentProtection protection,
            int hullAttenuationPermille,
            double elapsedSeconds,
            EnvironmentTuning tuning) {
        return integrate(thermal, dose, solarMultiples, radiationIndexPermille, protection, hullAttenuationPermille,
                elapsedSeconds, tuning, ExposureContext.NONE, 0.0);
    }

    /**
     * As {@link #integrate}, with the sample's other sources.
     *
     * @param context belt particles and air around the hull
     * @param coolingFraction the share of the interior's heat the reactor loops carry away, 0 to 1
     * @return the sample
     */
    public static EnvironmentTick integrate(
            ShipThermalState thermal,
            CrewDoseState dose,
            double solarMultiples,
            int radiationIndexPermille,
            EnvironmentProtection protection,
            int hullAttenuationPermille,
            double elapsedSeconds,
            EnvironmentTuning tuning,
            ExposureContext context,
            double coolingFraction) {
        ShipThermalState nextThermal = ShipThermalMath.advance(
                thermal, solarMultiples, protection.thermalBlockPermille(), elapsedSeconds, tuning,
                context.ambientCelsius().orElse(tuning.comfortCelsius()), coolingFraction);
        double rate = CrewDoseMath.rateNanoGrayPerSecond(
                solarMultiples,
                radiationIndexPermille,
                protection.radiationBlockPermille(),
                hullAttenuationPermille,
                tuning)
                + CrewDoseMath.transmittedExternal(context.beltNanoGrayPerSecond(),
                        protection.radiationBlockPermille(), hullAttenuationPermille);
        CrewDoseState nextDose = CrewDoseMath.advance(dose, rate, elapsedSeconds, tuning);
        ThermalBand hullBand = ThermalBand.of(nextThermal.hullCelsius(), tuning);
        return new EnvironmentTick(
                nextThermal,
                nextDose,
                solarMultiples,
                rate,
                hullBand,
                ThermalBand.of(nextThermal.interiorCelsius(), tuning),
                RadiationBand.of(rate, nextDose.accumulatedNanoGray(), tuning));
    }
}
