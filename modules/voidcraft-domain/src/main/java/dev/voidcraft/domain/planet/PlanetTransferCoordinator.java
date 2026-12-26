package dev.voidcraft.domain.planet;

import dev.voidcraft.domain.planet.PlanetTransferPorts.Completion;
import dev.voidcraft.domain.planet.PlanetTransferPorts.Invocation;
import dev.voidcraft.domain.planet.PlanetTransferPorts.Ownership;
import dev.voidcraft.domain.planet.PlanetTransferPorts.Preparation;
import dev.voidcraft.domain.planet.PlanetTransferPorts.Progress;
import dev.voidcraft.domain.planet.PlanetTransferPorts.WorkBudget;
import dev.voidcraft.model.planet.PlanetTransfer;
import dev.voidcraft.model.planet.PlanetTransfer.Fault;
import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.planet.PlanetTransfer.JournalState;
import dev.voidcraft.model.planet.PlanetTransfer.Manifest;
import dev.voidcraft.model.planet.PlanetTransfer.Outcome;
import dev.voidcraft.model.planet.PlanetTransfer.Receipt;
import dev.voidcraft.model.planet.PlanetTransfer.Record;
import dev.voidcraft.model.planet.PlanetTransfer.Request;
import dev.voidcraft.model.planet.PlanetTransfer.Stage;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.Objects;
import java.util.Optional;
import java.util.function.LongSupplier;

/** One server-owned transfer. Every durable transition is acknowledged before its dependent work runs. */
public final class PlanetTransferCoordinator {
    public record Submission(boolean accepted, Fault fault) { }
    public record Status(Optional<Stage> stage, Optional<Outcome> outcome, Fault fault,
            boolean completed, boolean contained, boolean fatalWorld) { }

    private enum Action {
        IDLE, MANIFEST, PREPARE, FENCE, CHECKPOINT, READY, INVOKE, OBSERVE, CREW, REACTIVATE,
        RELEASE, CLEAR, WAIT, CONTAIN, DONE
    }

    private static final long STORAGE_NANOS = 10_000_000_000L;
    private static final long WORK_TICKS = 1_200;
    private final Thread owner = Thread.currentThread();
    private final PlanetJournal journal;
    private final PlanetTransferPorts ports;
    private final LongSupplier wallMillis;
    private Request request;
    private String fingerprint;
    private Record record;
    private ShipHandle handle;
    private Action action = Action.IDLE;
    private Action afterWrite;
    private JournalState queued;
    private long writeToken;
    private long writeStarted;
    private long workStarted = -1;
    private long observedWallMillis;
    private long lastTick = -1;
    private int lastPhase = -1;
    private boolean recovering;
    private boolean fenced;
    private boolean invoked;
    private boolean cancelled;
    private boolean contained;
    private boolean fatalWorld;
    private Fault fault = Fault.NONE;
    private Ownership provenOwner;
    private Outcome outcome;

    public PlanetTransferCoordinator(PlanetJournal journal, PlanetTransferPorts ports) {
        this(journal, ports, System::currentTimeMillis);
    }

    public PlanetTransferCoordinator(PlanetJournal journal, PlanetTransferPorts ports, LongSupplier wallMillis) {
        this.journal = Objects.requireNonNull(journal, "journal");
        this.ports = Objects.requireNonNull(ports, "ports");
        this.wallMillis = Objects.requireNonNull(wallMillis, "wallMillis");
    }

