package dev.voidcraft.model.environment;

/**
 * Every threshold the environmental engine enforces.
 *
 * <p>Nothing in the step reads a constant the operator cannot replace. A value outside its
 * ceiling is refused at construction. The built-in defaults keep a packed Earth orbit
 * comfortable, put an unshielded ship at Mercury's packed orbit on the warning ladder, and let
 * raised shields hold that orbit.
 *
 * @param enabled whether a loaded file wants the engine on; the process kill switch is separate
 * @param degreesPerSolar Celsius added to comfort per unblocked solar constant
 * @param comfortCelsius the temperature a ship sheds toward in free space
 * @param hullTimeConstantSeconds seconds for the hull to close 63 percent of the gap
 * @param interiorTimeConstantSeconds seconds for the interior to follow the hull
 * @param warmCelsius display band; no harm
 * @param warningCelsius slow system wear
 * @param strainCelsius faster system wear
 * @param damageCelsius system wear plus hull energy
 * @param maxCelsius clamp for a computed temperature
 * @param shieldWattsAtOneSolar game watts to stop one solar constant completely
 * @param shieldThermalPermille thermal block a fully powered raised shield provides
 * @param shieldRadiationPermille radiation block a fully powered raised shield provides
 * @param hullAttenuationPermille ionizing fraction the hull itself stops for crew inside
 * @param doseNanoGrayPerSolarSecond unattenuated dose rate at one solar constant and index 1000
 * @param noticeDoseNanoGray accumulated dose where the crew is told
 * @param strainDoseNanoGray accumulated dose where strain begins
 * @param harmDoseNanoGray accumulated dose where harm begins
 * @param acuteNanoGrayPerSecond rate that harms before the integral catches up
 * @param sampleIntervalTicks minimum ticks between samples of one ship
 * @param shipsPerTick most ships sampled in one tick
 * @param warningIntervalTicks ticks between warning harm intents
 * @param strainIntervalTicks ticks between strain harm intents
 * @param damageIntervalTicks ticks between damage harm intents
 * @param warningHealth health removed by one warning strike
 * @param strainHealth health removed by one strain strike
 * @param damageHealth health removed by one damage strike
 * @param strikesPerInterval components a damage interval may touch
 * @param hullEnergy damage-pipeline energy in a damage interval
 * @param recoveryBelowNanoGrayPerSecond transmitted rate under which a body heals and old dose stops
 *     hurting
 * @param doseRecoveryHalfLifeSeconds seconds for an old dose to halve while healing
 * @param sheltersEnabled whether sheltered zones screen the ships inside them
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
        int shieldWattsAtOneSolar,
        int shieldThermalPermille,
        int shieldRadiationPermille,
        int hullAttenuationPermille,
        int doseNanoGrayPerSolarSecond,
        long noticeDoseNanoGray,
        long strainDoseNanoGray,
        long harmDoseNanoGray,
        int acuteNanoGrayPerSecond,
        int sampleIntervalTicks,
        int shipsPerTick,
        int warningIntervalTicks,
        int strainIntervalTicks,
        int damageIntervalTicks,
        int warningHealth,
        int strainHealth,
        int damageHealth,
        int strikesPerInterval,
        int hullEnergy,
        int recoveryBelowNanoGrayPerSecond,
        double doseRecoveryHalfLifeSeconds,
        boolean sheltersEnabled) {

    /** Schema of {@code voidcraft-environment.properties}. */
    public static final int VERSION = 1;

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
        requireRange(shieldWattsAtOneSolar, 0, 100_000, "shieldWattsAtOneSolar");
        EnvironmentProtection.requirePermille(shieldThermalPermille, "shieldThermalPermille");
        EnvironmentProtection.requirePermille(shieldRadiationPermille, "shieldRadiationPermille");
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
        requireRange(warningIntervalTicks, 1, 20_000, "warningIntervalTicks");
        requireRange(strainIntervalTicks, 1, 20_000, "strainIntervalTicks");
        requireRange(damageIntervalTicks, 1, 20_000, "damageIntervalTicks");
        requireRange(warningHealth, 0, 1_000, "warningHealth");
        requireRange(strainHealth, 0, 1_000, "strainHealth");
        requireRange(damageHealth, 0, 1_000, "damageHealth");
        requireRange(strikesPerInterval, 0, 8, "strikesPerInterval");
        requireRange(hullEnergy, 0, 10_000, "hullEnergy");
        requireRange(recoveryBelowNanoGrayPerSecond, 0, 1_000_000_000, "recoveryBelowNanoGrayPerSecond");
        requirePositive(doseRecoveryHalfLifeSeconds, 604_800.0, "doseRecoveryHalfLifeSeconds");
    }

    /**
     * The shipped balance described on the record.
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
                2,
                850,
                700,
                400,
                20,
                5_000_000L,
                10_000_000L,
                20_000_000L,
                2_000,
                20,
                8,
                100,
                20,
                20,
                1,
                2,
                4,
                1,
                30,
                100,
                1_200.0,
                true);
    }

    /**
     * The default numbers with the engine switched off.
     *
     * <p>A file that will not parse uses this so a bad config cannot heat a ship.
     *
     * @return defaults with {@code enabled} false
     */
    public static EnvironmentTuning disabled() {
        EnvironmentTuning defaults = defaults();
        return new EnvironmentTuning(
                false,
                defaults.degreesPerSolar(),
                defaults.comfortCelsius(),
                defaults.hullTimeConstantSeconds(),
                defaults.interiorTimeConstantSeconds(),
                defaults.warmCelsius(),
                defaults.warningCelsius(),
                defaults.strainCelsius(),
                defaults.damageCelsius(),
                defaults.maxCelsius(),
                defaults.shieldWattsAtOneSolar(),
                defaults.shieldThermalPermille(),
                defaults.shieldRadiationPermille(),
                defaults.hullAttenuationPermille(),
                defaults.doseNanoGrayPerSolarSecond(),
                defaults.noticeDoseNanoGray(),
                defaults.strainDoseNanoGray(),
                defaults.harmDoseNanoGray(),
                defaults.acuteNanoGrayPerSecond(),
                defaults.sampleIntervalTicks(),
                defaults.shipsPerTick(),
                defaults.warningIntervalTicks(),
                defaults.strainIntervalTicks(),
                defaults.damageIntervalTicks(),
                defaults.warningHealth(),
                defaults.strainHealth(),
                defaults.damageHealth(),
                defaults.strikesPerInterval(),
                defaults.hullEnergy(),
                defaults.recoveryBelowNanoGrayPerSecond(),
                defaults.doseRecoveryHalfLifeSeconds(),
                defaults.sheltersEnabled());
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
