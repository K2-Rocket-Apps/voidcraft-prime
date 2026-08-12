package dev.voidcraft.verification.issue3.harness;

import dev.voidcraft.verification.issue3.fixture.Digest;
import dev.voidcraft.verification.issue3.fixture.Fixture;
import dev.voidcraft.verification.issue3.spec.Spec;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The measurement instrument, exercised against a fixture and a workload.
 *
 * <p><b>What this is.</b> It is a harness feasibility proof. It drives the
 * declared queue capacities, overflow policies, phase budgets, commit budgets,
 * and stream-class policies with a deterministic event stream; it produces every
 * counter the approved profiling-report schema demands; and it times a synthetic
 * kernel whose size is derived from <em>active</em> state so that the timing
 * samples, percentiles, allocation figures, and correctness checksum are real
 * measurements of a real process rather than numbers typed into a table.</p>
 *
 * <p><b>What this is not.</b> It is not Voidcraft, and no number it produces is
 * a claim about Voidcraft's tick cost. There is no gameplay code to measure yet;
 * that is the point of Issue #3 setting the contract before Issue #4 creates the
 * module layout. The kernel's cost per work unit is arbitrary. What the run
 * establishes is that the specification's vocabulary is sufficient to express
 * the workload, that backpressure is observable in the counters the report
 * requires, and that the percentile, checksum, and regression machinery
 * behaves.</p>
 *
 * <p>Every decision comes from a seeded generator keyed on the tick index, so a
 * tick's event stream does not depend on how long earlier ticks took. A
 * benchmark whose workload drifts with timing cannot support a regression
 * threshold.</p>
 */
public final class WorkloadProbe {

    /** Optional deviations from the plain workload, used by the backpressure scenarios. */
    public record Options(long warmupTicks,
                          long measureTicks,
                          int slowObserverCount,
                          double slowObserverDrainFraction,
                          long lateJoinTick,
                          double burstMultiplier,
                          long burstStartTick,
                          long burstTicks,
                          int resyncBufferOverride,
                          long reservoirSeed) {

        public static Options of(long warmupTicks, long measureTicks) {
            return new Options(warmupTicks, measureTicks, 0, 1.0, -1, 1.0, -1, 0, 0, 0x5EEDL);
        }

        public Options withSlowObservers(int count, double drainFraction) {
            return new Options(warmupTicks, measureTicks, count, drainFraction, lateJoinTick,
                    burstMultiplier, burstStartTick, burstTicks, resyncBufferOverride, reservoirSeed);
        }

        public Options withLateJoin(long tick) {
            return new Options(warmupTicks, measureTicks, slowObserverCount, slowObserverDrainFraction,
                    tick, burstMultiplier, burstStartTick, burstTicks, resyncBufferOverride, reservoirSeed);
        }

        public Options withBurst(long startTick, long ticks, double multiplier) {
            return new Options(warmupTicks, measureTicks, slowObserverCount, slowObserverDrainFraction,
                    lateJoinTick, multiplier, startTick, ticks, resyncBufferOverride, reservoirSeed);
        }

        /**
         * Fault injection: shrinks the resync delta buffer below its approved
         * capacity so the abandon-and-restart path becomes reachable. The
         * approved capacities are deliberately sized so that path never fires,
         * which would otherwise leave it as code nothing exercises.
         */
        public Options withResyncBufferOverride(int capacity) {
            return new Options(warmupTicks, measureTicks, slowObserverCount, slowObserverDrainFraction,
                    lateJoinTick, burstMultiplier, burstStartTick, burstTicks, capacity, reservoirSeed);
        }
    }

    /** Every counter the approved report schema requires, plus the ones the scenarios assert on. */
    public static final class Counters {

        public long ticks;
        public long structureEventsOffered;
        public long structureEventsApplied;
        public long structureEventsRejected;
        public long dirtyRegionsMarked;
        public long dirtyRegionsExamined;
        public long dirtyRegionsOutstanding;
        public long topologyJobsScheduled;
        public long topologyJobsCompleted;
        public long topologyObligationsReturned;
        public long topologyCompletionRefusals;
        public long commandsOffered;
        public long commandsValidated;
        public long commandsCoalesced;
        public long commandsRejected;
        public long plansOffered;
        public long plansCommitted;
        public long plansDeferred;
        public long plansRejected;
        public long plansOverBudgetAdmitted;
        public long commitUnitsCommitted;
        public long payloadsBuilt;
        public long observersSkippedUnchanged;
        public long streamCoalesced;
        public long streamDropped;
        public long streamRejected;
        public long resyncFlags;
        public long resyncBaselineRestarts;
        public long resyncCompleted;
        public long replayingTicks;
        public long liveEnqueueWhileResyncing;
        public long resyncRestartWait;
        public long bytesEnqueued;
        public long bytesDelivered;
        public long activeSystemsSolved;
        public long cadenceRefreshes;
        public long workUnits;
        public long resyncWaitingForSlot;