    /** Only a previously acknowledged, unused allocation can start work. Retries never replace immutable input. */
    public Submission submit(Request next) {
        requireOwner();
        Objects.requireNonNull(next, "request");
        if (!journal.usable()) { return new Submission(false, journal.fault()); }
        String digest = journal.fingerprint(next);
        if (request != null && request.id().equals(next.id())) {
            return new Submission(request.equals(next), request.equals(next) ? Fault.NONE : Fault.CONFLICT);
        }
        JournalState state = journal.snapshot();
        var replay = state.replay(next.id(), digest);
        if (replay.fault() == Fault.NONE) {
            if (replay.active().isPresent() && request == null) { recover(state); }
            return new Submission(true, Fault.NONE);
        }
        if (replay.fault() != Fault.UNKNOWN) { return new Submission(false, replay.fault()); }
        if (action != Action.IDLE && action != Action.DONE || state.active().isPresent()) {
            return new Submission(false, Fault.UNRESOLVED);
        }
        if (next.id().sequence() != state.allocatedThrough()) { return new Submission(false, Fault.UNKNOWN); }
        if (state.receipts().size() >= PlanetTransfer.MAX_RECEIPTS) { return new Submission(false, Fault.CAPACITY); }
        request = next;
        fingerprint = digest;
        record = null;
        handle = next.expected();
        action = Action.MANIFEST;
        recovering = fenced = invoked = cancelled = contained = fatalWorld = false;
        fault = Fault.NONE;
        outcome = null;
        provenOwner = null;
        workStarted = -1;
        return new Submission(true, Fault.NONE);
    }

    /** Boot calls this before admitting gameplay. Recovery never enters the native invocation action. */
    public void recover(JournalState saved) {
        requireOwner();
        if (request != null || action != Action.IDLE || !journal.usable() || !saved.equals(journal.snapshot())) {
            throw new IllegalStateException("recovery requires the current durable snapshot and an idle coordinator");
        }
        if (saved.active().isEmpty()) { return; }
        record = saved.active().orElseThrow();
        request = record.manifest().request();
        fingerprint = record.manifest().requestFingerprint();
        handle = record.manifest().fenced();
        recovering = true;
        cancelled = saved.receipts().stream().anyMatch(value -> value.id().equals(request.id())
                && value.outcome() == Outcome.CANCELLED);
        action = Action.FENCE;
    }

    public void cancel(Id id) {
        requireOwner();
        if (request != null && request.id().equals(id)) { cancelled = true; }
    }

    public Status status(Id id) {
        requireOwner();
        if (request != null && request.id().equals(id)) {
            return new Status(Optional.ofNullable(record).map(Record::stage), Optional.ofNullable(outcome), fault,
                    action == Action.DONE && outcome != null && !contained && !fatalWorld, contained, fatalWorld);
        }
        if (journal.usable()) {
            for (Receipt receipt : journal.snapshot().receipts()) {
                if (receipt.id().equals(id)) {
                    return new Status(Optional.of(Stage.TERMINAL), Optional.of(receipt.outcome()), Fault.NONE,
                            true, false, false);
                }
            }
        }
        return new Status(Optional.empty(), Optional.empty(), journal.usable() ? Fault.UNKNOWN : journal.fault(),
                false, false, fatalWorld);
    }

    /** P0 owns lifecycle changes, P8 world work, P10 persistence. Repeated phase notifications do no work. */
    public void advance(TickStamp tick, long monotonicNanos, TickPhase phase) {
        requireOwner();
        Objects.requireNonNull(tick, "tick");
        Objects.requireNonNull(phase, "phase");
        if (tick.tick() < lastTick || tick.tick() == lastTick && phase.ordinal() < lastPhase) {
            throw new IllegalArgumentException("planet tick phases must be monotonic");
        }
        if (tick.tick() == lastTick && phase.ordinal() == lastPhase) { return; }
        lastTick = tick.tick();
        lastPhase = phase.ordinal();
        if (phase == TickPhase.P0_RECONCILE_LIFECYCLE) { acknowledge(monotonicNanos); }
        if (request == null || action == Action.IDLE || action == Action.DONE || fatalWorld) { return; }
        if (workStarted < 0) { workStarted = tick.tick(); }
        if (phase == TickPhase.P10_PERSIST_AND_PUBLISH) {
            persist(monotonicNanos);
            return;
        }
        if (phase != TickPhase.P0_RECONCILE_LIFECYCLE && phase != TickPhase.P8_COMMIT) { return; }
        try {
            if (action == Action.CONTAIN) { contain(tick); return; }
            if (action == Action.WAIT || contained) { return; }
            if (tick.tick() - workStarted >= WORK_TICKS && deadlineApplies()) {
                if (!recovering && !invoked && (action == Action.PREPARE || action == Action.FENCE
                        || action == Action.CHECKPOINT || action == Action.READY || action == Action.INVOKE)) {
                    cancelBeforeMove(Fault.TIMEOUT, tick);
                } else { fail(Fault.TIMEOUT); }
                return;
            }
            if (phase == TickPhase.P0_RECONCILE_LIFECYCLE) {
                lifecycle(tick);
            } else {
                commit(tick);
            }
        } catch (RuntimeException failure) {
            // An integration failure is not evidence of absent mutation. Keep its journal obligation and all tickets.
            fault = Fault.UNRESOLVED;
            action = Action.CONTAIN;
            contain(tick);
        }
    }

