package dev.voidcraft.model.environment;

/**
 * Every threshold and conversion the environmental engine uses.
 *
 * <p>Nothing in the step reads a constant the operator cannot replace. A value outside its ceiling is refused at
 * construction. The engine no longer decides how much a shield, a polarized hull or an armour plate stops: those come
 * from the ship's own equipment. What stays here is how much energy the sky delivers to one hull cell, how a ship's
 * temperature follows what got through, and the crew's dose bands.
 *
 * <p>The defaults keep a packed Earth orbit comfortable, put an unshielded ship at Mercury's packed orbit on the
 * warning ladder, and leave whether a shield face holds to its emitters (schema 2, issue #1055).
 *
 * @param enabled whether a loaded file wants the engine on; the process kill switch is separate
 * @param degreesPerSolar Celsius added to comfort per solar constant that reaches the hull
 * @param comfortCelsius the temperature a ship sheds toward in free space
 * @param hullTimeConstantSeconds seconds for the hull to close 63 percent of the gap
 * @param interiorTimeConstantSeconds seconds for the interior to follow the hull
 * @param warmCelsius display band; no harm
 * @param warningCelsius heat warning; the reactors start carrying the hull's heat here
 * @param strainCelsius heat warning
 * @param damageCelsius heat warning; a room above it damages the equipment in it
 * @param maxCelsius clamp for a computed temperature
 * @param hullAttenuationPermille ionizing fraction a hull not yet surveyed stops for crew inside
 * @param doseNanoGrayPerSolarSecond unattenuated dose rate at one solar constant and index 1000
 * @param noticeDoseNanoGray accumulated dose where the crew is told
 * @param strainDoseNanoGray accumulated dose where strain begins
 * @param harmDoseNanoGray accumulated dose where harm begins
 * @param acuteNanoGrayPerSecond rate that harms before the integral catches up
 * @param sampleIntervalTicks minimum ticks between samples of one ship
 * @param shipsPerTick most ships sampled in one tick
 * @param recoveryBelowNanoGrayPerSecond transmitted rate under which a body heals and old dose stops hurting
 * @param doseRecoveryHalfLifeSeconds seconds for an old dose to halve while healing
 * @param sheltersEnabled whether sheltered zones screen the ships inside them
 * @param thermalEnergyPerCellSolarSecond damage-pipeline energy one solar constant delivers to one hull cell squarely
 *     facing the star, per second
 * @param ionizingEnergyPerCellSolarSecond the same for the ionizing part, per solar constant at index 1000
 * @param exposureWindowSeconds the exposure one environmental strike carries: a hull cell is struck at most once a
 *     window, with what reached it over one window
 * @param raysPerSample the most environmental strikes one ship submits per sample
 * @param radiationHalvingCost a material's destroy cost that halves the ionizing flux through one layer of it
 * @param roomEnergyPerDegree strike energy for each degree a room is above {@code damageCelsius}
 * @param surveyReadsPerTick hull cells the face survey reads in one tick, across every ship
 */