        public Map<String, Long> snapshot() {
            Map<String, Long> values = new LinkedHashMap<>();
            values.put("ticks", ticks);
            values.put("structureEventsOffered", structureEventsOffered);
            values.put("structureEventsApplied", structureEventsApplied);
            values.put("structureEventsRejected", structureEventsRejected);
            values.put("dirtyRegionsMarked", dirtyRegionsMarked);
            values.put("dirtyRegionsExamined", dirtyRegionsExamined);
            values.put("dirtyRegionsOutstanding", dirtyRegionsOutstanding);
            values.put("topologyJobsScheduled", topologyJobsScheduled);
            values.put("topologyJobsCompleted", topologyJobsCompleted);
            values.put("topologyObligationsReturned", topologyObligationsReturned);
            values.put("topologyCompletionRefusals", topologyCompletionRefusals);
            values.put("commandsOffered", commandsOffered);
            values.put("commandsValidated", commandsValidated);
            values.put("commandsCoalesced", commandsCoalesced);
            values.put("commandsRejected", commandsRejected);
            values.put("plansOffered", plansOffered);
            values.put("plansCommitted", plansCommitted);
            values.put("plansDeferred", plansDeferred);
            values.put("plansRejected", plansRejected);
            values.put("plansOverBudgetAdmitted", plansOverBudgetAdmitted);
            values.put("commitUnitsCommitted", commitUnitsCommitted);
            values.put("payloadsBuilt", payloadsBuilt);
            values.put("observersSkippedUnchanged", observersSkippedUnchanged);
            values.put("streamCoalesced", streamCoalesced);
            values.put("streamDropped", streamDropped);
            values.put("streamRejected", streamRejected);
            values.put("resyncFlags", resyncFlags);
            values.put("resyncBaselineRestarts", resyncBaselineRestarts);
            values.put("resyncCompleted", resyncCompleted);
            values.put("replayingTicks", replayingTicks);
            values.put("liveEnqueueWhileResyncing", liveEnqueueWhileResyncing);
            values.put("resyncRestartWait", resyncRestartWait);
            values.put("bytesEnqueued", bytesEnqueued);
            values.put("bytesDelivered", bytesDelivered);
            values.put("activeSystemsSolved", activeSystemsSolved);
            values.put("cadenceRefreshes", cadenceRefreshes);
            values.put("workUnits", workUnits);
            values.put("resyncWaitingForSlot", resyncWaitingForSlot);
            return values;
        }
    }

    public record Result(Fixture fixture,
                         String workloadId,
                         Options options,
                         SampleStore samples,
                         Counters counters,
                         long allocatedBytes,
                         String allocationSource,
                         Map<String, Long> queueHighWater,
                         long perObserverStreamHighWater,
                         List<Long> commitsByShip,
                         String correctnessChecksum,
                         String authoritativeChecksum) {
    }

    /**
     * The counters that describe authoritative outcomes rather than delivery.
     * A change in a client's network behaviour must not move any of these, and
     * the slow-client scenario asserts exactly that by comparing their digest.
     */
    private static final List<String> AUTHORITATIVE_COUNTERS = List.of(
            "structureEventsOffered", "structureEventsApplied", "structureEventsRejected",
            "dirtyRegionsMarked", "dirtyRegionsExamined", "dirtyRegionsOutstanding",
            "topologyJobsScheduled", "topologyJobsCompleted", "topologyObligationsReturned",
            "topologyCompletionRefusals", "commandsOffered", "commandsValidated",
            "commandsCoalesced", "commandsRejected", "plansOffered", "plansCommitted",
            "plansDeferred", "plansRejected", "plansOverBudgetAdmitted", "commitUnitsCommitted",
            "activeSystemsSolved", "cadenceRefreshes");

    /**
     * Multiplies the synthetic kernel so a probe tick lands in a range a
     * wall-clock timer can resolve on the harness host. It exists for the
     * instrument's sake and carries no claim about Voidcraft's cost per work
     * unit; changing it changes every timing and no correctness checksum.
     */
    private static final long KERNEL_SCALE = 512;

    /**
     * Work units charged per loaded ship every tick, whatever else happens.
     * ADR-0002's P0 reconciles the loaded set on every tick, at a cost
     * proportional to loaded and active ships; a completely quiet tick is cheap
     * but it is not free, and modelling it as free would hide the one recurring
     * cost an idle fleet does have.
     */
    private static final long LIFECYCLE_UNITS_PER_SHIP = 2;

    /** Scan cadence for the sensor-knowledge stream, matching the fixture's sensor-array schedule. */
    private static final long SENSOR_CADENCE_TICKS = 10;

    private final Spec spec;
    private final Fixture fixture;
    private final Spec.Workload workload;
    private final Options options;

    private final int ships;
    private final int observers;
    private final int ticksPerSecond;
    private final int cadenceRefreshTicks;

    private final int structureCap;
    private final int desiredCap;
    private final int actionCap;
    private final int validationBudget;
    private final int pendingCap;
    private final int completionCap;
    private final int interactionCap;
    private final int workers;
    private final int jobsPerTick;
    private final int dirtyExamineBudget;
    private final int commitUnitsPerTick;
    private final int maxPlanUnits;
    private final int resyncBufferCap;
    private final int resyncReplayPerTick;
    private final long resyncMinIntervalTicks;
    private final int concurrentTransfers;
    private final double snapshotChunkKib;
    private final double snapshotChunksPerTick;
    private final double snapshotBytesKib;
    private final double meanBytesPerObserverTick;

    private final List<Spec.StreamClass> streamClasses;
    private final int[] streamCapacity;