    private void lifecycle(TickStamp tick) {
        if (action == Action.FENCE) {
            if (cancelled && !recovering) { terminal(Outcome.CANCELLED); return; }
            var result = ports.fence(record.manifest(), recovering, tick);
            if (!recovering && result.progress() == Progress.REFUSED && result.request().equals(request.id())
                    && result.handle().ship().equals(handle.ship())) {
                // Nothing is fenced yet and the native move has never been asked for: her owner is not in doubt, so
                // this is an ordinary refusal. A recovery is different: what the last run did is not known.
                cancelBeforeMove(result.fault(), tick); return;
            }
            if (!result.request().equals(request.id()) || !result.handle().ship().equals(handle.ship())
                    || result.handle().epoch().value() < record.manifest().fenced().epoch().value()
                    || !recovering && result.handle().epoch().value() <= request.expected().epoch().value()
                    || result.fault() != Fault.NONE || result.progress() == Progress.REFUSED) {
                fail(Fault.CONFLICT); return;
            }
            if (result.progress() == Progress.PENDING) {
                if (!recovering) { checkDeadline(tick); }
                return;
            }
            handle = result.handle();
            fenced = true;
            workStarted = tick.tick();
            if (recovering) { action = Action.OBSERVE; return; }
            Manifest old = record.manifest();
            Manifest updated = new Manifest(request, fingerprint, handle, old.hullBlocks(), old.occupiedColumns(),
                    old.hullFingerprint(), old.passengers(), old.checkpoints());
            stage(updated, Stage.FENCED, Action.CHECKPOINT);
        } else if (action == Action.REACTIVATE) {
            Completion result = ports.reactivate(record.manifest(), handle, provenOwner, tick);
            if (!valid(result, WorkBudget.cachedOnly())) { fail(Fault.CONFLICT); return; }
            if (result.progress() == Progress.READY) { terminal(provenOwner == Ownership.SOURCE
                    ? (cancelled ? Outcome.CANCELLED : Outcome.SOURCE) : Outcome.DESTINATION); }
            else { checkDeadline(tick); }
        }
    }

