package dev.voidcraft.domain.drone;

/**
 * Timings and budgets of the drone system. Class tuning (health, hold, battery, speed, watts) is
 * {@link dev.voidcraft.model.drone.DroneClass}; these are the state machine's own.
 *
 * @param powerUpTicks POWERING_UP
 * @param preflightTicks PREFLIGHT, at least; a door still cycling holds it longer
 * @param scanTicks SCANNING on station
 * @param retractTicks RETRACT_TOOLS
 * @param clampTicks CLAMPED before the drone counts as docked
 * @param holdingTicks how long a drone hovers on station for a next order before it goes home
 * @param cargoItemsPerTick the most items one ship's cargo moves into her locker per tick
 * @param evaluateIntervalTicks the scheduler's re-check when nothing changed (threat evidence ages)
 * @param unreachableCooldownTicks how long a task no drone could reach is skipped by auto dispatch
 * @param materialCooldownTicks how long a task the locker cannot stock is skipped while cargo resupplies
 * @param maxLoadoutTasks the most tasks one launch loads materials for
 * @param blastDamagePerCell hull points a drone loses for each damaged cell within {@code blastRadius}
 * @param blastRadius blocks
 * @param workRange blocks from the task cell's centre a drone works from
 * @param maxReturnAttempts failed plans home before a drone is declared adrift
 */
public record RepairDroneTuning(
        int powerUpTicks,
        int preflightTicks,
        int scanTicks,
        int retractTicks,
        int clampTicks,
        int holdingTicks,
        int cargoItemsPerTick,
        int evaluateIntervalTicks,
        int unreachableCooldownTicks,
        int materialCooldownTicks,
        int maxLoadoutTasks,
        int blastDamagePerCell,
        double blastRadius,
        double workRange,
        int maxReturnAttempts) {

    public RepairDroneTuning {
        if (powerUpTicks < 1 || preflightTicks < 1 || scanTicks < 1 || retractTicks < 1 || clampTicks < 1
                || holdingTicks < 1 || cargoItemsPerTick < 1 || cargoItemsPerTick > 64 || evaluateIntervalTicks < 1
                || unreachableCooldownTicks < 1 || materialCooldownTicks < 1 || maxLoadoutTasks < 1
                || blastDamagePerCell < 0 || !(blastRadius >= 0) || !(workRange > 0) || maxReturnAttempts < 1) {
            throw new IllegalArgumentException("drone tuning out of range");
        }
    }

    /** @return the shipped defaults */
    public static RepairDroneTuning defaults() {
        return new RepairDroneTuning(20, 40, 20, 10, 10, 40, 16, 20, 200, 40, 8, 20, 1.5, 2.5, 100);
    }
}
