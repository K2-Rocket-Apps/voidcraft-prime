package dev.voidcraft.verification.issue2.tick;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The game-thread to physics-thread bridge from ADR-0002, Decision D3.
 *
 * <p>Two mailboxes exist. Actuator command frames travel outward through a
 * single latest-wins slot per ship, so the queue is bounded by ship count
 * rather than by tick rate. Physics result frames travel inward through a small
 * bounded ring per ship. Nothing but an immutable record crosses either way, and
 * every frame carries the ship epoch it was produced under.</p>
 *
 * <p><strong>This model is single threaded on purpose.</strong> It proves the
 * ordering, staleness and ownership rules; it does not and cannot prove the Java
 * memory model. ADR-0002 Decision D3 states the concurrency primitives a real
 * implementation must use, and Issue #7 owns the concurrency tests.</p>
 *
 * <p>Revision 2 fixed three review findings: the out-of-order watermark is now
 * scoped to a ship epoch so a backend that restarts its tick index cannot starve
 * a reloaded ship forever, an implausible forward jump can no longer poison the
 * watermark, and outbound frames are validated for finiteness rather than only
 * inbound ones.</p>
 *
 * <p>Revision 6 keeps one watermark per ship and clears it at the lifecycle
 * fence. A renumbering reset now requires every rejected index to be strictly
 * greater than the immediately previous rejected index, and clamps the
 * replacement watermark just below the first index in that run. Alternating
 * stale indices therefore cannot manufacture a reset or rewind kinematics.</p>
 */
public final class PhysicsBridge {

    /** Game thread to physics thread. Published in the final phase only. */
    public record ActuatorFrame(long shipId,
                                long shipEpoch,
                                long frameVersion,
                                long sourceTick,
                                long actuatorGeneration,
                                List<Double> forceInModel) {
    }

    /** Physics thread to game thread. Consumed in the physics ingest phase only. */
    public record ResultFrame(long shipId,
                              long shipEpoch,
                              long frameVersion,
                              long physTickIndex,
                              long actuatorGeneration,
                              double positionX,
                              double velocityX) {
    }

    public enum Rejection {
        SERVER_QUIESCING,
        SHIP_NOT_ACTIVE,
        EPOCH_MISMATCH,
        OUT_OF_ORDER,
        IMPLAUSIBLE_TICK_INDEX,
        ACTUATOR_GENERATION_STALE,
        NON_FINITE_VALUE
    }

    public record Ingest(List<ResultFrame> accepted, List<String> rejected) {
    }

    private static final int RESULT_RING_CAPACITY = 4;

    /**
     * A physics backend may legitimately run several steps between two server
     * ticks, but it cannot legitimately jump by more than this. A frame beyond
     * it is treated as corrupt rather than allowed to poison the watermark.
     */
    private static final long MAX_PHYS_TICK_JUMP = 4096L;

    /**
     * An absolute sanity ceiling applied to <em>every</em> frame including the
     * first of an incarnation. Revision 2 guarded the jump rule on "we have seen
     * a previous frame", which disabled it at the only moment a single frame
     * could set the watermark arbitrarily high; a review reproduced permanent
     * silent kinematics starvation from one frame carrying 2^62.
     */
    private static final long MAX_PLAUSIBLE_PHYS_TICK_INDEX = 1L << 40;

    /**
     * ADR-0001 leaves VS tick-index semantics unmeasured, so no absolute rule
     * can be certain. After this many consecutive out-of-order rejections for a
     * ship the watermark is assumed poisoned and reset, which makes the bridge
     * self-healing for any numbering the backend actually uses. Issue #11 owns
     * the measurement that would let this be tightened.
     */
    private static final int OUT_OF_ORDER_RESET_THRESHOLD = 8;