    private final int[] dirtyRegions;
    private final int[] structureQueue;
    private final boolean[] shipChanged;
    private final boolean[] shipCommandApplied;
    private final boolean[] shipCommitted;
    private final boolean[] shipTopologyScheduled;
    private final boolean[] observerSubscribed;
    private final int[] desiredQueue;
    private final int[] actionQueue;
    private final Deque<long[]> deferredPlans = new ArrayDeque<>();
    private final long[] commitsByShip;
    private int pendingJobs;
    private int completionQueue;

    private final int[][] streamQueue;
    private final boolean[] resyncing;
    private final boolean[] replaying;
    private final boolean[] holdsTransferSlot;
    private final double[] baselineRemainingKib;
    private final int[] resyncBuffer;
    private final long[] restartNotBefore;
    private final double[] drainCredit;
    private int activeTransfers;

    private final Map<String, Long> queueHighWater = new LinkedHashMap<>();
    private long perObserverStreamHighWater;
    private long rollingChecksum = 0xCBF29CE484222325L;
    private long accumulator = 1;

    // Per-tick deltas. Work is computed from these rather than from cumulative
    // counters, so a long run cannot inflate a single tick's kernel size.
    private long tickDirtyExamined;
    private long tickPayloads;
    private long tickCommands;
    private long tickPlans;
    private long tickCommitUnits;

    public WorkloadProbe(Spec spec, Fixture fixture, Spec.Workload workload, Options options) {
        this.spec = spec;
        this.fixture = fixture;
        this.workload = workload;
        this.options = options;
        this.ships = fixture.ships().size();
        this.observers = fixture.observers().size();
        this.ticksPerSecond = (int) spec.policyDouble("ticks-per-second", 20);
        this.cadenceRefreshTicks = (int) spec.policyDouble("cadence-refresh-ticks", 100);

        String tierId = fixture.tierId();
        this.structureCap = capacity("voidcraft.queue.structure-events", tierId);
        this.desiredCap = capacity("voidcraft.queue.command.desired-state", tierId);
        this.actionCap = capacity("voidcraft.queue.command.action", tierId);
        this.pendingCap = capacity("voidcraft.queue.topology.pending", tierId);
        this.completionCap = capacity("voidcraft.queue.topology.completion", tierId);
        this.interactionCap = capacity("voidcraft.queue.interaction.pending", tierId);
        int declaredResyncCap = capacity("voidcraft.queue.replication.resync-buffer", tierId);
        this.resyncBufferCap = options.resyncBufferOverride() > 0
                ? options.resyncBufferOverride() : declaredResyncCap;

        Spec.CommandBudget command = spec.commands().get(tierId);
        this.validationBudget = command == null ? 64 : command.validationBudget();
        Spec.TopologyBudget topology = spec.topology().get(tierId);
        this.workers = topology == null ? 1 : topology.workers();
        this.dirtyExamineBudget = topology == null ? 32 : topology.dirtyRegionsPerTick();
        int wallMs = topology == null ? 8 : topology.jobWallMs();
        // A worker can run several bounded jobs inside one 50 ms tick window, so
        // throughput is workers times the number of job budgets that fit in a tick.
        // A job scheduled this tick still cannot publish before the next P4.
        double tickMs = 1000.0 / ticksPerSecond;
        this.jobsPerTick = Math.max(1, workers * (int) Math.floor(tickMs / Math.max(1, wallMs)));
        Spec.MutationBudget mutation = spec.mutationBudgets().get(tierId);
        this.commitUnitsPerTick = mutation == null ? 64 : mutation.commitUnitsPerTick();
        this.maxPlanUnits = mutation == null ? 96 : mutation.maxPlanUnits();

        this.resyncReplayPerTick = (int) spec.policyDouble("resync-replay-per-tick", 64);
        this.resyncMinIntervalTicks = Math.round(spec.policyDouble("resync-min-interval-s", 10)
                * ticksPerSecond);
        this.concurrentTransfers = (int) spec.policyDouble("snapshot-concurrent-transfers", 4);
        this.snapshotChunkKib = spec.policyDouble("snapshot-chunk-kib", 8);
        this.snapshotChunksPerTick = spec.policyDouble("snapshot-chunks-per-tick", 1);
        Spec.SnapshotBudget snapshot = spec.snapshot().get(tierId);
        this.snapshotBytesKib = snapshot == null ? 128 : snapshot.bytesKib();
        Spec.NetworkBudget network = spec.network().get(tierId);
        double meanKibSecond = network == null ? 8 : network.meanKibSecond();
        this.meanBytesPerObserverTick = meanKibSecond * 1024.0 / ticksPerSecond;

        this.streamClasses = new ArrayList<>(spec.streamClasses().values());
        this.streamCapacity = new int[streamClasses.size()];
        for (int index = 0; index < streamClasses.size(); index++) {
            streamCapacity[index] = capacity("voidcraft.queue.replication."
                    + streamClasses.get(index).id(), tierId);
        }

        this.commitsByShip = new long[Math.max(1, ships)];
        this.dirtyRegions = new int[Math.max(1, ships)];
        this.structureQueue = new int[Math.max(1, ships)];
        this.shipChanged = new boolean[Math.max(1, ships)];
        this.shipCommandApplied = new boolean[Math.max(1, ships)];
        this.shipCommitted = new boolean[Math.max(1, ships)];
        this.shipTopologyScheduled = new boolean[Math.max(1, ships)];
        this.observerSubscribed = new boolean[Math.max(1, observers)];
        this.desiredQueue = new int[Math.max(1, observers)];
        this.actionQueue = new int[Math.max(1, observers)];
        this.streamQueue = new int[Math.max(1, observers)][streamClasses.size()];
        this.resyncing = new boolean[Math.max(1, observers)];
        this.replaying = new boolean[Math.max(1, observers)];
        this.holdsTransferSlot = new boolean[Math.max(1, observers)];
        this.baselineRemainingKib = new double[Math.max(1, observers)];
        this.resyncBuffer = new int[Math.max(1, observers)];
        this.restartNotBefore = new long[Math.max(1, observers)];
        this.drainCredit = new double[Math.max(1, observers)];
    }

