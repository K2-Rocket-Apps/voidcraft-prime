package dev.voidcraft.bootstrap.drone;

import dev.voidcraft.domain.atmosphere.AirlockTuning;

/** Signed moles moved from the sealed chamber to the cabin by one powered pump stroke. */
final class DroneBayPump {
    private DroneBayPump() {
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
