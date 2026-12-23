package dev.voidcraft.model.environment;

import dev.voidcraft.model.damage.MaterialProfile;
import java.util.Objects;

/**
 * The arithmetic between the energy that reached a ship's plating and the strikes the damage pipeline resolves
 * (issue #1055). Nothing here damages anything: a strike is resolved by the pipeline against the real block's armour,
 * toughness and integrity, and through it the components in that cell.
 */
public final class EnvironmentStrikes {

    private EnvironmentStrikes() {
    }

    /**
     * The energy one strike on a hull cell carries: what one cell of plating received over one exposure window.
     *
     * @param residualPerCellSecond energy per cell per second after the shield and the polarization
     * @param tuning the exposure window
     * @return the energy, zero when nothing reached the plating
     */
    public static int hullStrikeEnergy(double residualPerCellSecond, EnvironmentTuning tuning) {
        Objects.requireNonNull(tuning, "tuning");
        if (!Double.isFinite(residualPerCellSecond) || residualPerCellSecond <= 0.0) {
            return 0;
        }
        return clampEnergy(residualPerCellSecond * tuning.exposureWindowSeconds());
    }

    /**
     * The energy one strike on equipment in an overheated room carries.
     *
     * @param roomCelsius the room's temperature
     * @param tuning the damage line and the energy per degree
     * @return the energy, zero at or below the damage line
     */
    public static int roomStrikeEnergy(double roomCelsius, EnvironmentTuning tuning) {
        Objects.requireNonNull(tuning, "tuning");
        if (!Double.isFinite(roomCelsius) || roomCelsius <= tuning.damageCelsius()) {
            return 0;
        }
        return clampEnergy((roomCelsius - tuning.damageCelsius()) * tuning.roomEnergyPerDegree());
    }

    /**
     * What one layer of a material stops of the ionizing flux: half for every {@code radiationHalvingCost} of its
     * destroy cost (armour plus toughness times integrity), so heavier plate stops more and a thin skin little.
     *
     * @param profile the material
     * @param tuning the halving cost
     * @return the stop, 0 to 1000
     */
    public static int layerStopPermille(MaterialProfile profile, EnvironmentTuning tuning) {
        Objects.requireNonNull(profile, "profile");
        Objects.requireNonNull(tuning, "tuning");
        double passed = Math.pow(0.5, profile.destroyCost() / tuning.radiationHalvingCost());
        return (int) Math.max(0L, Math.min(1_000L, Math.round((1.0 - passed) * 1_000.0)));
    }

    /**
     * What a stack of layers stops together: each stops its share of what the one before passed.
     *
     * @param passedPermille what the layers before it passed, 0 to 1000
     * @param layerStopPermille what this layer stops
     * @return what the stack passes now, 0 to 1000
     */
    public static int pass(int passedPermille, int layerStopPermille) {
        EnvironmentProtection.requirePermille(passedPermille, "passedPermille");
        EnvironmentProtection.requirePermille(layerStopPermille, "layerStopPermille");
        return (int) Math.round(passedPermille * (1_000 - layerStopPermille) / 1_000.0);
    }

    private static int clampEnergy(double energy) {
        return (int) Math.max(0L, Math.min(MaterialProfile.MAX_ENERGY, Math.round(energy)));
    }
}
