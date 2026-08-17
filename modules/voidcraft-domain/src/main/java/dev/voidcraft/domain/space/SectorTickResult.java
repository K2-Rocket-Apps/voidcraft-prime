package dev.voidcraft.domain.space;

import dev.voidcraft.model.space.SectorIndex;
import java.util.List;
import java.util.Objects;

/**
 * What one pass of {@link SectorActivity#tick} changed and observed.
 *
 * <p>{@code overCapacity} is the interesting field. A ship that drifts across a sector boundary is
 * reporting a fact, not making a request, so {@link SectorActivity#placeShip} accepts it even when
 * the destination is already at its configured hull count. What must never happen is for that to
 * be invisible: the sector is named here every tick it stays over, so an operator and the
 * inspector both see it instead of the server quietly carrying an unbudgeted load.
 *
 * <p>{@code overSectorBudget} is the same idea one level up. The server-wide active-sector cap is
 * enforced at {@link SectorActivity#reserve}, the only call that is a request; drift can still
 * push the count past it, and that count is the one that maps to chunk tickets. It is reported
 * here every tick it is exceeded.
 *
 * @param activated sectors that became active this tick
 * @param deactivated sectors that went dormant this tick
 * @param activeSectors how many sectors are active after this pass
 * @param overCapacity active sectors holding more hulls than the policy budgets for
 * @param overSectorBudget whether more sectors are active than the policy budgets for
 */
public record SectorTickResult(
        List<SectorIndex> activated,
        List<SectorIndex> deactivated,
        int activeSectors,
        List<SectorIndex> overCapacity,
        boolean overSectorBudget) {

    public SectorTickResult {
        activated = List.copyOf(Objects.requireNonNull(activated, "activated"));
        deactivated = List.copyOf(Objects.requireNonNull(deactivated, "deactivated"));
        overCapacity = List.copyOf(Objects.requireNonNull(overCapacity, "overCapacity"));
        if (activeSectors < 0) {
            throw new IllegalArgumentException("activeSectors must not be negative");
        }
    }

    /** @return true when nothing changed and nothing is over budget */
    public boolean isQuiet() {
        return activated.isEmpty() && deactivated.isEmpty() && overCapacity.isEmpty()
                && !overSectorBudget;
    }
}