    private int capacity(String queueId, String tierId) {
        Integer value = spec.capacity(queueId, tierId);
        if (value == null || value <= 0) {
            throw new IllegalStateException("no positive capacity declared for " + queueId
                    + " at tier " + tierId);
        }
        return value;
    }

    public Result run() {
        SampleStore samples = new SampleStore(
                (int) spec.samplingLong("raw-sample-max", 200000),
                (int) spec.samplingLong("reservoir-size", 65536),
                spec.samplingDouble("histogram-min-us", 10),
                spec.samplingDouble("histogram-max-us", 2000000),
                (int) spec.samplingLong("histogram-buckets", 4096),
                options.reservoirSeed());
        Counters counters = new Counters();

        // Warm-up replays the same event stream the measured run will use, then
        // the model state is reset. Warm-up exists to warm the JIT, not to leave
        // the measured run holding queues it never filled: without the reset the
        // obligation-conservation identity would be off by whatever the warm-up
        // left behind, and warm-up length would change the correctness checksum.
        for (long tick = 0; tick < options.warmupTicks(); tick++) {
            step(tick, new Counters());
        }
        resetModelState();

        ThreadMXBean threadBean = ManagementFactory.getThreadMXBean();
        com.sun.management.ThreadMXBean allocationBean =
                threadBean instanceof com.sun.management.ThreadMXBean sunBean
                        && sunBean.isThreadAllocatedMemorySupported() ? sunBean : null;
        if (allocationBean == null) {
            throw new IllegalStateException("this JDK does not expose per-thread allocation counters;"
                    + " the approved report schema requires an allocation figure with a named source");
        }
        allocationBean.setThreadAllocatedMemoryEnabled(true);
        long allocationBefore = allocationBean.getCurrentThreadAllocatedBytes();

        for (long tick = 0; tick < options.measureTicks(); tick++) {
            long start = System.nanoTime();
            step(tick, counters);
            samples.record(System.nanoTime() - start);
        }

        long allocated = allocationBean.getCurrentThreadAllocatedBytes() - allocationBefore;
        counters.dirtyRegionsOutstanding = 0;
        for (int dirty : dirtyRegions) {
            counters.dirtyRegionsOutstanding += dirty;
        }

        Map<String, Long> snapshot = counters.snapshot();
        StringBuilder digestSource = new StringBuilder();
        digestSource.append("fixture=").append(fixture.digest()).append('\n');
        digestSource.append("workload=").append(workload.id()).append('\n');
        digestSource.append("measureTicks=").append(options.measureTicks()).append('\n');
        digestSource.append("slowObservers=").append(options.slowObserverCount())
                .append('/').append(options.slowObserverDrainFraction()).append('\n');
        digestSource.append("lateJoinTick=").append(options.lateJoinTick()).append('\n');
        digestSource.append("burst=").append(options.burstStartTick()).append('/')
                .append(options.burstTicks()).append('/').append(options.burstMultiplier()).append('\n');
        digestSource.append("rolling=").append(Long.toUnsignedString(rollingChecksum, 16)).append('\n');
        digestSource.append("accumulator=").append(Long.toUnsignedString(accumulator, 16)).append('\n');
        for (Map.Entry<String, Long> entry : snapshot.entrySet()) {
            digestSource.append(entry.getKey()).append('=').append(entry.getValue()).append('\n');
        }

        StringBuilder authoritative = new StringBuilder();
        authoritative.append("fixture=").append(fixture.digest()).append('\n');
        authoritative.append("workload=").append(workload.id()).append('\n');
        authoritative.append("measureTicks=").append(options.measureTicks()).append('\n');
        for (String key : AUTHORITATIVE_COUNTERS) {
            authoritative.append(key).append('=').append(snapshot.get(key)).append('\n');
        }

        List<Long> commits = new ArrayList<>(ships);
        for (int ship = 0; ship < ships; ship++) {
            commits.add(commitsByShip[ship]);
        }

        return new Result(fixture, workload.id(), options, samples, counters, allocated,
                "com.sun.management.ThreadMXBean.getCurrentThreadAllocatedBytes",
                new LinkedHashMap<>(queueHighWater), perObserverStreamHighWater, commits,
                Digest.ofText(digestSource.toString()),
                Digest.ofText(authoritative.toString()));
    }

