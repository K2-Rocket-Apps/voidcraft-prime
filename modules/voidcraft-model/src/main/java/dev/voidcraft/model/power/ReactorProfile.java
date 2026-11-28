package dev.voidcraft.model.power;

/**
 * Balance data for one reactor class. Every field is an exact integer per ADR-0017 D3.
 *
 * <p>This record is configuration, deliberately separate from the architecture that consumes it:
 * {@link ReactorMath} never hard-codes a threshold, and rebalancing a profile cannot change a
 * contract. Heat units are abstract; {@code heatPerHundredWatts} scales utilized watts into heat
 * so sub-watt granularity stays integer.
 *
 * @param rampUpWattsPerTick most the output ceiling may rise in one tick
 * @param rampDownWattsPerTick most the output ceiling may fall in one tick
 * @param heatPerHundredWatts heat generated per one hundred utilized watts per tick
 * @param idleHeatPerTick baseline heat while RUNNING or SHUTTING_DOWN
 * @param decayHeatPermille per-mille of the pre-scram ceiling banked as decay heat per tick
 * @param decayHeatDeclinePerTick linear decline of decay heat per tick after a scram
 * @param coolingRemovalPerTick heat removed per tick with coolant present and cooling intact
 * @param passiveRemovalPerTick heat removed per tick with no coolant or fully damaged cooling
 * @param coolantMax coolant units the loop holds
 * @param coolantRegenPerTick coolant reclaimed per tick
 * @param coolantBoilPerTickAboveWarning coolant lost per tick while heat is at or above warning
 * @param flushHeatRemoval extra heat removed by one coolant flush
 * @param flushCoolantCost coolant one flush consumes; a flush below this cost is refused
 * @param warningHeat first alarm threshold
 * @param criticalHeat auto-scram threshold, above warning
 * @param damageHeat component-damage threshold, above critical
 * @param autoScramEnabled whether reaching critical heat scrams automatically
 * @param restartTicks ticks a restart sequence takes
 * @param autoHeadroomWatts watts kept above utilized load when the target is AUTO
 * @param healthDamagePerDamagingTick component health lost per tick at or above damage heat
 */
public record ReactorProfile(
        int rampUpWattsPerTick,
        int rampDownWattsPerTick,
        int heatPerHundredWatts,
        int idleHeatPerTick,
        int decayHeatPermille,
        int decayHeatDeclinePerTick,
        int coolingRemovalPerTick,
        int passiveRemovalPerTick,
        int coolantMax,
        int coolantRegenPerTick,
        int coolantBoilPerTickAboveWarning,
        int flushHeatRemoval,
        int flushCoolantCost,
        int warningHeat,
        int criticalHeat,
        int damageHeat,
        boolean autoScramEnabled,
        int restartTicks,
        int autoHeadroomWatts,
        int healthDamagePerDamagingTick) {

    /**
     * The output this profile's cooling sheds continuously with coolant present and cooling intact: the most a core
     * can run at without gaining heat (ADR-0174). A supercapital or strategic core's crew caps it here.
     *
     * @return watts, never negative
     */
    public int coolableWatts() {
        if (heatPerHundredWatts <= 0) {
            return Integer.MAX_VALUE;
        }
        long sheddable = Math.max(0L, (long) coolingRemovalPerTick - idleHeatPerTick);
        return (int) Math.min(Integer.MAX_VALUE, sheddable * 100L / heatPerHundredWatts);
    }

    public ReactorProfile {
        requireNonNegative(rampUpWattsPerTick, "rampUpWattsPerTick");
        requireNonNegative(rampDownWattsPerTick, "rampDownWattsPerTick");
        requireNonNegative(heatPerHundredWatts, "heatPerHundredWatts");
        requireNonNegative(idleHeatPerTick, "idleHeatPerTick");
        requirePermille(decayHeatPermille, "decayHeatPermille");
        requireNonNegative(decayHeatDeclinePerTick, "decayHeatDeclinePerTick");
        requireNonNegative(coolingRemovalPerTick, "coolingRemovalPerTick");
        requireNonNegative(passiveRemovalPerTick, "passiveRemovalPerTick");
        requireNonNegative(coolantMax, "coolantMax");
        requireNonNegative(coolantRegenPerTick, "coolantRegenPerTick");
        requireNonNegative(coolantBoilPerTickAboveWarning, "coolantBoilPerTickAboveWarning");
        requireNonNegative(flushHeatRemoval, "flushHeatRemoval");
        requireNonNegative(flushCoolantCost, "flushCoolantCost");
        requireNonNegative(warningHeat, "warningHeat");
        requireNonNegative(restartTicks, "restartTicks");
        requireNonNegative(autoHeadroomWatts, "autoHeadroomWatts");
        requireNonNegative(healthDamagePerDamagingTick, "healthDamagePerDamagingTick");
        if (criticalHeat <= warningHeat || damageHeat <= criticalHeat) {
            throw new IllegalArgumentException(
                    "thresholds must order warning < critical < damage, got "
                            + warningHeat + ", " + criticalHeat + ", " + damageHeat);
        }
    }

    private static void requireNonNegative(int value, String name) {
        if (value < 0) {
            throw new IllegalArgumentException(name + " must not be negative, got " + value);
        }
    }

    private static void requirePermille(int value, String name) {
        if (value < 0 || value > 1000) {
            throw new IllegalArgumentException(name + " must be in [0, 1000], got " + value);
        }
    }
}
