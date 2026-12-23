package dev.voidcraft.model.environment;

/**
 * One environmental sample integrated across an interval.
 *
 * <p>Sources supply {@code solarMultiples} and a radiation index. This record is what a ship
 * stores and what a console is allowed to show. It does not apply harm.
 *
 * @param thermal hull and interior temperatures at the end of the interval
 * @param dose the crew dose at the end of the interval, for the person this sample follows
 * @param solarMultiples the flux the sample integrated, relative to the solar constant
 * @param doseRateNanoGrayPerSecond the transmitted rate at the end of the interval
 * @param shieldGameWatts game watts of holding the thermal block
 * @param hullBand the hull's band
 * @param interiorBand the interior's band
 * @param radiationBand the dose band
 * @param harm the hull band's intent; not yet applied
 */
public record EnvironmentTick(
        ShipThermalState thermal,
        CrewDoseState dose,
        double solarMultiples,
        double doseRateNanoGrayPerSecond,
        int shieldGameWatts,
        ThermalBand hullBand,
        ThermalBand interiorBand,
        RadiationBand radiationBand,
        ThermalHarm harm) {

    /**
     * Integrates heat and dose for one ship-level sample.
     *
     * @param thermal temperatures at the start
     * @param dose accumulated dose at the start
     * @param solarMultiples bolometric flux relative to the solar constant
     * @param radiationIndexPermille the dominating source's ionizing index
     * @param protection shield block for this interval
     * @param hullAttenuationPermille hull block for crew inside; a caller without a hull passes 0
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
     * @param coolingCelsius degrees the reactor loops take off the interior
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
            double coolingCelsius) {
        ShipThermalState nextThermal = ShipThermalMath.advance(
                thermal, solarMultiples, protection.thermalBlockPermille(), elapsedSeconds, tuning,
                context.ambientCelsius().orElse(tuning.comfortCelsius()), coolingCelsius);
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
                ShipThermalMath.shieldGameWatts(solarMultiples, protection.thermalBlockPermille(), tuning),
                hullBand,
                ThermalBand.of(nextThermal.interiorCelsius(), tuning),
                RadiationBand.of(rate, nextDose.accumulatedNanoGray(), tuning),
                ThermalHarm.forBand(hullBand, tuning));
    }
}