public record EnvironmentTuning(
        boolean enabled,
        double degreesPerSolar,
        double comfortCelsius,
        double hullTimeConstantSeconds,
        double interiorTimeConstantSeconds,
        double warmCelsius,
        double warningCelsius,
        double strainCelsius,
        double damageCelsius,
        double maxCelsius,
        int hullAttenuationPermille,
        int doseNanoGrayPerSolarSecond,
        long noticeDoseNanoGray,
        long strainDoseNanoGray,
        long harmDoseNanoGray,
        int acuteNanoGrayPerSecond,
        int sampleIntervalTicks,
        int shipsPerTick,
        int recoveryBelowNanoGrayPerSecond,
        double doseRecoveryHalfLifeSeconds,
        boolean sheltersEnabled,
        double thermalEnergyPerCellSolarSecond,
        double ionizingEnergyPerCellSolarSecond,
        double exposureWindowSeconds,
        int raysPerSample,
        double radiationHalvingCost,
        double roomEnergyPerDegree,
        int surveyReadsPerTick) {

    /** Schema of {@code voidcraft-environment.properties}. */
    public static final int VERSION = 2;

    /** The file an operator puts in the config directory. */
    public static final String FILE_NAME = "voidcraft-environment.properties";

    public EnvironmentTuning {
        requirePositive(degreesPerSolar, 100.0, "degreesPerSolar");
        requireRange(comfortCelsius, 0.0, 80.0, "comfortCelsius");
        requirePositive(hullTimeConstantSeconds, 3_600.0, "hullTimeConstantSeconds");
        requirePositive(interiorTimeConstantSeconds, 3_600.0, "interiorTimeConstantSeconds");
        requireRange(maxCelsius, 100.0, 5_000.0, "maxCelsius");
        if (!(comfortCelsius < warmCelsius
                && warmCelsius < warningCelsius
                && warningCelsius < strainCelsius
                && strainCelsius < damageCelsius
                && damageCelsius < maxCelsius)) {
            throw new IllegalArgumentException(
                    "temperature bands must increase: comfort < warm < warning < strain < damage < max");
        }
        EnvironmentProtection.requirePermille(hullAttenuationPermille, "hullAttenuationPermille");
        requireRange(doseNanoGrayPerSolarSecond, 0, 1_000_000_000, "doseNanoGrayPerSolarSecond");
        if (noticeDoseNanoGray < 0
                || strainDoseNanoGray < noticeDoseNanoGray
                || harmDoseNanoGray < strainDoseNanoGray) {
            throw new IllegalArgumentException("dose thresholds must be notice <= strain <= harm");
        }
        requireRange(acuteNanoGrayPerSecond, 0, 1_000_000_000, "acuteNanoGrayPerSecond");
        requireRange(sampleIntervalTicks, 1, 1_200, "sampleIntervalTicks");
        requireRange(shipsPerTick, 1, 256, "shipsPerTick");
        requireRange(recoveryBelowNanoGrayPerSecond, 0, 1_000_000_000, "recoveryBelowNanoGrayPerSecond");
        requirePositive(doseRecoveryHalfLifeSeconds, 604_800.0, "doseRecoveryHalfLifeSeconds");
        requireRange(thermalEnergyPerCellSolarSecond, 0.0, 100.0, "thermalEnergyPerCellSolarSecond");
        requireRange(ionizingEnergyPerCellSolarSecond, 0.0, 100.0, "ionizingEnergyPerCellSolarSecond");
        requirePositive(exposureWindowSeconds, 600.0, "exposureWindowSeconds");
        requireRange(raysPerSample, 0, 256, "raysPerSample");
        requirePositive(radiationHalvingCost, 1_000_000.0, "radiationHalvingCost");
        requireRange(roomEnergyPerDegree, 0.0, 1_000.0, "roomEnergyPerDegree");
        requireRange(surveyReadsPerTick, 64, 1_000_000, "surveyReadsPerTick");
    }

    /**
     * The shipped balance described on the record.
     *
     * <p>One solar constant gives a hull cell 0.0175 heat energy a second and 0.005 ionizing energy at Sol's index,
     * so a strike carrying a 30-second window gives about half an energy per solar constant: nothing even against
     * exposed machinery (armour 4) at Mercury's 6.7 solar constants, plating and ablative skin burning near 55, capital
     * plate going deep inside, strategic plate holding. A face showing the sky 330 cells (an Endeavour's beam) takes
     * about 7 energy a second at Earth and 50 at Mercury: one standard emitter (80 a second) holds Mercury, one light
     * emitter (40) does not, and a capital face (320) holds four times as close.
     *
     * @return the default tuning
     */
    public static EnvironmentTuning defaults() {
        return new EnvironmentTuning(
                true,
                9.0,
                20.0,
                40.0,
                25.0,
                28.0,
                75.0,
                100.0,
                140.0,
                2_000.0,
                400,
                20,
                5_000_000L,
                10_000_000L,
                20_000_000L,
                2_000,
                20,
                8,
                100,
                1_200.0,
                true,
                0.0175,
                0.005,
                30.0,
                24,
                98.0,
                0.25,
                4_096);
    }

    /**
     * The default numbers with the engine switched off.
     *
     * <p>A file that will not parse uses this so a bad config cannot heat a ship.
     *
     * @return defaults with {@code enabled} false
     */
    public static EnvironmentTuning disabled() {
        return defaults().withEnabled(false);
    }

    /**
     * This tuning with the engine on or off.
     *
     * @param on whether it runs
     * @return the tuning
     */
    public EnvironmentTuning withEnabled(boolean on) {
        return new EnvironmentTuning(on, degreesPerSolar, comfortCelsius, hullTimeConstantSeconds,
                interiorTimeConstantSeconds, warmCelsius, warningCelsius, strainCelsius, damageCelsius, maxCelsius,
                hullAttenuationPermille, doseNanoGrayPerSolarSecond, noticeDoseNanoGray, strainDoseNanoGray,
                harmDoseNanoGray, acuteNanoGrayPerSecond, sampleIntervalTicks, shipsPerTick,
                recoveryBelowNanoGrayPerSecond, doseRecoveryHalfLifeSeconds, sheltersEnabled,
                thermalEnergyPerCellSolarSecond, ionizingEnergyPerCellSolarSecond, exposureWindowSeconds,
                raysPerSample, radiationHalvingCost, roomEnergyPerDegree, surveyReadsPerTick);
    }

    private static void requirePositive(double value, double max, String name) {
        if (!Double.isFinite(value) || value <= 0.0 || value > max) {
            throw new IllegalArgumentException(name + " must be in (0, " + max + "], got " + value);
        }
    }

    private static void requireRange(double value, double min, double max, String name) {
        if (!Double.isFinite(value) || value < min || value > max) {
            throw new IllegalArgumentException(name + " must be in [" + min + ", " + max + "], got " + value);
        }
    }

    private static void requireRange(int value, int min, int max, String name) {
        if (value < min || value > max) {
            throw new IllegalArgumentException(name + " must be in [" + min + ", " + max + "], got " + value);
        }
    }
}
