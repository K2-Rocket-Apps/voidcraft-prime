package dev.voidcraft.engine;

/**
 * The numbers one region works with. They belong to the region and are never shared by the program: one server may run
 * several regions, and a shared limit would change a crash when a region moves.
 *
 * @param workers            how many threads may solve groups at the same time; it never changes a result
 * @param stepsPerTick       how many steps make one server tick when nothing is slowed
 * @param forceFrameSteps    how many steps a force frame is held
 * @param cellsPerGroupStep  the most cells one step may take off in one group
 * @param workPerGroupTick   how much solver work one group may do in one tick, in contacts and changed cells
 * @param workPerTick        how much solver work the whole region may do in one tick
 * @param worldBlocksPerTick how many world blocks all groups together may have written in one tick
 * @param patchesPerGroup    how many contact patches are reported one by one
 * @param blocksPerWreck     a loose piece with fewer blocks than this is debris and no body
 * @param wrecksPerCrash     how many loose pieces of one crash become bodies, the biggest first; the rest are debris
 * @param snapWork           a hull snaps across a plane when a hit brings so many times the work that tears its joints;
 *                           1 or more
 */
public record RegionConfig(int workers, int stepsPerTick, int forceFrameSteps, int cellsPerGroupStep,
        long workPerGroupTick, long workPerTick, int worldBlocksPerTick, int patchesPerGroup, int blocksPerWreck,
        int wrecksPerCrash, double snapWork) {

    /** Steps in one second. */
    public static final int STEPS_PER_SECOND = 60;

    /** One step, in seconds. */
    public static final double STEP = 1.0 / STEPS_PER_SECOND;

    /**
     * The numbers a region starts with. The three work limits and the two for wrecks are only starting numbers: they
     * are set for good when the worst crash has been measured.
     */
    public static final RegionConfig STANDARD = new RegionConfig(1, 3, 15, 2_000, 200_000L, 800_000L, 4_000, 24);

    /** The usual limits on wrecks. */
    public RegionConfig(int workers, int stepsPerTick, int forceFrameSteps, int cellsPerGroupStep,
            long workPerGroupTick, long workPerTick, int worldBlocksPerTick, int patchesPerGroup) {
        this(workers, stepsPerTick, forceFrameSteps, cellsPerGroupStep, workPerGroupTick, workPerTick,
                worldBlocksPerTick, patchesPerGroup, 8, 32);
    }

    /** A hull snaps as easily as her joints tear. */
    public RegionConfig(int workers, int stepsPerTick, int forceFrameSteps, int cellsPerGroupStep,
            long workPerGroupTick, long workPerTick, int worldBlocksPerTick, int patchesPerGroup, int blocksPerWreck,
            int wrecksPerCrash) {
        this(workers, stepsPerTick, forceFrameSteps, cellsPerGroupStep, workPerGroupTick, workPerTick,
                worldBlocksPerTick, patchesPerGroup, blocksPerWreck, wrecksPerCrash, 1.0);
    }

    public RegionConfig {
        if (workers < 1 || stepsPerTick < 1 || forceFrameSteps < 1 || cellsPerGroupStep < 1 || workPerGroupTick < 1
                || workPerTick < 1 || worldBlocksPerTick < 1 || patchesPerGroup < 0 || blocksPerWreck < 1
                || wrecksPerCrash < 0) {
            throw new IllegalArgumentException("every limit of a region is at least 1");
        }
        if (!(snapWork >= 1.0 && snapWork < Double.POSITIVE_INFINITY)) {
            throw new IllegalArgumentException("a hull cannot snap with " + snapWork + " times what tears her joints");
        }
    }

    public RegionConfig withWorkers(int count) {
        return new RegionConfig(count, stepsPerTick, forceFrameSteps, cellsPerGroupStep, workPerGroupTick,
                workPerTick, worldBlocksPerTick, patchesPerGroup, blocksPerWreck, wrecksPerCrash, snapWork);
    }

    /** The same numbers with other limits on wrecks. */
    public RegionConfig withWrecks(int blocks, int count) {
        return new RegionConfig(workers, stepsPerTick, forceFrameSteps, cellsPerGroupStep, workPerGroupTick,
                workPerTick, worldBlocksPerTick, patchesPerGroup, blocks, count, snapWork);
    }

    /** The same numbers for hulls that take so many times the tear work of their joints to snap. */
    public RegionConfig withSnapWork(double times) {
        return new RegionConfig(workers, stepsPerTick, forceFrameSteps, cellsPerGroupStep, workPerGroupTick,
                workPerTick, worldBlocksPerTick, patchesPerGroup, blocksPerWreck, wrecksPerCrash, times);
    }
}
