package dev.voidcraft.domain.atmosphere;

/**
 * Server policy and hard budgets for the airlock cycle.
 *
 * <p>The pressure-interlock threshold is deliberately <em>not</em> here. It is a property of a
 * door, not of an airlock — every door on the ship is interlocked, and a lock that equalised to
 * one number while the door refused on another would be a lock that never opens. It lives on
 * {@link DecompressionTuning#pressureInterlockThresholdPascals()}, which is the record the door
 * system already enforces from, and {@code AirlockSystem} is handed that same record so the two
 * cannot drift.
 *
 * @param evacuatedPressurePascals the pressure a lock is pumped down to before its exterior door
 *     is asked to open; must be at or below the interlock threshold, or no cycle would ever finish
 * @param pumpMolesPerTick the most gas one controller's pump moves in one tick, in moles
 * @param minimumInteriorPressurePascals the pressure the adjoining compartment may not be pulled
 *     below to pressurise a lock; a ship that has already lost most of its air does not get to
 *     spend the rest letting one person in
 * @param pumpWatts the pump's rated draw while it is moving gas
 * @param unlockedHoldTicks how long a cycle holds its door open before resealing
 * @param maximumAirlocksPerShip the most controllers one ship advances in one tick
 * @param maximumDoorCellsPerAperture the widest aperture a cycle will drive; anything wider is a
 *     hangar door, which this issue's non-goals put out of scope, and is reported as such
 */
public record AirlockTuning(
        double evacuatedPressurePascals,
        double pumpMolesPerTick,
        double minimumInteriorPressurePascals,
        int pumpWatts,
        int unlockedHoldTicks,
        int maximumAirlocksPerShip,
        int maximumDoorCellsPerAperture) {

    public AirlockTuning {
        requireFinitePositive(evacuatedPressurePascals, "evacuated pressure");
        requireFinitePositive(pumpMolesPerTick, "pump rate");
        requireFiniteNonNegative(minimumInteriorPressurePascals, "interior reserve");
        requirePositive(pumpWatts, "pump watts");
        requirePositive(unlockedHoldTicks, "unlocked hold");
        requirePositive(maximumAirlocksPerShip, "airlock budget");
        requirePositive(maximumDoorCellsPerAperture, "aperture budget");
    }

    /**
     * The production tuning.
     *
     * <p>A two-cell lock at sea level holds about 83 moles, so 2 mol·tick⁻¹ evacuates it in a
     * little under two seconds and a full cycle — pump, unlock, hold, reseal — lands inside the
     * "a few seconds" the issue's performance note budgets for. The pump draws twice a
     * life-support unit's 24 W because it is doing the same job against a gradient.
     *
     * @return the defaults
     */
    public static AirlockTuning defaults() {
        return new AirlockTuning(500.0, 2.0, 50_000.0, 48, 100, 16, 16);
    }

    /**
     * Whether this policy can ever finish a cycle against a given interlock rating.
     *
     * <p>Checked at the composition root rather than in the constructor, because the rating lives
     * on the other record and a tuning is a value that must be constructible on its own.
     *
     * @param interlockThresholdPascals the door rating the cycle equalises to
     * @return true when an evacuated lock is inside the rating
     */
    public boolean reachesInterlock(double interlockThresholdPascals) {
        return evacuatedPressurePascals <= interlockThresholdPascals;
    }

    private static void requireFinitePositive(double value, String name) {
        if (!Double.isFinite(value) || value <= 0.0) {
            throw new IllegalArgumentException(name + " must be finite and positive, got " + value);
        }
    }

    private static void requireFiniteNonNegative(double value, String name) {
        if (!Double.isFinite(value) || value < 0.0) {
            throw new IllegalArgumentException(
                    name + " must be finite and not negative, got " + value);
        }
    }

    private static void requirePositive(int value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive, got " + value);
        }
    }
}
