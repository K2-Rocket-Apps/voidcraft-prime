package dev.voidcraft.domain.content;

import dev.voidcraft.model.content.ContentLimits;

/**
 * Limits for a test that sets only the slice 1 fields: the five activation caps come from
 * {@link ContentLimits#standard()}, so the defaults are written in one place.
 */
public final class TestLimits {

    private TestLimits() {
    }

    /**
     * @param maxTypes the most content types a catalog holds
     * @param maxRegions the most regions
     * @param maxDistributions the most distributions
     * @param maxCurated the most curated objects
     * @param maxAddressableObjects the most objects all distributions together may be expected to place
     * @param projectedPerObserver the most objects one observer is told about
     * @param plannedCellCache how many planned cells are kept
     * @param cellsPerQuery the most cells one interest query visits
     * @return those limits with every other cap at its default
     */
    public static ContentLimits of(int maxTypes, int maxRegions, int maxDistributions, int maxCurated,
            long maxAddressableObjects, int projectedPerObserver, int plannedCellCache, int cellsPerQuery) {
        ContentLimits base = ContentLimits.standard();
        return new ContentLimits(maxTypes, maxRegions, maxDistributions, maxCurated, maxAddressableObjects,
                projectedPerObserver, plannedCellCache, cellsPerQuery, base.maxActiveObjects(),
                base.realizationBlocksPerTick(), base.activationRangeMetres(), base.ticketedChunks(),
                base.durableStateRecords(), base.maxVessels(), base.nakedEyeRangeMetres());
    }
}