    private void commit(TickStamp tick) {
        if (cancelled && !recovering && !invoked && action != Action.RELEASE && action != Action.CLEAR
                && action != Action.CREW && action != Action.REACTIVATE && action != Action.OBSERVE) {
            if (record == null) { admit(tick); return; }
            if (!fenced) { terminal(Outcome.CANCELLED); return; }
            action = Action.OBSERVE;
        }
        switch (action) {
            case MANIFEST -> admit(tick);
            case PREPARE -> {
                Preparation result = ports.prepare(request, WorkBudget.standard(), tick);
                if (result.progress() == Progress.REFUSED && result.usage().within(WorkBudget.standard())) {
                    cancelBeforeMove(result.fault(), tick); break;
                }
                if (!valid(result, WorkBudget.standard())) { fail(Fault.CONFLICT); break; }
                if (result.progress() == Progress.READY) {
                    record = new Record(result.manifest().orElseThrow(), Stage.PREPARING, true, clock());
                    action = Action.FENCE;
                }
                else { checkDeadline(tick); }
            }
            case CHECKPOINT -> {
                if (record.stage() == Stage.FENCED) {
                    stage(record.manifest(), Stage.CHECKPOINTING, Action.CHECKPOINT);
                }
                else {
                    Preparation result = ports.checkpoint(record.manifest(), WorkBudget.standard(), tick);
                    if (!valid(result, WorkBudget.standard())) { fail(Fault.CONFLICT); break; }
                    if (result.progress() == Progress.READY) {
                        Manifest manifest = result.manifest().orElseThrow();
                        Manifest before = record.manifest();
                        if (!manifest.fenced().equals(handle) || manifest.hullBlocks() != before.hullBlocks()
                                || manifest.occupiedColumns() != before.occupiedColumns()
                                || !manifest.hullFingerprint().equals(before.hullFingerprint())
                                || !manifest.passengers().equals(before.passengers())) {
                            fail(Fault.CONFLICT); break;
                        }
                        stage(manifest, Stage.INTENT_DURABLE, Action.READY);
                        workStarted = tick.tick();
                    } else { checkDeadline(tick); }
                }
            }
            case READY -> {
                Completion result = ports.ready(record.manifest(), handle, WorkBudget.standard(), tick);
                if (result.request().equals(request.id()) && result.handle().equals(handle)
                        && result.progress() == Progress.REFUSED && result.usage().within(WorkBudget.standard())) {
                    cancelBeforeMove(result.fault(), tick); break;
                }
                if (!valid(result, WorkBudget.standard())) { fail(Fault.UNRESOLVED); break; }
                if (result.progress() == Progress.READY) {
                    Manifest standing = ports.standing(record.manifest(), handle, tick);
                    if (!standsForTheSame(standing, record.manifest())) { fail(Fault.CONFLICT); break; }
                    stage(standing, Stage.INVOKING, Action.INVOKE);
                }
                else { checkDeadline(tick); }
            }
            case INVOKE -> invoke(tick);
            case OBSERVE -> observe(tick);
            case CREW -> {
                Completion result = ports.placeCrew(record.manifest(), handle, provenOwner,
                        WorkBudget.standard(), tick);
                if (!valid(result, WorkBudget.standard())) { fail(Fault.UNRESOLVED); break; }
                if (result.progress() == Progress.READY) { action = Action.REACTIVATE; }
                else { checkDeadline(tick); }
            }
            case RELEASE -> {
                ports.releaseResources(request.id());
                action = Action.CLEAR;
                queue(Optional.empty(), journal.snapshot().receipts(), Action.DONE);
            }
            default -> { }
        }
    }

    /** Only what may change under a fence: the blocks of her hull and what her participants' checkpoints say. */
    private static boolean standsForTheSame(Manifest standing, Manifest fenced) {
        return standing.request().equals(fenced.request())
                && standing.requestFingerprint().equals(fenced.requestFingerprint())
                && standing.fenced().equals(fenced.fenced()) && standing.passengers().equals(fenced.passengers())
                && standing.checkpoints().stream().map(c -> c.participant() + '/' + c.generation()).toList()
                        .equals(fenced.checkpoints().stream().map(c -> c.participant() + '/' + c.generation()).toList());
    }

    private void admit(TickStamp tick) {
        Preparation result = ports.prepare(request, WorkBudget.cachedOnly(), tick);
        if (result.progress() == Progress.REFUSED && result.usage().within(WorkBudget.cachedOnly())) {
            fault = result.fault() == Fault.NONE ? Fault.UNRESOLVED : result.fault();
            terminal(Outcome.CANCELLED);
            return;
        }
        if (!valid(result, WorkBudget.cachedOnly()) || result.manifest().isEmpty()) {
            // No durable manifest exists to identify containment targets: the platform must refuse gameplay.
            fault = Fault.CONFLICT;
            fatalWorld = true;
            return;
        }
        stage(result.manifest().orElseThrow(), Stage.ADMITTED, Action.PREPARE);
    }