    private void resetModelState() {
        java.util.Arrays.fill(commitsByShip, 0);
        java.util.Arrays.fill(dirtyRegions, 0);
        java.util.Arrays.fill(structureQueue, 0);
        java.util.Arrays.fill(shipChanged, false);
        java.util.Arrays.fill(shipCommandApplied, false);
        java.util.Arrays.fill(shipCommitted, false);
        java.util.Arrays.fill(shipTopologyScheduled, false);
        java.util.Arrays.fill(observerSubscribed, false);
        java.util.Arrays.fill(desiredQueue, 0);
        java.util.Arrays.fill(actionQueue, 0);
        java.util.Arrays.fill(resyncing, false);
        java.util.Arrays.fill(replaying, false);
        java.util.Arrays.fill(holdsTransferSlot, false);
        java.util.Arrays.fill(baselineRemainingKib, 0);
        java.util.Arrays.fill(resyncBuffer, 0);
        java.util.Arrays.fill(restartNotBefore, Long.MIN_VALUE);
        java.util.Arrays.fill(drainCredit, 0);
        for (int[] queues : streamQueue) {
            java.util.Arrays.fill(queues, 0);
        }
        deferredPlans.clear();
        pendingJobs = 0;
        completionQueue = 0;
        activeTransfers = 0;
        queueHighWater.clear();
        perObserverStreamHighWater = 0;
        rollingChecksum = 0xCBF29CE484222325L;
        accumulator = 1;
        tickDirtyExamined = 0;
        tickPayloads = 0;
        tickCommands = 0;
        tickPlans = 0;
        tickCommitUnits = 0;
    }

    private void step(long tick, Counters counters) {
        counters.ticks++;
        SplitMix64 random = new SplitMix64(fixture.derivedSeed() ^ (tick * 0x9E3779B97F4A7C15L));
        java.util.Arrays.fill(shipChanged, false);
        java.util.Arrays.fill(shipCommandApplied, false);
        java.util.Arrays.fill(shipCommitted, false);
        java.util.Arrays.fill(shipTopologyScheduled, false);

        double burst = tick >= options.burstStartTick()
                && options.burstStartTick() >= 0
                && tick < options.burstStartTick() + options.burstTicks()
                ? options.burstMultiplier() : 1.0;

        applyStructureEvents(random, counters, tick, burst);
        ingestCommands(random, counters, tick);
        publishTopology(counters, tick);
        resolveAndCommit(random, counters, tick, burst);
        long solved = solve(counters, tick);
        deriveReplication(random, counters, tick);

        long work = tickWork(solved);
        counters.workUnits += work;
        accumulator = kernel(accumulator, work * KERNEL_SCALE);
        rollingChecksum = fold(rollingChecksum, tick);
        rollingChecksum = fold(rollingChecksum, solved);
        rollingChecksum = fold(rollingChecksum, work);
        rollingChecksum = fold(rollingChecksum, accumulator);
    }

    private long tickWork(long solved) {
        return ships * LIFECYCLE_UNITS_PER_SHIP
                + solved * 4
                + tickDirtyExamined * 8
                + tickPayloads * 3
                + tickCommands * 2
                + tickPlans * 6
                + tickCommitUnits;
    }

    private void applyStructureEvents(SplitMix64 random, Counters counters, long tick, double burst) {
        int offered = draw(random, workload.editsPerThousand() / 1000.0 * ships * burst);
        counters.structureEventsOffered += offered;
        for (int index = 0; index < offered; index++) {
            int ship = ships == 0 ? 0 : random.nextInt(ships);
            if (structureQueue[ship] < structureCap) {
                structureQueue[ship]++;
                highWater("voidcraft.queue.structure-events", structureQueue[ship]);
            } else {
                counters.structureEventsRejected++;
            }
        }
        int examined = 0;
        for (int offset = 0; offset < ships && examined < dirtyExamineBudget; offset++) {
            int ship = (int) ((tick + offset) % Math.max(1, ships));
            while (structureQueue[ship] > 0 && examined < dirtyExamineBudget) {
                structureQueue[ship]--;
                examined++;
                counters.structureEventsApplied++;
                int marked = 1 + (int) (tick + ship) % 3;
                dirtyRegions[ship] += marked;
                counters.dirtyRegionsMarked += marked;
                shipChanged[ship] = true;
            }
        }
    }

    private void ingestCommands(SplitMix64 random, Counters counters, long tick) {
        int offered = draw(random,
                workload.commandsPerObserverSecond() * observers / (double) ticksPerSecond);
        counters.commandsOffered += offered;
        for (int index = 0; index < offered; index++) {
            int session = observers == 0 ? 0 : (int) ((tick + index) % observers);
            boolean desiredState = random.nextInt(2) == 0;
            if (desiredState) {
                if (desiredQueue[session] >= desiredCap) {
                    counters.commandsCoalesced++;
                } else {
                    desiredQueue[session]++;
                    highWater("voidcraft.queue.command.desired-state", desiredQueue[session]);
                }
            } else {
                if (actionQueue[session] >= actionCap) {
                    counters.commandsRejected++;
                } else {
                    actionQueue[session]++;
                    highWater("voidcraft.queue.command.action", actionQueue[session]);
                }
            }
        }
        int validated = 0;
        for (int offset = 0; offset < observers && validated < validationBudget; offset++) {
            int session = (int) ((tick + offset) % Math.max(1, observers));
            while (validated < validationBudget && (desiredQueue[session] > 0 || actionQueue[session] > 0)) {
                if (desiredQueue[session] > 0) {
                    desiredQueue[session]--;
                } else {
                    actionQueue[session]--;
                }
                validated++;
                counters.commandsValidated++;
                Fixture.Observer observer = fixture.observers().get(session);
                if (observer.shipIndex() >= 0) {
                    shipChanged[observer.shipIndex()] = true;
                    shipCommandApplied[observer.shipIndex()] = true;
                }
            }
        }
        highWater("voidcraft.queue.command.acknowledgement", validated);
        tickCommands = validated;
    }

