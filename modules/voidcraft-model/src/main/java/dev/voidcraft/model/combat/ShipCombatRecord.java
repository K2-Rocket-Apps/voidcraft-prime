package dev.voidcraft.model.combat;

import dev.voidcraft.model.ship.ShipKey;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

/**
 * One ship's combat status as the server holds and persists it (Issue #312).
 *
 * <p>Besides the status and its cause, it keeps what the rules latch: which capabilities she has
 * ever fielded, how many generators she has ever had at once, and the most blocks her hull has held.
 * None of those can be re-derived from a ship that has since lost them, which is why they are saved.
 *
 * @param ship the ship
 * @param status her status; always {@code cause.status()}
 * @param since the tick she entered it
 * @param cause why
 * @param fielded the capabilities she has had available at least once
 * @param generatorsFielded the most generators she has carried at once
 * @param peakBlocks the most blocks her hull has held, {@code -1} when never counted
 */
public record ShipCombatRecord(
        ShipKey ship,
        ShipCombatStatus status,
        long since,
        CombatStatusCause cause,
        Set<CombatCapability> fielded,
        int generatorsFielded,
        int peakBlocks) {

    public ShipCombatRecord {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(cause, "cause");
        Objects.requireNonNull(fielded, "fielded");
        fielded = fielded.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(fielded));
        if (status != cause.status()) {
            throw new IllegalArgumentException("a status must be its cause's: " + status + " vs " + cause.status());
        }
        if (generatorsFielded < 0 || peakBlocks < -1) {
            throw new IllegalArgumentException("latched counts are inconsistent");
        }
        if (!fielded.containsAll(cause.lost())) {
            throw new IllegalArgumentException("only a fielded capability can be lost");
        }
    }

    /**
     * A ship first seen: operational, nothing fielded, nothing counted.
     *
     * @param ship the ship
     * @param tick when
     * @return her record
     */
    public static ShipCombatRecord fresh(ShipKey ship, long tick) {
        return new ShipCombatRecord(ship, ShipCombatStatus.OPERATIONAL, tick, CombatStatusCause.NONE, Set.of(), 0, -1);
    }
}
