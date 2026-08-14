package dev.voidcraft.domain.component;

/** Numeric bounds applied by {@link BoundedCausalJournal}. */
public record CausalJournalLimits(
        int detailPerShip,
        int aggregatePerShip,
        int globalDetail,
        int globalAggregate,
        int perTickAppend) {

    public CausalJournalLimits {
        if (detailPerShip < 1 || aggregatePerShip < 2 || globalDetail < 1
                || globalAggregate < 2 || perTickAppend < 1) {
            throw new IllegalArgumentException("causal journal limits must be positive; aggregate limits need 2+");
        }
        if (globalDetail < detailPerShip || globalAggregate < aggregatePerShip) {
            throw new IllegalArgumentException("global causal limits must hold at least one ship's limits");
        }
    }

    /** ADR-0003's S-tier bounds. */
    public static CausalJournalLimits patrol() {
        return new CausalJournalLimits(256, 128, 768, 384, 128);
    }
}