    private void publishTopology(Counters counters, long tick) {
        // P4 publishes completed jobs first, then schedules work for dirty regions.
        counters.topologyJobsCompleted += completionQueue;
        completionQueue = 0;

        int examined = 0;
        for (int offset = 0; offset < ships && examined < dirtyExamineBudget; offset++) {
            int ship = (int) ((tick + offset) % Math.max(1, ships));
            while (dirtyRegions[ship] > 0 && examined < dirtyExamineBudget) {
                examined++;
                if (pendingJobs < pendingCap) {
                    pendingJobs++;
                    dirtyRegions[ship]--;
                    counters.topologyJobsScheduled++;
                    shipTopologyScheduled[ship] = true;
                    highWater("voidcraft.queue.topology.pending", pendingJobs);
                } else {
                    // The obligation is returned: the region stays dirty. Nothing is dropped.
                    counters.topologyObligationsReturned++;
                    break;
                }
            }
        }
        counters.dirtyRegionsExamined += examined;
        tickDirtyExamined = examined;

        int ran = Math.min(pendingJobs, jobsPerTick);
        for (int index = 0; index < ran; index++) {
            pendingJobs--;
            if (completionQueue < completionCap) {
                completionQueue++;
                highWater("voidcraft.queue.topology.completion", completionQueue);
            } else {
                // ADR-0002: the completion queue is constructed large enough for
                // every pending and running job, so a refusal here contradicts the
                // capacity arithmetic. It is counted rather than swallowed.
                counters.topologyCompletionRefusals++;
            }
        }
    }

    private void resolveAndCommit(SplitMix64 random, Counters counters, long tick, double burst) {
        int offered = draw(random, workload.damagePerThousand() / 1000.0 * ships * burst);
        counters.plansOffered += offered;
        for (int index = 0; index < offered; index++) {
            if (deferredPlans.size() >= interactionCap) {
                counters.plansRejected++;
                continue;
            }
            int ship = ships == 0 ? 0 : random.nextInt(ships);
            deferredPlans.addLast(new long[] {ship, planUnits(random)});
            highWater("voidcraft.queue.interaction.pending", deferredPlans.size());
        }

        int remaining = commitUnitsPerTick;
        boolean exhausted = false;
        boolean first = true;
        long committedUnits = 0;
        long committedPlans = 0;
        // Admission rotates over each ship's index in the sorted active set, so a
        // ship taking a large interaction every tick cannot starve the ones behind it.
        int rotation = ships == 0 ? 0 : (int) (tick % ships);
        List<long[]> ordered = new ArrayList<>(deferredPlans);
        ordered.sort((left, right) -> {
            int leftRank = rank((int) left[0], rotation);
            int rightRank = rank((int) right[0], rotation);
            return leftRank != rightRank ? Integer.compare(leftRank, rightRank) : 0;
        });
        deferredPlans.clear();
        for (long[] plan : ordered) {
            int units = (int) plan[1];
            if (!exhausted && (first || units <= remaining)) {
                if (units > remaining) {
                    counters.plansOverBudgetAdmitted++;
                    exhausted = true;
                }
                remaining -= units;
                committedUnits += units;
                committedPlans++;
                counters.plansCommitted++;
                counters.commitUnitsCommitted += units;
                int ship = (int) plan[0];
                commitsByShip[ship]++;
                shipChanged[ship] = true;
                shipCommitted[ship] = true;
                dirtyRegions[ship]++;
                counters.dirtyRegionsMarked++;
                first = false;
                if (remaining <= 0) {
                    exhausted = true;
                }
            } else {
                exhausted = true;
                deferredPlans.addLast(plan);
                counters.plansDeferred++;
            }
        }
        tickPlans = committedPlans;
        tickCommitUnits = committedUnits;
    }

    /**
     * Plan size is heavily skewed small with a rare large tail.
     *
     * <p>The declared {@code max-plan-units} is a worst case, not a typical hit:
     * most impacts change a handful of blocks and components, a minority change
     * tens, and a rare one approaches the maximum. Drawing uniformly up to the
     * maximum would make the average interaction larger than a whole tick's
     * commit budget, which would put every canonical workload permanently in
     * backpressure and make the budget arithmetic meaningless. The rare large
     * plan is what exercises ADR-0002's forward-progress guarantee.</p>
     */
    private int planUnits(SplitMix64 random) {
        double roll = random.nextDouble();
        if (roll < 0.80) {
            return 1 + random.nextInt(Math.max(1, maxPlanUnits / 48));
        }
        if (roll < 0.95) {
            return 1 + random.nextInt(Math.max(1, maxPlanUnits / 8));
        }
        return 1 + random.nextInt(maxPlanUnits);
    }

    private int rank(int shipIndex, int rotation) {
        return ships == 0 ? 0 : Math.floorMod(shipIndex - rotation, ships);
    }

