package dev.voidcraft.model.personal;

/**
 * What one shot of one setting costs and carries (ADR-0149).
 *
 * <p>{@code energyEu} is the same energy unit a ship mount's shot carries (1 EU = 1 watt-tick served into a
 * capacitor, {@code WeaponPowerHeatMath.chargeTick}), so a handheld shot meets materials, shields and hull fields on
 * exactly the scale a phaser array does, just far smaller.
 *
 * @param energyEu energy the shot carries, the capacitor energy it costs
 * @param cycleTicks ticks before the next shot (for a sustained setting: between pulses)
 * @param heatPerShot heat one shot or pulse adds
 * @param rangeMetres how far the shot reaches
 */
public record PersonalShotProfile(int energyEu, int cycleTicks, int heatPerShot, double rangeMetres) {

    /** The most energy one handheld shot may carry: far below the lightest ship mount's 120. */
    public static final int MAX_ENERGY_EU = 64;

    /** The furthest any handheld shot may reach, in metres. */
    public static final double MAX_RANGE_METRES = 128.0;

    public PersonalShotProfile {
        if (energyEu < 1 || energyEu > MAX_ENERGY_EU) {
            throw new IllegalArgumentException("energyEu must be 1.." + MAX_ENERGY_EU + ", got " + energyEu);
        }
        if (cycleTicks < 1) {
            throw new IllegalArgumentException("cycleTicks must be positive, got " + cycleTicks);
        }
        if (heatPerShot < 0) {
            throw new IllegalArgumentException("heatPerShot must not be negative, got " + heatPerShot);
        }
        if (!(rangeMetres > 0.0) || rangeMetres > MAX_RANGE_METRES) {
            throw new IllegalArgumentException("rangeMetres must be in (0, " + MAX_RANGE_METRES + "]");
        }
    }
}