    private final Map<Long, ActuatorFrame> commandSlots = new TreeMap<>();
    private final Map<Long, BoundedQueue<ResultFrame>> resultRings = new TreeMap<>();
    /** One watermark per ship; the lifecycle fence clears it on every incarnation change. */
    private final Map<Long, Long> lastAcceptedPhysTick = new LinkedHashMap<>();
    private final Map<Long, Long> lastPublishedFrameVersion = new TreeMap<>();
    private record Streak(int count, long firstIndex, long lastIndex) {
    }

    private final Map<Long, Streak> outOfOrderStreaks = new TreeMap<>();
    private final Map<Rejection, Long> rejectionCounts = new TreeMap<>();
    private long commandFramesPublished;
    private long commandFramesSuperseded;
    private long resultFramesSuperseded;
    private long watermarkResets;

    public void publishCommandFrame(TickEngine engine, ActuatorFrame frame) {
        engine.requirePhase("publishing an actuator frame", Phase.P10_PERSIST_AND_PUBLISH);
        if (engine.quiescing()) {
            throw new SpecViolation("actuator frame for ship " + frame.shipId()
                    + " published while the server is quiescing");
        }
        Immutability.assertCrossThreadSafe("ActuatorFrame", frame);
        for (Double component : frame.forceInModel()) {
            if (component == null || !Double.isFinite(component)) {
                throw new SpecViolation("actuator frame for ship " + frame.shipId()
                        + " carries a non-finite force component; the game thread must never hand the "
                        + "physics backend a value it cannot integrate");
            }
        }
        long previousVersion = lastPublishedFrameVersion.getOrDefault(frame.shipId(), 0L);
        if (frame.frameVersion() <= previousVersion) {
            throw new SpecViolation("actuator frame version " + frame.frameVersion() + " for ship "
                    + frame.shipId() + " is not newer than " + previousVersion
                    + "; frame versions must increase monotonically per ship");
        }
        lastPublishedFrameVersion.put(frame.shipId(), frame.frameVersion());

        ActuatorFrame previous = commandSlots.put(frame.shipId(), frame);
        commandFramesPublished++;
        if (previous != null) {
            commandFramesSuperseded++;
        }
        engine.record("PHYSICS_COMMAND_PUBLISHED", "ship=" + frame.shipId()
                + " frameVersion=" + frame.frameVersion() + " epoch=" + frame.shipEpoch()
                + (previous == null ? "" : " superseded=" + previous.frameVersion()));
    }

    /** Part of the lifecycle fence: stop giving the physics thread new work. */
    public void fenceShip(TickEngine engine, long shipId) {
        commandSlots.remove(shipId);
        BoundedQueue<ResultFrame> ring = resultRings.get(shipId);
        int discarded = ring == null ? 0 : ring.drain().size();
        lastAcceptedPhysTick.remove(shipId);
        lastPublishedFrameVersion.remove(shipId);
        outOfOrderStreaks.remove(shipId);
        resultRings.remove(shipId);
        engine.record("PHYSICS_FENCED", "ship=" + shipId + " discardedResults=" + discarded);
    }

    /**
     * Simulates one physics step on the Valkyrien Skies listener thread. The step
     * reads only the immutable command slot and writes only an immutable result;
     * it never touches authoritative state, so this method deliberately receives
     * neither the state nor the engine phase.
     */
    public void physicsStep(long shipId, long physTickIndex, double positionX, double velocityX) {
        ActuatorFrame command = commandSlots.get(shipId);
        if (command == null) {
            return;
        }
        ResultFrame result = new ResultFrame(shipId, command.shipEpoch(), command.frameVersion(),
                physTickIndex, command.actuatorGeneration(), positionX, velocityX);
        Immutability.assertCrossThreadSafe("ResultFrame", result);
        ring(shipId).offer(result);
    }

    /** Drops every per-ship structure after the ship is retired. */
    public void releaseShip(TickEngine engine, long shipId) {
        engine.requirePhase("releasing physics state", Phase.P10_PERSIST_AND_PUBLISH);
        commandSlots.remove(shipId);
        resultRings.remove(shipId);
        lastAcceptedPhysTick.remove(shipId);
        outOfOrderStreaks.remove(shipId);
        lastPublishedFrameVersion.remove(shipId);
        engine.record("PHYSICS_RELEASED", "ship=" + shipId);
    }

