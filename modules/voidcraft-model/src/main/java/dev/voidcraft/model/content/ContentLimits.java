package dev.voidcraft.model.content;

import dev.voidcraft.model.celestial.LodPolicy;

/**
 * The operational caps on content (ADR-0109 D12): configurable, with safe defaults and hard
 * ceilings.
 *
 * <p>These are not architectural invariants. An operator may tune them within a ceiling, and slice 4
 * measured what the defaults cost (ADR-0109 "Slice 4: measured budgets"). What <i>is</i> invariant is that every one of
 * them exists: nothing about content is unbounded.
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
 * @param durableStateRecords the most durable records {@code space-objects.dat} holds, object state, discoveries and
 *     vessel bindings together; a new realization past it defers and a new discovery or binding is refused
 * @param maxVessels the most vessels a catalog declares (ADR-0109 D11)
 * @param nakedEyeRangeMetres how far away a vessel is still seen without a sensor: past it, detection belongs to
 *     the sensor system (Issue #35)
 * @param maxSpawnedVessels the most declared vessels that carry a {@code spawn}: each one, once built, keeps its
 *     chunks resident for ever (ADR-0111 D10), about 2,775 chunks loaded and about 3 ms of every tick on the reference
 *     server, whatever its size (ADR-0109 "Slice 4 as built")
 * @param maxVesselBlocks the most blocks one vessel template may place (ADR-0111 D10)
 * @param vesselBlocksPerTick the most blocks the vessel spawner commits in one tick, all vessels together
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
        int durableStateRecords,
        int maxVessels,
        int nakedEyeRangeMetres,
        int maxSpawnedVessels,
        int maxVesselBlocks,
        int vesselBlocksPerTick) {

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

    /** The hard ceiling on {@link #maxVessels}. */
    public static final int CEILING_VESSELS = 256;

    /** The hard ceiling on {@link #nakedEyeRangeMetres}: five times the default, 100 km. */
    public static final int CEILING_NAKED_EYE_RANGE_METRES = 100_000;

    /** The hard ceiling on {@link #maxSpawnedVessels}. */
    public static final int CEILING_SPAWNED_VESSELS = 8;

    /** The hard ceiling on {@link #maxVesselBlocks}: ADR-0003 D2's {@code ship-patrol} class. */
    public static final int CEILING_VESSEL_BLOCKS = 25_000;

    /** The hard ceiling on {@link #vesselBlocksPerTick}: the realization ceiling of slice 2. */
    public static final int CEILING_VESSEL_BLOCKS_PER_TICK = 4_096;

    /**
     * The limits of slice 3, with the vessel-spawning caps at their defaults (ADR-0111 D10): so every caller that
     * predates Issue #414 keeps compiling and means what it meant.
     *
     * @param maxTypes the most content types a catalog holds
     * @param maxRegions the most regions
     * @param maxDistributions the most distributions
     * @param maxCurated the most curated objects
     * @param maxAddressableObjects the most objects all distributions together may be expected to place
     * @param projectedPerObserver the most objects one observer is told about
     * @param plannedCellCache how many planned cells are kept
     * @param cellsPerQuery the most cells one interest query visits
     * @param maxActiveObjects the most objects held active at once
     * @param realizationBlocksPerTick the most blocks the placer writes in one tick
     * @param activationRangeMetres how near a player must be to activate an object
     * @param ticketedChunks the most chunks whose residency is renewed at once
     * @param durableStateRecords the most durable records
     * @param maxVessels the most vessels a catalog declares
     * @param nakedEyeRangeMetres how far a vessel is seen without a sensor
     */
    public ContentLimits(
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
            int durableStateRecords,
            int maxVessels,
            int nakedEyeRangeMetres) {
        this(maxTypes, maxRegions, maxDistributions, maxCurated, maxAddressableObjects, projectedPerObserver,
                plannedCellCache, cellsPerQuery, maxActiveObjects, realizationBlocksPerTick, activationRangeMetres,
                ticketedChunks, durableStateRecords, maxVessels, nakedEyeRangeMetres, 4, CEILING_VESSEL_BLOCKS,
                2_048);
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
        requireWithin("maxVessels", maxVessels, CEILING_VESSELS);
        requireWithin("nakedEyeRangeMetres", nakedEyeRangeMetres, CEILING_NAKED_EYE_RANGE_METRES);
        requireWithin("maxSpawnedVessels", maxSpawnedVessels, CEILING_SPAWNED_VESSELS);
        requireWithin("maxVesselBlocks", maxVesselBlocks, CEILING_VESSEL_BLOCKS);
        requireWithin("vesselBlocksPerTick", vesselBlocksPerTick, CEILING_VESSEL_BLOCKS_PER_TICK);
    }

    /**
     * The defaults of ADR-0109 D12.
     *
     * @return 256 types, 1,024 regions, 2,048 distributions, 4,096 curated objects, 100,000
     *     addressable objects, 64 projected per observer, 8,192 cached cells, 4,096 cells per query, 32
     *     active objects, 2,048 blocks a tick, a 192 m activation range, 512 ticketed chunks, 65,536
     *     durable records, 32 vessels, a naked-eye range of 20,000 m, 4 spawned vessels of at most 25,000 blocks
     *     each, built at 2,048 blocks a tick
     */
    public static ContentLimits standard() {
        return new ContentLimits(256, 1_024, 2_048, 4_096, 100_000L, 64, 8_192, 4_096, 32, 2_048, 192, 512,
                65_536, 32, 20_000, 4, CEILING_VESSEL_BLOCKS, 2_048);
    }

    private static void requireWithin(String name, long value, long ceiling) {
        if (value < 1 || value > ceiling) {
            throw new IllegalArgumentException(name + " must be in [1, " + ceiling + "], got " + value);
        }
    }
}
