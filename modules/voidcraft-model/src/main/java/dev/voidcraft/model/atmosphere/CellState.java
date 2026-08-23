package dev.voidcraft.model.atmosphere;

import java.util.Objects;

/**
 * One cell's atmosphere classification plus its bulkhead grading.
 *
 * <p>The bulkhead flag deliberately has no topological effect: a bulkhead seals exactly like the
 * plating beside it. It is carried so Issue #29's bulkhead controllers and blast policy can find
 * their cells without a second per-cell store, and a test pins the no-effect rule.
 *
 * @param substance the connectivity class
 * @param bulkhead whether the cell is bulkhead grade; only solids and doors may be
 */
public record CellState(CellSubstance substance, boolean bulkhead) {

    /** Open space. */
    public static final CellState AIR = new CellState(CellSubstance.AIR, false);

    /** Ordinary sealed structure. */
    public static final CellState SOLID = new CellState(CellSubstance.SOLID, false);

    /** Bulkhead-grade sealed structure. */
    public static final CellState BULKHEAD = new CellState(CellSubstance.SOLID, true);

    /** An open door. */
    public static final CellState DOOR_OPEN = new CellState(CellSubstance.DOOR_OPEN, false);

    /** A closed door. */
    public static final CellState DOOR_CLOSED = new CellState(CellSubstance.DOOR_CLOSED, false);

    /** A permanently conducting vent. */
    public static final CellState VENT = new CellState(CellSubstance.VENT, false);

    /** A damage-minted breach opening. */
    public static final CellState BREACH = new CellState(CellSubstance.BREACH, false);

    public CellState {
        Objects.requireNonNull(substance, "substance");
        if (bulkhead) {
            switch (substance) {
                case SOLID, DOOR_OPEN, DOOR_CLOSED -> {
                }
                case AIR, VENT, BREACH -> throw new IllegalArgumentException(
                        substance + " cells cannot be bulkhead grade");
            }
        }
    }

    /** Whether this cell is a compartment member. */
    public boolean member() {
        return substance.member();
    }

    /** Whether this cell mediates an identified connection. */
    public boolean connector() {
        return substance.connector();
    }
}
