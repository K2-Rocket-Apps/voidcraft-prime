package dev.voidcraft.model.environment;

import java.util.Objects;
import java.util.Optional;

/**
 * What a crew member can read about the space around their ship: the one source for the Engineering
 * console, the Captain's systems feed, Lumen and the bridge warnings.
 *
 * @param solarMultiples flux reaching the hull, solar constants, after any shelter
 * @param unshelteredSolar flux without a shelter
 * @param radiationIndexPermille the source's ionizing index
 * @param externalNanoGrayPerSecond dose rate outside the hull, before shields and hull
 * @param crewNanoGrayPerSecond dose rate reaching the crew
 * @param doseNanoGray the ship's representative accumulated dose
 * @param irradiating whether the crew rate is at or above the recovery threshold
 * @param hullCelsius hull temperature
 * @param interiorCelsius interior temperature
 * @param thermalBlockPermille heat the shields stop
 * @param radiationBlockPermille radiation the shields stop
 * @param hullBand the hull's band
 * @param radiationBand the crew's band
 * @param shelter what screens the ship, if anything
 */
public record EnvironmentReadout(
        double solarMultiples,
        double unshelteredSolar,
        int radiationIndexPermille,
        double externalNanoGrayPerSecond,
        double crewNanoGrayPerSecond,
        long doseNanoGray,
        boolean irradiating,
        double hullCelsius,
        double interiorCelsius,
        int thermalBlockPermille,
        int radiationBlockPermille,
        ThermalBand hullBand,
        RadiationBand radiationBand,
        Optional<ShelterStatus> shelter) {

    /** How urgently a warning should read. */
    public enum Severity {
        CAUTION,
        WARNING,
        CRITICAL
    }

    /** Console word indices, inside {@link #words()}. */
    public static final int WORD_PRESENT = 0;
    public static final int WORD_HULL_BAND = 1;
    public static final int WORD_HULL_CELSIUS = 2;
    public static final int WORD_INTERIOR_CELSIUS = 3;
    /** Solar constants times one hundred. */
    public static final int WORD_SOLAR_CENTI = 4;
    /** External dose rate, nGy/s. */
    public static final int WORD_EXTERNAL_RATE = 5;
    /** Crew dose rate, nGy/s. */
    public static final int WORD_CREW_RATE = 6;
    public static final int WORD_THERMAL_BLOCK = 7;
    public static final int WORD_RADIATION_BLOCK = 8;
    public static final int WORD_SHELTER_PERMILLE = 9;
    public static final int WORD_RADIATION_BAND = 10;
    /** How many console words a readout takes. */
    public static final int WORDS = 11;

    public EnvironmentReadout {
        Objects.requireNonNull(hullBand, "hullBand");
        Objects.requireNonNull(radiationBand, "radiationBand");
        Objects.requireNonNull(shelter, "shelter");
    }

    /**
     * The readout of the last sample a ship holds.
     *
     * @param reading the book's sample with its inputs
     * @param tuning thresholds
     * @return the readout
     */
    public static EnvironmentReadout of(ShipEnvironmentBook.Reading reading, EnvironmentTuning tuning) {
        Objects.requireNonNull(reading, "reading");
        Objects.requireNonNull(tuning, "tuning");
        StellarExposure exposure = reading.exposure();
        EnvironmentTick tick = reading.sample();
        double external = CrewDoseMath.rateNanoGrayPerSecond(
                exposure.solarMultiples(), exposure.radiationIndexPermille(), 0, 0, tuning);
        return new EnvironmentReadout(
                exposure.solarMultiples(),
                exposure.shelter().map(ShelterStatus::unshelteredSolar).orElse(exposure.solarMultiples()),
                exposure.radiationIndexPermille(),
                external,
                tick.doseRateNanoGrayPerSecond(),
                tick.dose().accumulatedNanoGray(),
                tick.doseRateNanoGrayPerSecond() >= tuning.recoveryBelowNanoGrayPerSecond(),
                tick.thermal().hullCelsius(),
                tick.thermal().interiorCelsius(),
                reading.protection().thermalBlockPermille(),
                reading.protection().radiationBlockPermille(),
                tick.hullBand(),
                tick.radiationBand(),
                exposure.shelter());
    }

    /**
     * The heat warning, from warning band upward.
     *
     * @return empty while the hull is nominal or warm
     */
    public Optional<Severity> heatSeverity() {
        return switch (hullBand) {
            case NOMINAL, WARM -> Optional.empty();
            case WARNING -> Optional.of(Severity.CAUTION);
            case STRAIN -> Optional.of(Severity.WARNING);
            case DAMAGE -> Optional.of(Severity.CRITICAL);
        };
    }

    /**
     * The radiation warning, only while the crew is being irradiated.
     *
     * @return empty when the rate is below the recovery threshold and not acute
     */
    public Optional<Severity> radiationSeverity() {
        if (radiationBand == RadiationBand.ACUTE) {
            return Optional.of(Severity.CRITICAL);
        }
        if (!irradiating) {
            return Optional.empty();
        }
        return Optional.of(switch (radiationBand) {
            case HARM -> Severity.CRITICAL;
            case STRAIN -> Severity.WARNING;
            default -> Severity.CAUTION;
        });
    }

    /**
     * The readout as console words, each inside a vanilla menu short.
     *
     * @return {@link #WORDS} words
     */
    public int[] words() {
        int[] words = new int[WORDS];
        words[WORD_PRESENT] = 1;
        words[WORD_HULL_BAND] = hullBand.ordinal();
        words[WORD_HULL_CELSIUS] = word(hullCelsius);
        words[WORD_INTERIOR_CELSIUS] = word(interiorCelsius);
        words[WORD_SOLAR_CENTI] = word(solarMultiples * 100.0);
        words[WORD_EXTERNAL_RATE] = word(externalNanoGrayPerSecond);
        words[WORD_CREW_RATE] = word(crewNanoGrayPerSecond);
        words[WORD_THERMAL_BLOCK] = thermalBlockPermille;
        words[WORD_RADIATION_BLOCK] = radiationBlockPermille;
        words[WORD_SHELTER_PERMILLE] = shelter.map(ShelterStatus::coveragePermille).orElse(0);
        words[WORD_RADIATION_BAND] = radiationBand.ordinal();
        return words;
    }

    /**
     * Words for a ship with no sample.
     *
     * @return all zero
     */
    public static int[] absentWords() {
        return new int[WORDS];
    }

    private static int word(double value) {
        return (int) Math.max(0L, Math.min(Short.MAX_VALUE, Math.round(value)));
    }
}