    private long solve(Counters counters, long tick) {
        long solved = 0;
        boolean cadence = cadenceRefreshTicks > 0 && tick % cadenceRefreshTicks == 0;
        if (cadence) {
            counters.cadenceRefreshes++;
        }
        for (int ship = 0; ship < ships; ship++) {
            boolean pending = dirtyRegions[ship] > 0 || structureQueue[ship] > 0;
            if (shipChanged[ship] || pending || cadence) {
                solved += fixture.ships().get(ship).activeSystems();
            }
        }
        counters.activeSystemsSolved += solved;
        return solved;
    }

    private void deriveReplication(SplitMix64 random, Counters counters, long tick) {
        if (options.lateJoinTick() >= 0 && tick == options.lateJoinTick() && observers > 0) {
            beginResync(counters, 0);
        }
        long payloads = 0;
        for (int observer = 0; observer < observers; observer++) {
            Fixture.Observer record = fixture.observers().get(observer);
            boolean changed = record.shipIndex() >= 0 && shipChanged[record.shipIndex()];
            if (resyncing[observer]) {
                advanceResync(counters, observer, tick);
            }
            if (!changed && !resyncing[observer]) {
                counters.observersSkippedUnchanged++;
                continue;
            }
            payloads++;
            counters.payloadsBuilt++;
            if (resyncing[observer]) {
                counters.bytesEnqueued += Math.round(meanBytesPerObserverTick);
                if (replaying[observer]) {
                    counters.replayingTicks++;
                }
                if (tick < restartNotBefore[observer]) {
                    // The baseline was abandoned and the replacement has not
                    // started. There is nothing for a delta to be buffered
                    // *behind*, and the coming baseline supersedes it anyway, so
                    // it is dropped rather than filling the buffer and triggering
                    // another restart on the very next tick.
                    continue;
                }
                if (resyncBuffer[observer] < resyncBufferCap) {
                    // A delta derived during replay joins the back of the buffer,
                    // so delivery order is derivation order and an older buffered
                    // delta can never overwrite a newer live one.
                    resyncBuffer[observer]++;
                } else {
                    // Overflow abandons and restarts the baseline rather than
                    // growing. The restart is rate limited: ADR-0003's
                    // resync-min-interval-s bounds how often one observer may
                    // restart, so an overflowing transfer cannot thrash.
                    counters.resyncBaselineRestarts++;
                    resyncBuffer[observer] = 0;
                    baselineRemainingKib[observer] = snapshotBytesKib;
                    replaying[observer] = false;
                    restartNotBefore[observer] = tick + resyncMinIntervalTicks;
                    if (holdsTransferSlot[observer]) {
                        holdsTransferSlot[observer] = false;
                        activeTransfers = Math.max(0, activeTransfers - 1);
                    }
                }
                continue;
            }
            observerSubscribed[observer] = true;
            enqueueStreams(counters, observer, record.shipIndex(), tick);
            drainStreams(counters, observer);
        }
        tickPayloads = payloads;
    }

    /**
     * Each stream class has its own production rate, because that is what makes
     * the classes different. Transforms change whenever the ship is active;
     * durable aggregates change when a command applied or a plan committed; a
     * causal event exists only when something committed; a topology summary only
     * when topology was republished; sensor knowledge on its scan cadence; and a
     * lifecycle snapshot only when an observer subscribes. Producing one message
     * per class per tick would make the six queues fill at the same rate and
     * would prove nothing about their different policies.
     */
    private boolean produces(String streamClassId, int shipIndex, boolean subscribing, long tick) {
        boolean active = shipIndex >= 0 && shipChanged[shipIndex];
        return switch (streamClassId) {
            case "lifecycle-snapshot" -> subscribing;
            case "high-rate-presentation" -> active;
            case "durable-delta" -> shipIndex >= 0
                    && (shipCommandApplied[shipIndex] || shipCommitted[shipIndex]);
            case "causal-event" -> shipIndex >= 0 && shipCommitted[shipIndex];
            case "topology-summary" -> shipIndex >= 0 && shipTopologyScheduled[shipIndex];
            case "sensor-knowledge" -> active && tick % SENSOR_CADENCE_TICKS == 0;
            default -> active;
        };
    }

    private void enqueueStreams(Counters counters, int observer, int shipIndex, long tick) {
        if (resyncing[observer]) {
            // Structurally unreachable: the caller buffers instead. Counted rather
            // than silently tolerated, and asserted to stay zero by the scenarios.
            counters.liveEnqueueWhileResyncing++;
            return;
        }
        boolean subscribing = !observerSubscribed[observer];
        for (int index = 0; index < streamClasses.size(); index++) {
            Spec.StreamClass streamClass = streamClasses.get(index);
            if (!produces(streamClass.id(), shipIndex, subscribing, tick)) {
                continue;
            }
            counters.bytesEnqueued += bytesFor(index);
            int occupancy = streamQueue[observer][index];
            if (occupancy < streamCapacity[index]) {
                streamQueue[observer][index] = occupancy + 1;
                perObserverStreamHighWater = Math.max(perObserverStreamHighWater, occupancy + 1L);
                highWater("voidcraft.queue.replication." + streamClass.id(), occupancy + 1);
                continue;
            }
            switch (streamClass.overflow()) {
                case "COALESCE" -> counters.streamCoalesced++;
                case "DROP_OLDEST" -> counters.streamDropped++;
                case "REJECT_NEW" -> {
                    counters.streamRejected++;
                    if (!resyncing[observer]) {
                        beginResync(counters, observer);
                    }
                }
                default -> throw new IllegalStateException("unknown overflow policy: "
                        + streamClass.overflow());
            }
        }
    }

