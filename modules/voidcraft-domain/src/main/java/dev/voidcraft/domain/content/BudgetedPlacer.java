package dev.voidcraft.domain.content;

import dev.voidcraft.domain.content.structure.BlockBox;
import dev.voidcraft.domain.content.structure.StructureBlueprint;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.ActivationPolicy;
import dev.voidcraft.model.content.ContentLimits;
import dev.voidcraft.model.content.RealizationWorld;
import dev.voidcraft.model.content.SlabBand;
import dev.voidcraft.model.content.SpaceMaterial;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * The one writer of realized blocks (ADR-0109 D7): bounded each tick, air only, and never in a chunk that is
 * not loaded.
 *
 * <p><b>The bounds.</b> A tick writes at most {@code blocksPerTick} blocks and examines at most
 * {@link ActivationPolicy#EXAMINE_FACTOR} times as many cells, all jobs together, however many are queued.
 * The second bound exists because a verification pass over an object that is already there writes nothing,
 * so a bound on writes alone would not bound its work. Jobs are served in the order the caller's
 * {@link Policy} gives (stably, so ties keep the order they were queued in), and a job that cannot proceed never
 * stops the next one: a small object near a player is not left waiting behind a huge one that was queued first.
 *
 * <p><b>The order.</b> A job walks the world's own 16-cube sections, each of which lies in one chunk, in a
 * fixed order (x, then z, then y, ascending) and the cells of a section y, then z, then x. The order is a
 * function of the job alone, so two runs on the same world write the same blocks in the same order.
 *
 * <p><b>Residency.</b> A section whose chunk is not resident is not read or written, and the job reports
 * {@link JobStatus#BLOCKED_CHUNKS} and tries again next tick. Nothing here loads a chunk.
 *
 * <p><b>Nobody is built into.</b> A cell the {@link Policy} says a player or a ship occupies is not written: the
 * sweep passes over it, remembers it (one bit a cell, by section), finishes everything else, and while an
 * occupant is still on one of the cells it passed over the job reports {@link JobStatus#BLOCKED_OCCUPIED} and is
 * not finished. Somebody near those cells but not on one holds nothing up. When none is left on any of them it
 * sweeps again, over the sections that held them and no others, and fills them. The wait costs one question
 * while the cell that held it up is still taken, and at most {@link #WAIT_WORK_UNITS} otherwise, spread over
 * ticks. (The world's own check, air only, cannot see an entity, and a Valkyrien Skies hull's world cells are
 * air.)
 *
 * <p><b>Air only.</b> {@link RealizationWorld#placeIfAir} never overwrites a block, so running a job twice
 * writes nothing the second time, and a job resumed after a restart cannot erase what a player built. A
 * cell a player mined out of a finished object is air again and a new run fills it: air only protects what is
 * standing, and that is a stated behaviour, not an accident.
 *
 * <p>Thread ownership: the server game thread.
 */
public final class BudgetedPlacer {

    /** Why a job did or did not progress this tick. */
    public enum JobStatus {

        /** It was given budget and used it. */
        RUNNING,

        /** The tick's budget was spent before the placer reached it. */
        WAITING_BUDGET,

        /** Its next section is in a chunk that is not resident. */
        BLOCKED_CHUNKS,

        /** The cells it still has to fill are where a player or a ship is. */
        BLOCKED_OCCUPIED,

        /** It threw: the job is dropped and the reason is in {@link TickReport#failures}. */
        FAILED
    }

    /**
     * What one tick did.
     *
     * @param placed how many blocks it wrote
     * @param examined how many cells it asked the blueprints about
     * @param completed the jobs that finished, in the order they were served
     * @param statuses every job that was queued at the start of the tick, in the order they were served
     * @param failures what each job that threw this tick threw, with its stack, so that it is dropped with its
     *     provenance and not only its message
     */
    public record TickReport(int placed, int examined, List<CelestialKey> completed,
            Map<CelestialKey, JobStatus> statuses, Map<CelestialKey, RuntimeException> failures) {

        public TickReport {
            completed = List.copyOf(completed);
            statuses = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(statuses));
            failures = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(failures));
        }
    }

    /**
     * How far one job has got.
     *
     * @param examined the cells of its box the placer has asked about; a job that had to sweep again for cells a
     *     player stood in counts them again
     * @param total the cells of its box inside the slab
     * @param placed the blocks it has written
     */
    public record Progress(long examined, long total, long placed) {
    }

    /** Who is standing where blocks would go, for the cells of one job's box. */
    public interface Occupancy {

        /** Nobody: what a box that no player or ship overlaps gets, so no cell of it is asked about at all. */
        Occupancy NONE = new Occupancy() {
            @Override
            public boolean occupied(int x, int y, int z) {
                return false;
            }

            @Override
            public boolean anyWithin(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
                return false;
            }
        };

        /**
         * @param x a cell's {@code x}
         * @param y a cell's {@code y}
         * @param z a cell's {@code z}
         * @return whether a player or a ship is where this cell is, so that no block may be placed in it
         */
        boolean occupied(int x, int y, int z);

        /**
         * @param minX the lowest {@code x} of a box of cells
         * @param minY the lowest {@code y}
         * @param minZ the lowest {@code z}
         * @param maxX the highest {@code x}
         * @param maxY the highest {@code y}
         * @param maxZ the highest {@code z}
         * @return whether any player or ship overlaps the box
         */
        boolean anyWithin(int minX, int minY, int minZ, int maxX, int maxY, int maxZ);
    }

    /** How the caller wants the queue served this tick. */
    public interface Policy {

        /** @return the order jobs are served in; equal jobs keep the order they were queued in */
        Comparator<CelestialKey> order();

        /**
         * Asked once per job per tick, not once per cell: the players and ships near this job's box are found
         * here, so that the cells of a job nobody is near cost nothing.
         *
         * @param minX the lowest {@code x} of the job's box
         * @param minY the lowest {@code y}
         * @param minZ the lowest {@code z}
         * @param maxX the highest {@code x}
         * @param maxY the highest {@code y}
         * @param maxZ the highest {@code z}
         * @return who is in the way inside the box; {@link Occupancy#NONE} when nobody is near it
         */
        Occupancy occupancyWithin(int minX, int minY, int minZ, int maxX, int maxY, int maxZ);
    }

    private static final int SECTION_CELLS = 16 * 16 * 16;

    /**
     * How many cells a chunk of an object must want before a chunk with none of them standing is judged lost: a
     * sliver of an object that overlaps a chunk by a few cells is as likely cleared by a player as lost.
     */
    static final int LOST_CHUNK_MINIMUM_CELLS = 32;

    /**
     * How many questions to the world about who is where one job's wait may ask in a tick: a section's worth of
     * cells and a section's worth of sections, so the wait is cheap however many cells were passed over.
     */
    static final int WAIT_WORK_UNITS = 8_192;

    private static final class Job {

        final PlacementJob spec;
        final int minX;
        final int minY;
        final int minZ;
        final int maxX;
        final int maxY;
        final int maxZ;
        final int sx0;
        final int sy0;
        final int sz0;
        final int ny;
        final int nz;
        final long sections;
        final long total;
        long section;
        int cell;
        long examined;
        long placed;
        /**
         * The cells this sweep passed over because a player or a ship was in them, by the section they are in
         * (the job's own section index), one bit for each cell of the section. Exact, so that what the job waits
         * for is the occupants of those cells and not of the space between them.
         */
        TreeMap<Long, BitSet> passedOver = new TreeMap<>();
        /** The bits of the section the cursor is in, kept so that a section of passed-over cells is one lookup. */
        BitSet bitsOfSection;
        long bitsOfSectionIndex = -1L;
        /** The sections the sweep now under way visits, in order; null for the first sweep, which visits all. */
        long[] revisit;
        int revisitPos;
        /** The cell the last wait found taken, which is the first thing the next wait asks about. */
        boolean haveWitness;
        int witnessX;
        int witnessY;
        int witnessZ;
        /** Where a wait that spent its work for the tick will carry on from. */
        long lapSection;
        int lapCell;
        /** A repair: whether it is filling a chunk it found lost (and not scanning), and what it has seen of one. */
        final boolean repair;
        boolean filling;
        long groupStart;
        long expectedInChunk;
        long presentInChunk;
        final Set<Long> lostChunks = new HashSet<>();
        /** The chunks it found lost whose refill has not finished: what a cancelled repair must hand on. */
        final Set<Long> unfinishedLost = new HashSet<>();

        Job(PlacementJob spec) {
            this.spec = spec;
            this.repair = spec.mode() == PlacementJob.Mode.REPAIR_LOST_CHUNKS;
            BlockBox box = spec.blueprint().bounds();
            this.minX = spec.centreX() + box.minX();
            this.maxX = spec.centreX() + box.maxX();
            this.minY = Math.max(spec.band().minY(), spec.centreY() + box.minY());
            this.maxY = Math.min(spec.band().maxYExclusive() - 1, spec.centreY() + box.maxY());
            this.minZ = spec.centreZ() + box.minZ();
            this.maxZ = spec.centreZ() + box.maxZ();
            if (minY > maxY) {
                this.sx0 = 0;
                this.sy0 = 0;
                this.sz0 = 0;
                this.ny = 0;
                this.nz = 0;
                this.sections = 0;
                this.total = 0;
            } else {
                this.sx0 = Math.floorDiv(minX, 16);
                this.sy0 = Math.floorDiv(minY, 16);
                this.sz0 = Math.floorDiv(minZ, 16);
                int nx = Math.floorDiv(maxX, 16) - sx0 + 1;
                this.ny = Math.floorDiv(maxY, 16) - sy0 + 1;
                this.nz = Math.floorDiv(maxZ, 16) - sz0 + 1;
                this.sections = (long) nx * ny * nz;
                this.total = (long) (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1);
            }
        }

        boolean done() {
            return section >= sections;
        }

        /** Progress counts the cells looked at, not the second look a repair takes to fill a chunk it found lost. */
        void countExamined() {
            if (!filling) {
                examined++;
            }
        }

        /** Remember that the cell under the cursor was passed over for an occupant. */
        void passOver() {
            if (bitsOfSection == null || bitsOfSectionIndex != section) {
                bitsOfSection = passedOver.computeIfAbsent(section, unused -> new BitSet(SECTION_CELLS));
                bitsOfSectionIndex = section;
            }
            bitsOfSection.set(cell);
        }

        /** Move the cursor to the next section this sweep visits, which is the end when there is none. */
        void nextSection() {
            cell = 0;
            if (revisit == null) {
                section++;
            } else {
                revisitPos++;
                section = revisitPos < revisit.length ? revisit[revisitPos] : sections;
            }
        }

        /**
         * Begin another sweep, over the sections that hold a cell the last one passed over and no others, to fill
         * those cells.
         */
        void sweepAgain() {
            revisit = passedOver.keySet().stream().mapToLong(Long::longValue).toArray();
            revisitPos = 0;
            // What a re-sweep still has to fill is in the chunks that held a cell the last one passed over.
            unfinishedLost.clear();
            unfinishedLost.addAll(chunksOf(passedOver.keySet()));
            section = revisit[0];
            cell = 0;
            passedOver = new TreeMap<>();
            bitsOfSection = null;
            haveWitness = false;
            lapSection = 0;
            lapCell = 0;
            // A repair's re-sweep fills the chunks it found lost, and scans nothing: only they were ever passed over.
            filling = repair;
            expectedInChunk = 0;
            presentInChunk = 0;
        }

        /** @return the chunks of the sections given, as chunk keys */
        Set<Long> chunksOf(Set<Long> sectionIndices) {
            Set<Long> chunks = new HashSet<>();
            for (long index : sectionIndices) {
                long column = index / ny;
                chunks.add(chunkKey(sx0 + (int) (column / nz), sz0 + (int) (column % nz)));
            }
            return chunks;
        }

        /** @return whether the sweep passed over a cell in the sections from {@code first} to {@code last} */
        boolean passedOverIn(long first, long last) {
            return !passedOver.subMap(first, true, last, true).isEmpty();
        }

        /**
         * Whether anybody is still in a cell the job passed over, which it asks every tick it is waiting. It asks
         * first about the cell that held it up last time, so a wait that goes on costs one question; when that cell
         * is free it looks at the remembered cells again, a section at a time and only where somebody is near,
         * and no more than {@link #WAIT_WORK_UNITS} questions in a tick, carrying on the next. It is the cells
         * that count, not the space between them: somebody floating where the job wants nothing holds nothing up.
         */
        boolean someoneIsStillThere(Occupancy occupancy) {
            if (haveWitness) {
                if (occupancy.occupied(witnessX, witnessY, witnessZ)) {
                    return true;
                }
                haveWitness = false;
                lapSection = 0;
                lapCell = 0;
            }
            int work = 0;
            for (Map.Entry<Long, BitSet> entry : passedOver.tailMap(lapSection, true).entrySet()) {
                if (work >= WAIT_WORK_UNITS) {
                    return true;
                }
                long key = entry.getKey();
                if (key != lapSection) {
                    lapSection = key;
                    lapCell = 0;
                }
                int baseX = sectionXOf(key) * 16;
                int baseY = sectionYOf(key) * 16;
                int baseZ = sectionZOf(key) * 16;
                work++;
                if (occupancy.anyWithin(baseX, baseY, baseZ, baseX + 15, baseY + 15, baseZ + 15)) {
                    BitSet bits = entry.getValue();
                    for (int at = bits.nextSetBit(lapCell); at >= 0; at = bits.nextSetBit(at + 1)) {
                        if (work >= WAIT_WORK_UNITS) {
                            lapCell = at;
                            return true;
                        }
                        work++;
                        int x = baseX + (at & 15);
                        int z = baseZ + ((at >> 4) & 15);
                        int y = baseY + (at >> 8);
                        if (occupancy.occupied(x, y, z)) {
                            haveWitness = true;
                            witnessX = x;
                            witnessY = y;
                            witnessZ = z;
                            return true;
                        }
                    }
                }
                lapSection = key + 1;
                lapCell = 0;
            }
            lapSection = 0;
            lapCell = 0;
            return false;
        }

        int sectionXOf(long index) {
            return sx0 + (int) (index / ((long) ny * nz));
        }

        int sectionZOf(long index) {
            return sz0 + (int) ((index / ny) % nz);
        }

        int sectionYOf(long index) {
            return sy0 + (int) (index % ny);
        }

        int sectionX() {
            return sectionXOf(section);
        }

        int sectionZ() {
            return sectionZOf(section);
        }

        int sectionY() {
            return sectionYOf(section);
        }
    }

    private final List<Job> jobs = new ArrayList<>();
    private int blocksPerTick;
    private int maxPlacedInOneTick;
    private long totalPlaced;
    private long totalExamined;

    /**
     * @param blocksPerTick the most blocks one tick may write, from one to the configured ceiling
     */
    public BudgetedPlacer(int blocksPerTick) {
        setBlocksPerTick(blocksPerTick);
    }

    /**
     * Change the budget, as a content reload may.
     *
     * @param blocksPerTick the most blocks one tick may write, from one to
     *     {@link ContentLimits#CEILING_BLOCKS_PER_TICK}
     */
    public void setBlocksPerTick(int blocksPerTick) {
        if (blocksPerTick < 1 || blocksPerTick > ContentLimits.CEILING_BLOCKS_PER_TICK) {
            throw new IllegalArgumentException("blocksPerTick must be in [1, " + ContentLimits.CEILING_BLOCKS_PER_TICK
                    + "], got " + blocksPerTick);
        }
        this.blocksPerTick = blocksPerTick;
    }

    /**
     * @param job what to build
     * @return false, and nothing changes, when a job for that key is already queued
     */
    public boolean enqueue(PlacementJob job) {
        Objects.requireNonNull(job, "job");
        for (Job queued : jobs) {
            if (queued.spec.key().equals(job.key())) {
                return false;
            }
        }
        jobs.add(new Job(job));
        return true;
    }

    /**
     * @param key a job's object
     * @return whether a job was queued for it and is now gone; what it had written stays
     */
    public boolean cancel(CelestialKey key) {
        return jobs.removeIf(job -> job.spec.key().equals(key));
    }

    /**
     * @param key a job's object
     * @return the chunks of a repair that it found lost and has not finished refilling, empty for any other job
     */
    public Set<Long> unfinishedLostChunks(CelestialKey key) {
        for (Job job : jobs) {
            if (job.spec.key().equals(key)) {
                if (!job.repair) {
                    return Set.of();
                }
                // Done with its sweep and waiting, what it still has to fill is in the chunks that hold a cell it
                // passed over.
                return job.done() ? Set.copyOf(job.chunksOf(job.passedOver.keySet()))
                        : Set.copyOf(job.unfinishedLost);
            }
        }
        return Set.of();
    }

    /**
     * Tell a queued repair which chunks an earlier, cancelled one found lost and did not finish.
     *
     * @param key a repair's object
     * @param chunks chunk keys as returned by {@link #unfinishedLostChunks}
     */
    public void seedLostChunks(CelestialKey key, Set<Long> chunks) {
        for (Job job : jobs) {
            if (job.spec.key().equals(key) && job.repair) {
                job.lostChunks.addAll(chunks);
                job.unfinishedLost.addAll(chunks);
            }
        }
    }

    /** @return how many jobs are queued */
    public int backlog() {
        return jobs.size();
    }

    /**
     * @param key a job's object
     * @return how far its job has got, or empty when none is queued
     */
    public Optional<Progress> progress(CelestialKey key) {
        for (Job job : jobs) {
            if (job.spec.key().equals(key)) {
                return Optional.of(new Progress(job.examined, job.total, job.placed));
            }
        }
        return Optional.empty();
    }

    /** @return the most blocks any one tick has written since this placer was made */
    public int maxPlacedInOneTick() {
        return maxPlacedInOneTick;
    }

    /** @return how many blocks have been written */
    public long totalPlaced() {
        return totalPlaced;
    }

    /** @return how many cells blueprints have been asked about */
    public long totalExamined() {
        return totalExamined;
    }

    /** @return the budget now, in blocks a tick */
    public int blocksPerTick() {
        return blocksPerTick;
    }

    /**
     * Run one tick.
     *
     * @param world the world to write to
     * @param policy how to order the queue this tick
     * @return what it did
     */
    public TickReport run(RealizationWorld world, Policy policy) {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(policy, "policy");
        int examineBudget = ActivationPolicy.EXAMINE_FACTOR * blocksPerTick;
        Spend spend = new Spend();
        List<CelestialKey> completed = new ArrayList<>();
        Map<CelestialKey, JobStatus> statuses = new LinkedHashMap<>();
        Map<CelestialKey, RuntimeException> failures = new LinkedHashMap<>();
        Map<Long, Boolean> resident = new HashMap<>();
        List<Job> served = new ArrayList<>(jobs);
        Comparator<CelestialKey> order = policy.order();
        served.sort((first, second) -> order.compare(first.spec.key(), second.spec.key()));
        for (Job job : served) {
            if (spend.placed >= blocksPerTick || spend.examined >= examineBudget) {
                statuses.put(job.spec.key(), JobStatus.WAITING_BUDGET);
                continue;
            }
            JobStatus status;
            try {
                status = serve(job, world, policy, spend, examineBudget, resident);
            } catch (RuntimeException failure) {
                // One job that throws (a blueprint, the world, a loot fill) must not stop every other job, which
                // it would by throwing out of the tick first every tick: it is dropped with its reason, and what it
                // wrote before it threw is already counted in the tick's spend.
                jobs.remove(job);
                statuses.put(job.spec.key(), JobStatus.FAILED);
                failures.put(job.spec.key(), failure);
                continue;
            }
            statuses.put(job.spec.key(), status);
            if (job.done() && job.passedOver.isEmpty()) {
                completed.add(job.spec.key());
                jobs.remove(job);
            }
        }
        maxPlacedInOneTick = Math.max(maxPlacedInOneTick, spend.placed);
        totalPlaced += spend.placed;
        totalExamined += spend.examined;
        return new TickReport(spend.placed, spend.examined, completed, statuses, failures);
    }

    /** What one tick has written and looked at so far, updated as it goes so a job that throws still counts. */
    private static final class Spend {
        int placed;
        int examined;
    }

    /** Give one job its turn this tick; returns why it stopped. */
    private JobStatus serve(Job job, RealizationWorld world, Policy policy, Spend spend, int examineBudget,
            Map<Long, Boolean> resident) {
        JobStatus status = JobStatus.RUNNING;
        Occupancy occupancy = policy.occupancyWithin(job.minX, job.minY, job.minZ, job.maxX, job.maxY, job.maxZ);
        while (!job.done()) {
            int chunkX = job.sectionX();
            int chunkZ = job.sectionZ();
            boolean loaded = resident.computeIfAbsent(((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL),
                    unused -> world.isResident(chunkX, chunkZ));
            if (!loaded) {
                return JobStatus.BLOCKED_CHUNKS;
            }
            if (job.repair && !job.filling) {
                if (job.section == job.groupStart && job.cell == 0
                        && job.lostChunks.contains(chunkKey(chunkX, chunkZ))) {
                    // Found lost by an earlier sweep: this one only fills what it had to leave.
                    job.filling = true;
                    continue;
                }
                scanSection(job, world, spend, examineBudget);
                if (job.cell < SECTION_CELLS) {
                    return status;
                }
                boolean lastOfChunk = (job.section + 1) % job.ny == 0 || job.section + 1 >= job.sections;
                job.nextSection();
                if (lastOfChunk) {
                    endOfScan(job, chunkX, chunkZ);
                }
                continue;
            }
            examineSection(job, world, occupancy, spend, blocksPerTick, examineBudget);
            if (job.cell < SECTION_CELLS) {
                return status;
            }
            long finished = job.section;
            job.nextSection();
            if (job.repair && job.revisit == null && ((finished + 1) % job.ny == 0 || finished + 1 >= job.sections)) {
                job.filling = false;
                job.groupStart = job.section;
                // A chunk is done with only when nothing in it was left for an occupant: a repair cancelled while
                // it waits hands on the chunk, or the cells nobody could be built into are taken for the player's.
                long chunkFirst = finished - finished % job.ny;
                if (!job.passedOverIn(chunkFirst, chunkFirst + job.ny - 1)) {
                    job.unfinishedLost.remove(chunkKey(chunkX, chunkZ));
                }
            }
        }
        if (!job.passedOver.isEmpty()) {
            // The sweep is over but passed over cells a player or ship was in. Once they have moved off those
            // cells the job sweeps again, over the sections that hold them, and fills them; until then it waits,
            // at a question or two, and is not finished.
            if (job.someoneIsStillThere(occupancy)) {
                status = JobStatus.BLOCKED_OCCUPIED;
            } else {
                job.sweepAgain();
            }
        }
        return status;
    }

    private static long chunkKey(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL);
    }

    /** A repair has scanned every section of one chunk: judge it, and either go on or go back and fill it. */
    private static void endOfScan(Job job, int chunkX, int chunkZ) {
        boolean lost = job.expectedInChunk >= LOST_CHUNK_MINIMUM_CELLS && job.presentInChunk == 0;
        job.expectedInChunk = 0;
        job.presentInChunk = 0;
        if (lost) {
            job.lostChunks.add(chunkKey(chunkX, chunkZ));
            job.unfinishedLost.add(chunkKey(chunkX, chunkZ));
            job.section = job.groupStart;
            job.cell = 0;
            job.filling = true;
        } else {
            job.groupStart = job.section;
        }
    }

    /**
     * Count, for a repair, the cells of the job's current section the blueprint wants a block in and how many of
     * them hold the block they should, from the job's cursor until the section is finished or the budget is
     * spent.
     */
    private static void scanSection(Job job, RealizationWorld world, Spend spend, int examineBudget) {
        StructureBlueprint blueprint = job.spec.blueprint();
        int baseX = job.sectionX() * 16;
        int baseY = job.sectionY() * 16;
        int baseZ = job.sectionZ() * 16;
        while (job.cell < SECTION_CELLS) {
            int cell = job.cell;
            int x = baseX + (cell & 15);
            int z = baseZ + ((cell >> 4) & 15);
            int y = baseY + (cell >> 8);
            if (x < job.minX || x > job.maxX || y < job.minY || y > job.maxY || z < job.minZ || z > job.maxZ) {
                job.cell++;
                continue;
            }
            if (spend.examined >= examineBudget) {
                break;
            }
            Optional<SpaceMaterial> material = blueprint.materialAt(x - job.spec.centreX(), y - job.spec.centreY(),
                    z - job.spec.centreZ());
            if (material.isPresent()) {
                job.expectedInChunk++;
                if (world.isMaterial(x, y, z, material.get())) {
                    job.presentInChunk++;
                }
            }
            job.cell++;
            job.examined++;
            spend.examined++;
        }
    }

    /**
     * Examine cells of the job's current section from its cursor until the section is finished or a budget is
     * spent. A cell that needs a write the budget cannot pay for is left for the next tick.
     */
    private static void examineSection(Job job, RealizationWorld world, Occupancy occupancy, Spend spend,
            int writeBudget, int examineBudget) {
        StructureBlueprint blueprint = job.spec.blueprint();
        int baseX = job.sectionX() * 16;
        int baseY = job.sectionY() * 16;
        int baseZ = job.sectionZ() * 16;
        while (job.cell < SECTION_CELLS) {
            int cell = job.cell;
            int x = baseX + (cell & 15);
            int z = baseZ + ((cell >> 4) & 15);
            int y = baseY + (cell >> 8);
            if (x < job.minX || x > job.maxX || y < job.minY || y > job.maxY || z < job.minZ || z > job.maxZ) {
                job.cell++;
                continue;
            }
            if (spend.examined >= examineBudget) {
                break;
            }
            int dx = x - job.spec.centreX();
            int dy = y - job.spec.centreY();
            int dz = z - job.spec.centreZ();
            Optional<SpaceMaterial> material = blueprint.materialAt(dx, dy, dz);
            if (material.isPresent()) {
                SpaceMaterial wanted = material.get();
                // Only a cell that would really be written can bury anyone: one that already holds a block (the
                // object standing, or a player's own) is never written, and an unfilled chest's cell is not either.
                // Asking about occupants first made a verification of a built object wait for ever for a player
                // standing on it (review N1).
                if (!world.isAir(x, y, z) || (wanted == SpaceMaterial.LOOT_CHEST && !job.spec.mode().fillsLoot())) {
                    job.cell++;
                    job.countExamined();
                    spend.examined++;
                    continue;
                }
                if (occupancy.occupied(x, y, z)) {
                    // A block here would bury a player or push through a ship. Leave the cell, and come back.
                    job.passOver();
                    job.cell++;
                    job.countExamined();
                    spend.examined++;
                    continue;
                }
                if (spend.placed >= writeBudget) {
                    break;
                }
                if (world.placeIfAir(x, y, z, wanted)) {
                    spend.placed++;
                    job.placed++;
                    if (wanted == SpaceMaterial.LOOT_CHEST) {
                        blueprint.lootAt(dx, dy, dz).ifPresent(stacks -> world.fillLoot(x, y, z, stacks));
                    }
                }
            }
            job.cell++;
            job.countExamined();
            spend.examined++;
        }
    }
}