    /** Injects a frame the physics thread produced under an older incarnation. */
    public void injectLateResult(ResultFrame frame) {
        Immutability.assertCrossThreadSafe("ResultFrame", frame);
        ring(frame.shipId()).offer(frame);
    }

    /**
     * Drains every ship's result ring and applies the rejection rules. Only the
     * newest surviving frame per ship is handed to the domain.
     */
    public Ingest ingest(TickEngine engine, LifecycleRegistry lifecycle, Map<Long, Long> actuatorGenerations) {
        engine.requirePhase("ingesting physics results", Phase.P1_INGEST_PHYSICS_RESULTS);
        List<ResultFrame> accepted = new ArrayList<>();
        List<String> rejected = new ArrayList<>();

        for (Map.Entry<Long, BoundedQueue<ResultFrame>> entry : resultRings.entrySet()) {
            long shipId = entry.getKey();
            ResultFrame newest = null;
            int surviving = 0;
            for (ResultFrame frame : entry.getValue().drain()) {
                Rejection reason = evaluate(engine, lifecycle, actuatorGenerations, frame);
                if (reason != null) {
                    rejectionCounts.merge(reason, 1L, Long::sum);
                    String detail = "ship=" + shipId + " frameVersion=" + frame.frameVersion()
                            + " physTick=" + frame.physTickIndex() + " reason=" + reason;
                    rejected.add(detail);
                    engine.record("PHYSICS_RESULT_REJECTED", detail);
                    if (reason == Rejection.OUT_OF_ORDER) {
                        noteOutOfOrder(engine, shipId, frame.shipEpoch(), frame.physTickIndex());
                    }
                    continue;
                }
                outOfOrderStreaks.remove(shipId);
                surviving++;
                if (newest == null || frame.physTickIndex() > newest.physTickIndex()) {
                    newest = frame;
                }
            }
            if (newest != null) {
                lastAcceptedPhysTick.put(shipId, newest.physTickIndex());
                resultFramesSuperseded += surviving - 1;
                accepted.add(newest);
                engine.record("PHYSICS_RESULT_ACCEPTED", "ship=" + shipId
                        + " frameVersion=" + newest.frameVersion()
                        + " physTick=" + newest.physTickIndex()
                        + " superseded=" + (surviving - 1));
            }
        }
        return new Ingest(List.copyOf(accepted), List.copyOf(rejected));
    }

    private Rejection evaluate(TickEngine engine,
                               LifecycleRegistry lifecycle,
                               Map<Long, Long> actuatorGenerations,
                               ResultFrame frame) {
        if (engine.quiescing()) {
            return Rejection.SERVER_QUIESCING;
        }
        if (lifecycle.state(frame.shipId()) != LifecycleRegistry.State.ACTIVE) {
            return Rejection.SHIP_NOT_ACTIVE;
        }
        if (frame.shipEpoch() != lifecycle.epoch(frame.shipId())) {
            return Rejection.EPOCH_MISMATCH;
        }
        if (frame.physTickIndex() < 0 || frame.physTickIndex() >= MAX_PLAUSIBLE_PHYS_TICK_INDEX) {
            return Rejection.IMPLAUSIBLE_TICK_INDEX;
        }
        long previous = lastAcceptedPhysTick.getOrDefault(frame.shipId(), -1L);
        if (frame.physTickIndex() <= previous) {
            return Rejection.OUT_OF_ORDER;
        }
        if (previous >= 0 && frame.physTickIndex() - previous > MAX_PHYS_TICK_JUMP) {
            return Rejection.IMPLAUSIBLE_TICK_INDEX;
        }
        long generation = actuatorGenerations.getOrDefault(frame.shipId(), 0L);
        if (frame.actuatorGeneration() < generation) {
            return Rejection.ACTUATOR_GENERATION_STALE;
        }
        if (!Double.isFinite(frame.positionX()) || !Double.isFinite(frame.velocityX())) {
            return Rejection.NON_FINITE_VALUE;
        }
        return null;
    }