    private void invoke(TickStamp tick) {
        Invocation now = ports.invocation(record.manifest(), handle, tick);
        if (recovering || invoked || !now.manifest().equals(record.manifest()) || !now.handle().equals(handle)
                || now.bodyTick() != tick.tick()
                || !now.source().frame().dimension().equals(request.source().frame().dimension())
                || !now.destination().frame().dimension().equals(request.destination().frame().dimension())
                || !now.source().frame().modelAnchor().equals(request.source().frame().modelAnchor())
                || !now.destination().frame().modelAnchor().equals(request.destination().frame().modelAnchor())
                || !now.source().frame().isUnitScale() || !now.destination().frame().isUnitScale()) {
            fail(Fault.CONFLICT); return;
        }
        invoked = true;
        try { ports.moveOnce(now); }
        catch (RuntimeException uncertain) { fault = Fault.UNRESOLVED; }
        stage(record.manifest(), Stage.RECONCILING, Action.OBSERVE);
        workStarted = tick.tick();
    }

    private void observe(TickStamp tick) {
        var evidence = ports.observe(record.manifest(), handle, WorkBudget.standard(), tick);
        if (!evidence.usage().within(WorkBudget.standard())) { fail(Fault.CAPACITY); return; }
        var decision = PlanetRecovery.decide(record, evidence, handle, tick);
        switch (decision) {
            case WAIT -> checkDeadline(tick);
            case QUARANTINE -> fail(Fault.UNRESOLVED);
            case SOURCE, DESTINATION -> {
                provenOwner = decision == PlanetRecovery.Decision.SOURCE ? Ownership.SOURCE : Ownership.DESTINATION;
                Outcome actual = provenOwner == Ownership.SOURCE ? Outcome.SOURCE : Outcome.DESTINATION;
                for (Receipt receipt : journal.snapshot().receipts()) {
                    if (receipt.id().equals(request.id()) && receipt.outcome() != actual
                            && !(receipt.outcome() == Outcome.CANCELLED && actual == Outcome.SOURCE)) {
                        fail(Fault.CONFLICT); return;
                    }
                }
                stage(record.manifest(), Stage.DESTINATION_READY, Action.CREW);
                workStarted = tick.tick();
            }
        }
    }

    private boolean valid(Preparation result, WorkBudget budget) {
        return result.fault() == Fault.NONE && result.progress() != Progress.REFUSED && result.usage().within(budget)
                && (result.manifest().isEmpty() && result.progress() == Progress.PENDING
                || result.manifest().filter(value -> value.request().equals(request)
                        && value.requestFingerprint().equals(fingerprint)).isPresent());
    }

    private boolean valid(Completion result, WorkBudget budget) {
        return result.request().equals(request.id()) && result.handle().equals(handle)
                && result.fault() == Fault.NONE && result.progress() != Progress.REFUSED
                && result.usage().within(budget);
    }

    private void checkDeadline(TickStamp tick) {
        if (tick.tick() - workStarted >= WORK_TICKS) { fail(Fault.TIMEOUT); }
    }

    private boolean deadlineApplies() {
        // Recovery waits for the engine to load the named hull (VS loads ships near players); nothing has been
        // mutated by this run, and the composition root keeps that hull fenced, so waiting cannot expose either copy.
        if (recovering && action == Action.FENCE) { return false; }
        return switch (action) {
            case PREPARE, FENCE, CHECKPOINT, READY, INVOKE, OBSERVE, CREW, REACTIVATE -> true;
            default -> false;
        };
    }

