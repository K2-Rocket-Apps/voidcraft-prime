package dev.voidcraft.model.drone;

import dev.voidcraft.model.component.ComponentGrade;
import java.util.Objects;

/**
 * The fixed tuning of one drone class, spec sections 6, 10 and 11 (ADR-0178).
 *
 * <p>Durations are server ticks at 20 per second. The battery is kept in integer charge units so that flight and
 * charging are exact: a full battery holds {@code batteryTicks * rechargeTicks} units, flight spends
 * {@code rechargeTicks} a tick and docked charging restores {@code batteryTicks} a tick, so a full battery lasts
 * exactly {@code batteryTicks} of flight and an empty one fills in exactly {@code rechargeTicks} of powered charging.
 *
 * @param grade the class, which is also the highest equipment grade it may repair
 * @param maxHealth hull points
 * @param holdCapacity the most material items it carries
 * @param batteryTicks flight time on a full battery
 * @param rechargeTicks powered docked time from empty to full
 * @param cruiseBlocksPerSecond ship-local cruise speed
 * @param chargingWatts the bay's draw while it charges this class
 * @param fabricationTicks the bay fabricator's time for one drone of this class
 */
public record DroneClass(
        ComponentGrade grade,
        int maxHealth,
        int holdCapacity,
        int batteryTicks,
        int rechargeTicks,
        int cruiseBlocksPerSecond,
        int chargingWatts,
        int fabricationTicks) {

    /** Server ticks per second. */
    public static final int TICKS_PER_SECOND = 20;

    private static final DroneClass LIGHT = new DroneClass(ComponentGrade.LIGHT, 60, 12,
            180 * TICKS_PER_SECOND, 45 * TICKS_PER_SECOND, 6, 6, 60 * TICKS_PER_SECOND);
    private static final DroneClass STANDARD = new DroneClass(ComponentGrade.STANDARD, 100, 24,
            240 * TICKS_PER_SECOND, 60 * TICKS_PER_SECOND, 5, 10, 120 * TICKS_PER_SECOND);
    private static final DroneClass CAPITAL = new DroneClass(ComponentGrade.CAPITAL, 250, 48,
            300 * TICKS_PER_SECOND, 90 * TICKS_PER_SECOND, 4, 20, 240 * TICKS_PER_SECOND);

    public DroneClass {
        Objects.requireNonNull(grade, "grade");
        if (maxHealth < 1 || holdCapacity < 1 || batteryTicks < 1 || rechargeTicks < 1
                || cruiseBlocksPerSecond < 1 || chargingWatts < 1 || fabricationTicks < 1) {
            throw new IllegalArgumentException("drone class tuning must be positive");
        }
    }

    /**
     * @param grade a class
     * @return its spec tuning
     */
    public static DroneClass of(ComponentGrade grade) {
        return switch (Objects.requireNonNull(grade, "grade")) {
            case LIGHT -> LIGHT;
            case STANDARD -> STANDARD;
            case CAPITAL -> CAPITAL;
            case SUPERCAPITAL, STRATEGIC -> throw DroneGrades.refuse(grade);
        };
    }

    /** Time to accelerate to cruise from rest, also used for anticipation and settling. */
    public int rampTicks() {
        return switch (grade) {
            case LIGHT -> 3;
            case STANDARD -> 6;
            case CAPITAL -> 10;
            case SUPERCAPITAL, STRATEGIC -> throw DroneGrades.refuse(grade);
        };
    }

    /** @return charge units in a full battery */
    public long batteryCapacity() {
        return (long) batteryTicks * rechargeTicks;
    }

    /** @return charge units one tick of flight spends */
    public long flightDrainPerTick() {
        return rechargeTicks;
    }

    /** @return charge units one tick of powered docked charging restores */
    public long chargePerTick() {
        return batteryTicks;
    }

    /**
     * @param damaged whether it limps home at half speed (spec section 11)
     * @return ship-local blocks it moves in one tick
     */
    public double blocksPerTick(boolean damaged) {
        double cruise = (double) cruiseBlocksPerSecond / TICKS_PER_SECOND;
        return damaged ? cruise / 2.0 : cruise;
    }
}