    /**
     * Self-healing watermark reset, restricted to the case it exists for.
     *
     * <p>Revision 3 cleared the watermark after any run of out-of-order
     * rejections, which let a repeatedly re-delivered frame wipe a healthy
     * watermark and then be accepted, rewinding kinematics. A backend that has
     * <em>renumbered</em> produces a run of rejections whose indices
     * <em>increase</em>; a duplicate delivery produces a run that does not.
     * Only the first is treated as evidence that the watermark is stale, and
     * the replacement watermark is clamped just below where the run started, so
     * nothing older than the run can be admitted by the reset.</p>
     */
    private void noteOutOfOrder(TickEngine engine, long shipId, long epoch, long physTickIndex) {
        Streak streak = outOfOrderStreaks.get(shipId);
        if (streak == null) {
            outOfOrderStreaks.put(shipId, new Streak(1, physTickIndex, physTickIndex));
            return;
        }
        if (physTickIndex <= streak.lastIndex()) {
            // Strictly compare with the immediately previous rejection. Tracking
            // only the maximum lets 1,2,1,2 look like an increasing run and
            // resets a trusted watermark after alternating replays.
            engine.record("PHYSICS_WATERMARK_HELD", "ship=" + shipId + " epoch=" + epoch
                    + " reason=run-not-strictly-increasing previous=" + streak.lastIndex()
                    + " current=" + physTickIndex);
            outOfOrderStreaks.put(shipId, new Streak(1, physTickIndex, physTickIndex));
            return;
        }
        Streak updated = new Streak(streak.count() + 1, streak.firstIndex(), physTickIndex);
        outOfOrderStreaks.put(shipId, updated);
        if (updated.count() < OUT_OF_ORDER_RESET_THRESHOLD) {
            return;
        }
        outOfOrderStreaks.remove(shipId);
        lastAcceptedPhysTick.put(shipId, Math.max(-1L, updated.firstIndex() - 1L));
        watermarkResets++;
        engine.record("PHYSICS_WATERMARK_RESET", "ship=" + shipId + " epoch=" + epoch
                + " clampedTo=" + (updated.firstIndex() - 1L)
                + " after=" + OUT_OF_ORDER_RESET_THRESHOLD + " increasing out-of-order rejections");
    }

    public long watermarkResets() {
        return watermarkResets;
    }

    private BoundedQueue<ResultFrame> ring(long shipId) {
        return resultRings.computeIfAbsent(shipId, id -> new BoundedQueue<>(
                "physics-results:" + id, RESULT_RING_CAPACITY, BoundedQueue.Overflow.DROP_OLDEST, null));
    }

    public long rejections(Rejection reason) {
        return rejectionCounts.getOrDefault(reason, 0L);
    }

    public long commandFramesPublished() {
        return commandFramesPublished;
    }

    public long commandFramesSuperseded() {
        return commandFramesSuperseded;
    }

    public boolean hasCommandSlot(long shipId) {
        return commandSlots.containsKey(shipId);
    }

    public long droppedResultFrames(long shipId) {
        BoundedQueue<ResultFrame> ring = resultRings.get(shipId);
        return ring == null ? 0L : ring.dropped();
    }

    public List<String> metrics() {
        List<String> lines = new ArrayList<>();
        lines.add("commandFramesPublished=" + commandFramesPublished
                + " commandFramesSuperseded=" + commandFramesSuperseded
                + " resultFramesSuperseded=" + resultFramesSuperseded);
        for (BoundedQueue<ResultFrame> ring : resultRings.values()) {
            lines.add(ring.metrics());
        }
        rejectionCounts.forEach((reason, count) -> lines.add("rejected:" + reason + "=" + count));
        return List.copyOf(lines);
    }
}