    private void cancelBeforeMove(Fault reason, TickStamp tick) {
        fault = reason == Fault.NONE ? Fault.UNRESOLVED : reason;
        cancelled = true;
        if (!fenced) { terminal(Outcome.CANCELLED); }
        else { action = Action.OBSERVE; workStarted = tick.tick(); }
    }

    private void fail(Fault reason) { fault = reason; action = Action.CONTAIN; }

    private void contain(TickStamp tick) {
        if (record == null) { fatalWorld = true; return; }
        try { contained = ports.contain(record.manifest(), handle, tick).proved(); }
        catch (RuntimeException failed) { contained = false; }
        if (!contained || !journal.usable()) { fatalWorld = true; return; }
        stage(record.manifest(), Stage.QUARANTINED, Action.DONE);
    }

    private void stage(Manifest manifest, Stage stage, Action next) {
        record = new Record(manifest, stage, true, clock());
        queue(Optional.of(record), journal.snapshot().receipts(), next);
    }

    private void terminal(Outcome result) {
        outcome = result;
        if (record != null) { record = new Record(record.manifest(), Stage.TERMINAL, false, clock()); }
        ArrayList<Receipt> receipts = new ArrayList<>(journal.snapshot().receipts());
        Optional<Receipt> previous = receipts.stream().filter(value -> value.id().equals(request.id())).findFirst();
        if (previous.isPresent()) {
            if (previous.orElseThrow().outcome() != result) { fail(Fault.CONFLICT); return; }
        } else { receipts.add(new Receipt(request.id(), fingerprint, result, clock())); }
        queue(Optional.ofNullable(record), receipts, Action.RELEASE);
    }

    private long clock() {
        observedWallMillis = Math.max(observedWallMillis,
                Math.max(journal.snapshot().clockMillis(), Math.max(0, wallMillis.getAsLong())));
        return observedWallMillis;
    }

    private void queue(Optional<Record> active, java.util.List<Receipt> receipts, Action next) {
        if (queued != null) { throw new IllegalStateException("a durable decision is already pending"); }
        JournalState old = journal.snapshot();
        queued = new JournalState(old.journal(), Math.addExact(old.generation(), 1), old.allocatedThrough(),
                old.expiredThrough(), clock(), active, receipts);
        afterWrite = next;
        writeToken = 0;
        action = Action.WAIT;
    }

    private void persist(long now) {
        if (queued == null || writeToken != 0) { return; }
        var submission = journal.submit(queued, queued.generation() - 1);
        if (!submission.accepted()) { storageFailed(submission.fault()); return; }
        writeToken = submission.token();
        writeStarted = now;
    }

    private void acknowledge(long now) {
        if (fatalWorld) { return; }
        if (!journal.usable()) { storageFailed(journal.fault()); return; }
        if (queued != null && writeToken != 0 && now - writeStarted >= STORAGE_NANOS) {
            storageFailed(Fault.TIMEOUT); return;
        }
        for (var completion : journal.drain()) {
            if (queued == null || completion.token() != writeToken || completion.generation() != queued.generation()) {
                continue;
            }
            if (!completion.durable() || !queued.equals(journal.snapshot())) {
                storageFailed(completion.fault() == Fault.NONE ? Fault.CONFLICT : completion.fault()); return;
            }
            queued = null;
            writeToken = 0;
            action = afterWrite;
            if (action == Action.PREPARE && record.stage() == Stage.ADMITTED) {
                stage(record.manifest(), Stage.PREPARING, Action.PREPARE);
            }
        }
    }

    private void storageFailed(Fault reason) {
        fault = reason == Fault.NONE ? Fault.DURABILITY_UNAVAILABLE : reason;
        journal.invalidate(fault);
        // A writer with an unknown outcome cannot safely publish another generation or permit world access.
        fatalWorld = true;
    }

    private void requireOwner() {
        if (Thread.currentThread() != owner) {
            throw new IllegalStateException("planet transfers belong to the authoritative owner thread");
        }
    }
}
