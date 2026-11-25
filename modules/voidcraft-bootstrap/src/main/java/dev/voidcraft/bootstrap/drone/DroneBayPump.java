package dev.voidcraft.bootstrap.drone;

import dev.voidcraft.domain.atmosphere.AirlockTuning;
import java.util.OptionalInt;

/** Signed moles moved from the sealed chamber to the cabin by one powered pump stroke. */
final class DroneBayPump {
    private DroneBayPump() {
    }

    /** Read-only return forecast: shafts refill after entry; small parked chambers must face the exterior again. */
    static OptionalInt recoveryTicks(double chamberPressure, int chamberVolume, double cabinPressure, int cabinVolume,
            double exteriorPressure, boolean shaft, AirlockTuning tuning, double molarPressure, double threshold) {
        if (chamberVolume <= 0 || cabinVolume <= 0 || !Double.isFinite(chamberPressure) || chamberPressure < 0
                || !Double.isFinite(cabinPressure) || cabinPressure < 0
                || !Double.isFinite(exteriorPressure) || exteriorPressure < 0
                || !Double.isFinite(molarPressure) || molarPressure <= 0
                || !Double.isFinite(threshold) || threshold < 0) {
            return OptionalInt.empty();
        }
        // Outbound equalisation conserves chamber gas in the cabin. Price that possible pressure change too;
        // testing only the current cabin reserve would reject feasible cycles that recover gas on launch.
        double afterOuter = Math.max(0, cabinPressure + (chamberPressure - exteriorPressure)
                * ((double) chamberVolume / cabinVolume));
        double gap = Math.max(Math.abs(cabinPressure - exteriorPressure), Math.abs(afterOuter - exteriorPressure));
        if (!shaft) {
            // EMPTY/PARK restores a small bay from the cabin while its drone is away.
            gap = Math.max(gap, Math.abs(chamberPressure - exteriorPressure));
        }
        if (gap <= threshold) {
            return OptionalInt.of(0);
        }
        // This prices powered work, not permission: the real pump still enforces its live cabin reserve.
        // Holding the larger cabin/exterior gap fixed is conservative while the two pressures converge.
        double ticks = Math.ceil(Math.max(0, gap - threshold) / molarPressure
                * chamberVolume / tuning.pumpMolesPerTick());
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