    private void drainStreams(Counters counters, int observer) {
        double fraction = observer < options.slowObserverCount()
                ? options.slowObserverDrainFraction() : 1.0;
        drainCredit[observer] += fraction;
        while (drainCredit[observer] >= 1.0) {
            drainCredit[observer] -= 1.0;
            boolean drainedAny = false;
            for (int index = 0; index < streamClasses.size(); index++) {
                if (streamQueue[observer][index] > 0) {
                    streamQueue[observer][index]--;
                    counters.bytesDelivered += bytesFor(index);
                    drainedAny = true;
                }
            }
            if (!drainedAny) {
                break;
            }
        }
    }

    /**
     * Flags an observer for resync.
     *
     * <p>The flag is unconditional. Concurrency limits the number of baseline
     * <em>transfers</em> in flight, not the number of observers that may be
     * <em>known to need one</em>: an earlier version returned early when every
     * transfer slot was busy, which meant a refused causal event left the
     * observer unflagged and believing nothing had happened — the exact failure
     * ADR-0002 D6 forbids. An observer with no slot yet waits, counted, and
     * takes one as soon as it frees.</p>
     */
    private void beginResync(Counters counters, int observer) {
        if (resyncing[observer]) {
            return;
        }
        resyncing[observer] = true;
        replaying[observer] = false;
        holdsTransferSlot[observer] = false;
        baselineRemainingKib[observer] = snapshotBytesKib;
        resyncBuffer[observer] = 0;
        restartNotBefore[observer] = Long.MIN_VALUE;
        counters.resyncFlags++;
        for (int index = 0; index < streamClasses.size(); index++) {
            streamQueue[observer][index] = 0;
        }
    }

    private void advanceResync(Counters counters, int observer, long tick) {
        if (tick < restartNotBefore[observer]) {
            counters.resyncRestartWait++;
            return;
        }
        if (!holdsTransferSlot[observer]) {
            if (activeTransfers >= concurrentTransfers) {
                counters.resyncWaitingForSlot++;
                return;
            }
            activeTransfers++;
            holdsTransferSlot[observer] = true;
        }
        if (baselineRemainingKib[observer] > 0) {
            baselineRemainingKib[observer] -= snapshotChunkKib * snapshotChunksPerTick;
            if (baselineRemainingKib[observer] <= 0) {
                baselineRemainingKib[observer] = 0;
                replaying[observer] = true;
            }
            return;
        }
        // The observer stays in the replaying state until the buffer has fully
        // drained, so an older buffered delta can never overwrite a newer live one.
        int replay = Math.min(resyncReplayPerTick, resyncBuffer[observer]);
        resyncBuffer[observer] -= replay;
        if (resyncBuffer[observer] == 0) {
            resyncing[observer] = false;
            replaying[observer] = false;
            holdsTransferSlot[observer] = false;
            activeTransfers = Math.max(0, activeTransfers - 1);
            counters.resyncCompleted++;
        }
    }

    /** One message on a stream class carries that class's approved share of the per-observer budget. */
    private long bytesFor(int streamIndex) {
        return Math.round(meanBytesPerObserverTick
                * streamClasses.get(streamIndex).byteSharePct() / 100.0);
    }

    private void highWater(String queueId, long occupancy) {
        queueHighWater.merge(queueId, occupancy, Math::max);
    }

    private static int draw(SplitMix64 random, double expected) {
        if (expected <= 0) {
            return 0;
        }
        int whole = (int) Math.floor(expected);
        return random.nextDouble() < expected - whole ? whole + 1 : whole;
    }

    private static long fold(long checksum, long value) {
        long result = checksum ^ value;
        result *= 0x100000001B3L;
        return result ^ (result >>> 29);
    }

    /**
     * Bounded deterministic arithmetic whose iteration count is the tick's work
     * unit total. Its result feeds the correctness checksum so it cannot be
     * optimised away, and its cost per unit is arbitrary: this measures the
     * instrument, not Voidcraft.
     */
    private static long kernel(long seed, long iterations) {
        long value = seed;
        for (long index = 0; index < iterations; index++) {
            value += index;
            value ^= value << 13;
            value ^= value >>> 7;
            value ^= value << 17;
        }
        return value;
    }

    /** Human-readable one-line summary used in traces. */
    public static String summarise(Result result) {
        return String.format(Locale.ROOT,
                "tier=%s workload=%s ticks=%d p50us=%d p95us=%d p99us=%d maxus=%d allocKiBTick=%.2f checksum=%s",
                result.fixture().tierId(), result.workloadId(), result.counters().ticks,
                result.samples().histogramPercentileNanos(50) / 1000,
                result.samples().histogramPercentileNanos(95) / 1000,
                result.samples().histogramPercentileNanos(99) / 1000,
                result.samples().maximumNanos() / 1000,
                result.allocatedBytes() / 1024.0 / Math.max(1, result.counters().ticks),
                result.correctnessChecksum().substring(0, 16));
    }
}
