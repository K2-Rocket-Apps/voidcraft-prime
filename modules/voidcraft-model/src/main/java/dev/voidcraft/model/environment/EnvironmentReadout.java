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
 * @param flare a flare on the brightest flaring star, warned or erupting
 * @param shadowPermille how much starlight a planet blocks
 * @param hottestCelsius the hottest compartment, or the interior when there are none
 * @param shieldSharePermille of the energy that arrived, the share the shield faces took
 * @param fieldSharePermille of the energy that arrived, the share the polarized hull took
 * @param hullStopPermille the ionizing share the lit side's armour stops for crew inside
 * @param sunwardFace the face meeting the source most squarely, {@code ordinal + 1}; zero for none
 * @param arrivingPerSecond environmental energy arriving on the hull each second, all faces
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
        Optional<ShelterStatus> shelter,
        Optional<FlareStatus> flare,
        int shadowPermille,
        double hottestCelsius,
        int shieldSharePermille,
        int fieldSharePermille,
        int hullStopPermille,
        int sunwardFace,
        double arrivingPerSecond) {

    /** A readout with no equipment ledger yet. */
    public EnvironmentReadout(double solarMultiples, double unshelteredSolar, int radiationIndexPermille,
            double externalNanoGrayPerSecond, double crewNanoGrayPerSecond, long doseNanoGray, boolean irradiating,
            double hullCelsius, double interiorCelsius, int thermalBlockPermille, int radiationBlockPermille,
            ThermalBand hullBand, RadiationBand radiationBand, Optional<ShelterStatus> shelter,
            Optional<FlareStatus> flare, int shadowPermille, double hottestCelsius) {
        this(solarMultiples, unshelteredSolar, radiationIndexPermille, externalNanoGrayPerSecond,
                crewNanoGrayPerSecond, doseNanoGray, irradiating, hullCelsius, interiorCelsius, thermalBlockPermille,
                radiationBlockPermille, hullBand, radiationBand, shelter, flare, shadowPermille, hottestCelsius,
                0, 0, 0, 0, 0.0);
    }

    /** A readout with no flare, shadow or separate compartment temperature. */
    public EnvironmentReadout(double solarMultiples, double unshelteredSolar, int radiationIndexPermille,
            double externalNanoGrayPerSecond, double crewNanoGrayPerSecond, long doseNanoGray, boolean irradiating,
            double hullCelsius, double interiorCelsius, int thermalBlockPermille, int radiationBlockPermille,
            ThermalBand hullBand, RadiationBand radiationBand, Optional<ShelterStatus> shelter) {
        this(solarMultiples, unshelteredSolar, radiationIndexPermille, externalNanoGrayPerSecond,
                crewNanoGrayPerSecond, doseNanoGray, irradiating, hullCelsius, interiorCelsius, thermalBlockPermille,
                radiationBlockPermille, hullBand, radiationBand, shelter, Optional.empty(), 0, interiorCelsius);
    }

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
    /** 0 quiet, 1 flare warned, 2 flare erupting. */
    public static final int WORD_FLARE = 11;
    /** Seconds until the eruption, or until it ends. */
    public static final int WORD_FLARE_SECONDS = 12;
    public static final int WORD_SHADOW_PERMILLE = 13;
    public static final int WORD_HOTTEST_CELSIUS = 14;
    /** Of the energy that arrived, the permille the shield faces took (issue #1055). */
    public static final int WORD_SHIELD_SHARE = 15;
    /** Of the energy that arrived, the permille the polarized hull took. */
    public static final int WORD_FIELD_SHARE = 16;
    /** The ionizing permille the lit side's armour stops for crew inside. */
    public static final int WORD_HULL_STOP = 17;
    /** The face meeting the source most squarely, {@code ordinal + 1}; zero for none. */
    public static final int WORD_SUNWARD_FACE = 18;
    /** Environmental energy arriving on the hull each second. */
    public static final int WORD_ARRIVING = 19;
    /** How many console words a readout takes. */
    public static final int WORDS = 20;

    public EnvironmentReadout {
        Objects.requireNonNull(hullBand, "hullBand");
        Objects.requireNonNull(radiationBand, "radiationBand");
        Objects.requireNonNull(shelter, "shelter");
        Objects.requireNonNull(flare, "flare");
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
                exposure.solarMultiples(), exposure.radiationIndexPermille(), 0, 0, tuning)
                + exposure.context().beltNanoGrayPerSecond();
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
                exposure.shelter(),
                exposure.context().flare(),
                exposure.context().shadowPermille(),
                tick.thermal().interiorCelsius());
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
     * This readout with the hottest room's temperature.
     *
     * @param celsius the hottest compartment
     * @return the readout
     */
    public EnvironmentReadout withHottest(double celsius) {
        return new EnvironmentReadout(solarMultiples, unshelteredSolar, radiationIndexPermille,
                externalNanoGrayPerSecond, crewNanoGrayPerSecond, doseNanoGray, irradiating, hullCelsius,
                interiorCelsius, thermalBlockPermille, radiationBlockPermille, hullBand, radiationBand, shelter, flare,
                shadowPermille, celsius, shieldSharePermille, fieldSharePermille, hullStopPermille, sunwardFace,
                arrivingPerSecond);
    }

    /**
     * This readout with what the ship's own equipment did with the last ledger.
     *
     * @param load the last ledger
     * @param hullStop the lit side's ionizing stop
     * @return the readout
     */
    public EnvironmentReadout withEquipment(EnvironmentLoad load, int hullStop) {
        Objects.requireNonNull(load, "load");
        long arrived = 0;
        long shield = 0;
        long field = 0;
        for (EnvironmentLoad.FaceLoad face : load.faces()) {
            arrived += face.incoming();
            shield += face.shieldAbsorbed();
            field += face.fieldAbsorbed();
        }
        int sunward = load.heaviest().map(face -> face.face().ordinal() + 1).orElse(0);
        double perSecond = load.seconds() > 0.0 ? arrived / load.seconds() : 0.0;
        return new EnvironmentReadout(solarMultiples, unshelteredSolar, radiationIndexPermille,
                externalNanoGrayPerSecond, crewNanoGrayPerSecond, doseNanoGray, irradiating, hullCelsius,
                interiorCelsius, thermalBlockPermille, radiationBlockPermille, hullBand, radiationBand, shelter, flare,
                shadowPermille, hottestCelsius,
                arrived == 0 ? 0 : (int) (shield * 1_000L / arrived),
                arrived == 0 ? 0 : (int) (field * 1_000L / arrived),
                Math.max(0, Math.min(1_000, hullStop)), sunward, perSecond);
    }

    /**
     * The flare warning: caution while warned, warning while erupting.
     *
     * @return empty while the star is quiet
     */
    public Optional<Severity> flareSeverity() {
        return flare.map(status -> status.stage() == FlareStatus.Stage.ACTIVE ? Severity.WARNING : Severity.CAUTION);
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
        words[WORD_FLARE] = flare.map(status -> status.stage() == FlareStatus.Stage.ACTIVE ? 2 : 1).orElse(0);
        words[WORD_FLARE_SECONDS] = flare.map(status -> word(status.ticksRemaining() / 20.0)).orElse(0);
        words[WORD_SHADOW_PERMILLE] = shadowPermille;
        words[WORD_HOTTEST_CELSIUS] = word(hottestCelsius);
        words[WORD_SHIELD_SHARE] = shieldSharePermille;
        words[WORD_FIELD_SHARE] = fieldSharePermille;
        words[WORD_HULL_STOP] = hullStopPermille;
        words[WORD_SUNWARD_FACE] = sunwardFace;
        words[WORD_ARRIVING] = word(arrivingPerSecond);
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
