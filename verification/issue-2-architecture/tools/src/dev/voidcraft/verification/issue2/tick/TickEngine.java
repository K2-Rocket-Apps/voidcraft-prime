package dev.voidcraft.verification.issue2.tick;

import java.util.EnumMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Drives the ADR-0002 phase order and enforces the ordering guarantees.
 *
 * <p>The engine is the only object that knows the current phase, so every other
 * component asks it for permission instead of trusting its caller.</p>
 */
public final class TickEngine {

    private final Trace trace = new Trace();
    private long tick;
    private Phase phase;
    private boolean tickOpen;
    private boolean quiescing;
    private boolean stateReadBarrier;
    private String stateReadBarrierReason = "";

    private long stateReadScopesEntered;
    public Trace trace() {
        return trace;
    }

    public long tick() {
        return tick;
    }

    public Phase phase() {
        return phase;
    }

    public boolean quiescing() {
        return quiescing;
    }

    /** Set while the server is saving, stopping, or unloading the last ship. */
    public void setQuiescing(boolean value) {
        this.quiescing = value;
        record("QUIESCE", String.valueOf(value));
    }

    public void record(String kind, String detail) {
        trace.add(tick, phase, kind, detail);
    }

    public void beginTick() {
        if (tickOpen) {
            throw new SpecViolation("tick " + tick + " was never completed; a phase pipeline cannot be re-entered");
        }
        tick++;
        tickOpen = true;
        phase = null;
    }

    public void enterPhase(Phase next) {
        if (!tickOpen) {
            throw new SpecViolation("phase " + next + " entered outside a tick");
        }
        Phase expected = phase == null ? Phase.values()[0] : phase.next();
        if (expected == null) {
            throw new SpecViolation("phase " + next + " entered after the tick pipeline already finished");
        }
        if (next != expected) {
            throw new SpecViolation("phase order violated: expected " + expected + " after "
                    + (phase == null ? "the start of the tick" : phase) + ", got " + next);
        }
        phase = next;
        trace.add(tick, phase, "PHASE", "enter");
    }

    public void endTick() {
        if (!tickOpen) {
            throw new SpecViolation("endTick called outside a tick");
        }
        Phase last = Phase.values()[Phase.values().length - 1];
        if (phase != last) {
            throw new SpecViolation("tick " + tick + " ended at " + phase + " instead of " + last);
        }
        tickOpen = false;
        phase = null;
    }

    /** Runs one complete tick, always visiting every phase in order. */
    public void runTick(Map<Phase, Runnable> work) {
        beginTick();
        for (Phase current : Phase.values()) {
            enterPhase(current);
            Runnable step = work.get(current);
            if (step != null) {
                step.run();
            }
        }
        endTick();
    }

    public static Map<Phase, Runnable> workPlan() {
        return new EnumMap<>(Phase.class);
    }

    public void requirePhase(String operation, Phase... allowed) {
        for (Phase candidate : allowed) {
            if (phase == candidate) {
                return;
            }
        }
        StringBuilder allowedText = new StringBuilder();
        for (int index = 0; index < allowed.length; index++) {
            allowedText.append(index == 0 ? "" : ", ").append(allowed[index]);
        }
        throw new SpecViolation(operation + " is only permitted in " + allowedText
                + " but was attempted in " + (phase == null ? "no phase" : phase.name()));
    }

    /**
     * Closes authoritative state to reads. The early command validation stages
     * run behind this barrier so that an unauthenticated or rate-limited actor
     * cannot use rejection behaviour as an existence oracle.
     */
    public <T> T withStateReadsClosed(String reason, Supplier<T> operation) {
        boolean previousBarrier = stateReadBarrier;
        String previousReason = stateReadBarrierReason;
        stateReadBarrier = true;
        stateReadBarrierReason = reason;
        stateReadScopesEntered++;
        record("STATE_READ_SCOPE_ENTERED", "reason=" + reason);
        try {
            return operation.get();
        } finally {
            stateReadBarrier = previousBarrier;
            stateReadBarrierReason = previousReason;
        }
    }

    public long stateReadScopesEntered() {
        return stateReadScopesEntered;
    }

    public void assertStateReadAllowed(String what) {
        if (stateReadBarrier) {
            throw new SpecViolation("authoritative state read of " + what
                    + " attempted behind the read barrier (" + stateReadBarrierReason + ")");
        }
    }
}
