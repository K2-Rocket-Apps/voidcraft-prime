package dev.voidcraft.model.transporter;

import dev.voidcraft.model.power.ThermalAlarmLevel;
import java.util.Objects;

/**
 * What a transport costs in energy and heat (plan section 13), in the convention every other family uses
 * ({@code TractorPowerHeatMath}): demand is declared from the command in P3, the core charges only from what P5
 * served, and heat follows the energy actually consumed.
 *
 * <p>{@code E = base + n × passenger + range × min(1, d / R) + 25% of that per interference step}.
 */
public final class TransporterPowerHeatMath {

    /** The heat level, as a share of capacity, that warns. */
    public static final double WARNING_SHARE = 0.60;
    /** The heat level that trips: no new operation until under the warning. */
    public static final double TRIP_SHARE = 0.85;

    private TransporterPowerHeatMath() {
    }

    /**
     * The energy one operation needs before ENERGIZE may be offered.
     *
     * @param tuning the core class
     * @param passengers passengers in the operation, at least one
     * @param distanceMetres source-to-destination distance, non-negative
     * @param interferenceSteps 0 for none, up to 3 for severe
     * @return the energy, in watt-ticks
     */
    public static long operationEnergy(TransporterTuning tuning, int passengers, double distanceMetres,
            int interferenceSteps) {
        Objects.requireNonNull(tuning, "tuning");
        if (passengers < 1) {
            throw new IllegalArgumentException("an operation moves at least one passenger, got " + passengers);
        }
        if (!(distanceMetres >= 0) || !Double.isFinite(distanceMetres)) {
            throw new IllegalArgumentException("distance must be finite and non-negative, got " + distanceMetres);
        }
        if (interferenceSteps < 0 || interferenceSteps > 3) {
            throw new IllegalArgumentException("interference steps are 0 to 3, got " + interferenceSteps);
        }
        double reach = Math.min(1.0, distanceMetres / tuning.rangeMetres());
        double energy = tuning.baseEnergy() + (double) passengers * tuning.passengerEnergy()
                + tuning.rangeEnergy() * reach;
        return (long) Math.ceil(energy * (1.0 + 0.25 * interferenceSteps));
    }

    /**
     * The demand a core declares this tick.
     *
     * @param tuning the core class
     * @param state what the installation is doing
     * @return the watts to reserve
     */
    public static int demandWatts(TransporterTuning tuning, DemandState state) {
        Objects.requireNonNull(tuning, "tuning");
        return switch (Objects.requireNonNull(state, "state")) {
            case OFFLINE -> 0;
            case IDLE, SEQUENCE -> tuning.idleWatts();
            case TARGETING -> tuning.targetingWatts();
            case PRE_CHARGING -> tuning.chargingWatts();
        };
    }

    /**
     * Ticks of pre-charge at full served demand before ENERGIZE can be offered.
     *
     * @param tuning the core class
     * @param energy the operation's energy, watt-ticks
     * @return whole ticks, rounded up
     */
    public static int preChargeTicks(TransporterTuning tuning, long energy) {
        Objects.requireNonNull(tuning, "tuning");
        if (energy < 0) {
            throw new IllegalArgumentException("energy must be non-negative, got " + energy);
        }
        return (int) ((energy + tuning.chargingWatts() - 1) / tuning.chargingWatts());
    }

    /**
     * Heat added by consuming energy (a completed operation, or an aborted charge's spent capacitor).
     *
     * @param tuning the core class
     * @param consumedEnergy watt-ticks consumed
     * @return heat units, rounded up
     */
    public static int heatFor(TransporterTuning tuning, long consumedEnergy) {
        Objects.requireNonNull(tuning, "tuning");
        if (consumedEnergy < 0) {
            throw new IllegalArgumentException("consumed energy must be non-negative, got " + consumedEnergy);
        }
        return (int) Math.ceil(consumedEnergy * tuning.heatPerKiloWattTick() / 1_000.0);
    }

    /**
     * One tick of cooling.
     *
     * @param tuning the core class
     * @param heat current heat units
     * @return heat after this tick, never below zero
     */
    public static int cool(TransporterTuning tuning, int heat) {
        Objects.requireNonNull(tuning, "tuning");
        return Math.max(0, heat - tuning.coolingPerTick());
    }

    /**
     * Whether the installation is tripped: it trips at {@link #TRIP_SHARE} and stays tripped, refusing every new
     * operation, until it has cooled back under {@link #WARNING_SHARE} (the {@code TractorPowerHeatMath} latch).
     *
     * @param tuning the core class
     * @param heat current heat units
     * @param wasTripped whether it was tripped last tick
     * @return whether it is tripped now
     */
    public static boolean tripped(TransporterTuning tuning, int heat, boolean wasTripped) {
        Objects.requireNonNull(tuning, "tuning");
        return heat >= tuning.heatCapacity() * TRIP_SHARE || wasTripped && warning(tuning, heat);
    }

    /**
     * The alarm the installation's heat reads as.
     *
     * @param tuning the core class
     * @param heat current heat units
     * @param tripped whether it is tripped
     * @return {@code DAMAGING} past capacity, {@code CRITICAL} while tripped, {@code WARNING} past the warning,
     *     {@code NOMINAL} otherwise
     */
    public static ThermalAlarmLevel alarmOf(TransporterTuning tuning, int heat, boolean tripped) {
        if (damaging(tuning, heat)) {
            return ThermalAlarmLevel.DAMAGING;
        }
        if (tripped) {
            return ThermalAlarmLevel.CRITICAL;
        }
        return warning(tuning, heat) ? ThermalAlarmLevel.WARNING : ThermalAlarmLevel.NOMINAL;
    }

    /**
     * @param tuning the core class
     * @param heat current heat units
     * @return true at or above the warning level
     */
    public static boolean warning(TransporterTuning tuning, int heat) {
        return heat >= tuning.heatCapacity() * WARNING_SHARE;
    }

    /**
     * @param tuning the core class
     * @param heat current heat units
     * @return true above capacity, where the core loses health
     */
    public static boolean damaging(TransporterTuning tuning, int heat) {
        return heat > tuning.heatCapacity();
    }

    /** What a core is doing, for its demand. */
    public enum DemandState {
        /** Destroyed, unpowered by choice (STANDBY), or unbound. */
        OFFLINE,
        /** Powered and waiting. */
        IDLE,
        /** A target is selected or a lock is being acquired. */
        TARGETING,
        /** Locked and filling the capacitor. */
        PRE_CHARGING,
        /** Ticks 0 to 31: the transport's energy comes from the full capacitor; the core needs its idle watts. */
        SEQUENCE
    }
}
