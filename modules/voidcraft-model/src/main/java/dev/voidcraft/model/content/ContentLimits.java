package dev.voidcraft.model.content;

import dev.voidcraft.model.celestial.LodPolicy;

/**
 * The operational caps on content (ADR-0109 D12): configurable, with safe defaults and hard
 * ceilings.
 *
 * <p>These are not architectural invariants. An operator may tune them within a ceiling, and slice 4
 * measures whether the defaults deserve to stay. What <i>is</i> invariant is that every one of them
 * exists: nothing about content is unbounded.
 *
 * @param maxTypes the most content types a catalog holds
 * @param maxRegions the most regions
 * @param maxDistributions the most distributions
 * @param maxCurated the most curated objects
 * @param maxAddressableObjects the most objects all distributions together may be expected to place
 * @param projectedPerObserver the most objects one observer is told about
 * @param plannedCellCache how many planned cells are kept; evicted cells are recomputed identically
 * @param cellsPerQuery the most cells one interest query visits
 * @param maxActiveObjects the most objects held active at once; ADR-0109 D6's global cap
 * @param realizationBlocksPerTick the most blocks the placer writes in one tick, all objects together
 * @param activationRangeMetres how near a player must be to an object's edge to activate it, for a type
 *     that names no range of its own
 * @param ticketedChunks the most chunks whose residency is renewed at once, all objects together
 * @param durableStateRecords the most object state records {@code space-objects.dat} holds; a new
 *     realization past it defers
 */
public record ContentLimits(
        int maxTypes,
        int maxRegions,
        int maxDistributions,
        int maxCurated,
        long maxAddressableObjects,
        int projectedPerObserver,
        int plannedCellCache,
        int cellsPerQuery,
        int maxActiveObjects,
        int realizationBlocksPerTick,
        int activationRangeMetres,
        int ticketedChunks,
        int durableStateRecords) {

    /** The hard ceiling on {@link #maxTypes}. */
    public static final int CEILING_TYPES = 1_024;

    /** The hard ceiling on {@link #maxRegions}. */
    public static final int CEILING_REGIONS = 4_096;

    /** The hard ceiling on {@link #maxDistributions}. */
    public static final int CEILING_DISTRIBUTIONS = 8_192;

    /** The hard ceiling on {@link #maxCurated}. */
    public static final int CEILING_CURATED = 16_384;

    /** The hard ceiling on {@link #maxAddressableObjects}. */
    public static final long CEILING_ADDRESSABLE_OBJECTS = 250_000L;

    /**
     * The hard ceiling on {@link #projectedPerObserver}: the most the standard {@link LodPolicy} lets one
     * observer be told, 64.
     *
     * <p>It was the wire's own cap of 256 until a review found that a setting above 64 changed nothing,
     * because the interest manager takes the lower of this and the policy's cap, and that 256 entries at
     * the longest keys are 38,672 bytes, over ADR-0003 D5's 16 KiB per tick. Raising it means raising
     * the policy first, and answering the per-tick limit.
     */
    public static final int CEILING_PROJECTED_PER_OBSERVER = LodPolicy.standard().maxProjectedBodies();

    /** The hard ceiling on {@link #plannedCellCache}. */
    public static final int CEILING_PLANNED_CELL_CACHE = 65_536;

    /** The hard ceiling on {@link #cellsPerQuery}. */
    public static final int CEILING_CELLS_PER_QUERY = 16_384;

    /** The hard ceiling on {@link #maxActiveObjects}. */
    public static final int CEILING_ACTIVE_OBJECTS = 64;

    /** The hard ceiling on {@link #realizationBlocksPerTick}. */
    public static final int CEILING_BLOCKS_PER_TICK = 4_096;

    /** The hard ceiling on {@link #activationRangeMetres}, and on a type's own range. */
    public static final int CEILING_ACTIVATION_RANGE_METRES = 512;

    /** The hard ceiling on {@link #ticketedChunks}. */
    public static final int CEILING_TICKETED_CHUNKS = 2_048;

    /** The hard ceiling on {@link #durableStateRecords}. */
    public static final int CEILING_DURABLE_STATE_RECORDS = 262_144;

    /**
     * The caps content had before slice 2, with the five that slice added at their defaults. Fourteen
     * call sites build limits from the first eight.
     *
     * @param maxTypes the most content types a catalog holds
     * @param maxRegions the most regions
     * @param maxDistributions the most distributions
     * @param maxCurated the most curated objects
     * @param maxAddressableObjects the most objects all distributions together may be expected to place
     * @param projectedPerObserver the most objects one observer is told about
     * @param plannedCellCache how many planned cells are kept
     * @param cellsPerQuery the most cells one interest query visits
     */
    public ContentLimits(int maxTypes, int maxRegions, int maxDistributions, int maxCurated,
            long maxAddressableObjects, int projectedPerObserver, int plannedCellCache, int cellsPerQuery) {
        this(maxTypes, maxRegions, maxDistributions, maxCurated, maxAddressableObjects, projectedPerObserver,
                plannedCellCache, cellsPerQuery, 32, 2_048, 192, 512, 65_536);
    }

    public ContentLimits {
        requireWithin("maxTypes", maxTypes, CEILING_TYPES);
        requireWithin("maxRegions", maxRegions, CEILING_REGIONS);
        requireWithin("maxDistributions", maxDistributions, CEILING_DISTRIBUTIONS);
        requireWithin("maxCurated", maxCurated, CEILING_CURATED);
        requireWithin("maxAddressableObjects", maxAddressableObjects, CEILING_ADDRESSABLE_OBJECTS);
        requireWithin("projectedPerObserver", projectedPerObserver, CEILING_PROJECTED_PER_OBSERVER);
        requireWithin("plannedCellCache", plannedCellCache, CEILING_PLANNED_CELL_CACHE);
        requireWithin("cellsPerQuery", cellsPerQuery, CEILING_CELLS_PER_QUERY);
        requireWithin("maxActiveObjects", maxActiveObjects, CEILING_ACTIVE_OBJECTS);
        requireWithin("realizationBlocksPerTick", realizationBlocksPerTick, CEILING_BLOCKS_PER_TICK);
        requireWithin("activationRangeMetres", activationRangeMetres, CEILING_ACTIVATION_RANGE_METRES);
        requireWithin("ticketedChunks", ticketedChunks, CEILING_TICKETED_CHUNKS);
        requireWithin("durableStateRecords", durableStateRecords, CEILING_DURABLE_STATE_RECORDS);
    }

    /**
     * The defaults of ADR-0109 D12.
     *
     * @return 256 types, 1,024 regions, 2,048 distributions, 4,096 curated objects, 100,000
     *     addressable objects, 64 projected per observer, 8,192 cached cells, 4,096 cells per query, 32
     *     active objects, 2,048 blocks a tick, a 192 m activation range, 512 ticketed chunks and 65,536
     *     durable state records
     */
    public static ContentLimits standard() {
        return new ContentLimits(256, 1_024, 2_048, 4_096, 100_000L, 64, 8_192, 4_096, 32, 2_048, 192, 512,
                65_536);
    }

    private static void requireWithin(String name, long value, long ceiling) {
        if (value < 1 || value > ceiling) {
            throw new IllegalArgumentException(name + " must be in [1, " + ceiling + "], got " + value);
        }
    }
}
