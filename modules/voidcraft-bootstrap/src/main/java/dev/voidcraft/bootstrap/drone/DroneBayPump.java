package dev.voidcraft.bootstrap.drone;

import dev.voidcraft.domain.atmosphere.AirlockTuning;
import dev.voidcraft.model.drone.DroneFleetSnapshot;
import java.util.List;
import java.util.OptionalInt;

/** Signed moles moved from the sealed chamber to the cabin by one powered pump stroke. */
final class DroneBayPump {
    private DroneBayPump() {
    }

    /** Read-only return forecast: shafts refill after entry; small parked chambers must face the exterior again. */
    static OptionalInt recoveryTicks(double chamberPressure, int chamberVolume, double cabinPressure, int cabinVolume,
            double exteriorPressure, boolean shaft, AirlockTuning tuning, double molarPressure, double threshold) {
        return recoveryTicks(chamberPressure, chamberVolume, cabinPressure, cabinVolume,
                exteriorPressure, shaft, tuning, molarPressure, threshold, List.of());
    }

    /** A distinct, measured chamber that may exchange gas with this same cabin. */
    record Chamber(double pressurePascals, int volumeCells) { }

    /** Other fitted chambers are deduplicated by the authoritative topology before reaching this bounded math. */
    static OptionalInt recoveryTicks(double chamberPressure, int chamberVolume, double cabinPressure, int cabinVolume,
            double exteriorPressure, boolean shaft, AirlockTuning tuning, double molarPressure, double threshold,
            List<Chamber> peers) {
        if (chamberVolume <= 0 || cabinVolume <= 0 || !Double.isFinite(chamberPressure) || chamberPressure < 0
                || !Double.isFinite(cabinPressure) || cabinPressure < 0
                || !Double.isFinite(exteriorPressure) || exteriorPressure < 0
                || !Double.isFinite(molarPressure) || molarPressure <= 0
                || !Double.isFinite(threshold) || threshold < 0 || tuning == null
                || !Double.isFinite(tuning.pumpMolesPerTick()) || tuning.pumpMolesPerTick() <= 0
                || peers == null || peers.size() >= DroneFleetSnapshot.MAX_BAYS) {
            return OptionalInt.empty();
        }
        // Each shaft can return its gas to this cabin, or draw gas while facing a denser exterior. Different
        // transfer orders can reach either extreme before the opposite transfers occur, so never net them.
        double high = cabinPressure;
        double low = cabinPressure;
        for (int index = -1; index < peers.size(); index++) {
            Chamber chamber = index < 0 ? new Chamber(chamberPressure, chamberVolume) : peers.get(index);
            if (chamber == null || chamber.volumeCells() <= 0
                    || !Double.isFinite(chamber.pressurePascals()) || chamber.pressurePascals() < 0) {
                return OptionalInt.empty();
            }
            double change = (chamber.pressurePascals() - exteriorPressure)
                    * ((double) chamber.volumeCells() / cabinVolume);
            high += Math.max(0, change);
            low += Math.min(0, change);
        }
        double gap = Math.max(Math.abs(high - exteriorPressure),
                Math.abs(Math.max(0, low) - exteriorPressure));
        if (!shaft) {
            // EMPTY/PARK restores a small bay from the cabin while its drone is away.
            gap = Math.max(gap, Math.abs(chamberPressure - exteriorPressure));
        }
        if (gap <= threshold) {
            return OptionalInt.of(0);
        }
        // This prices powered work, not permission: the real pump still enforces its live cabin reserve.
        // Holding the larger cabin/exterior gap fixed is conservative while the two pressures converge.
        double ticks = Math.max(1, Math.ceil((gap - threshold) / molarPressure
                * chamberVolume / tuning.pumpMolesPerTick()));
        return OptionalInt.of((int) Math.min(Integer.MAX_VALUE, ticks));
    }

    static double towardCabin(double chamberPressure, int chamberVolume, double cabinPressure, int cabinVolume,
            double targetPressure, boolean matchCabin, boolean parked, AirlockTuning tuning, double molarPressure) {
        double gap = chamberPressure - targetPressure;
        if (parked && Math.abs(gap) <= 500) {
            return 0;
        }
        // The two pressures converge as gas moves between them. Outside pressure is a fixed target.
        double volume = matchCabin ? 1 / (1.0 / chamberVolume + 1.0 / cabinVolume) : chamberVolume;
        double moles = Math.min(tuning.pumpMolesPerTick(), Math.abs(gap) * volume / molarPressure);
        if (gap >= 0) {
            return moles;
        }
        double spare = Math.max(0, cabinPressure - tuning.minimumInteriorPressurePascals())
                * cabinVolume / molarPressure;
        return -Math.min(moles, spare);
    }
}
