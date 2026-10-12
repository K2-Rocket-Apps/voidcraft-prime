package dev.voidcraft.domain.lock;

import dev.voidcraft.domain.ewar.InterferenceIndex;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.domain.targeting.TargetDesignation;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.domain.targeting.TargetSelection;
import dev.voidcraft.domain.targeting.TargetSolution;
import dev.voidcraft.domain.targeting.TargetSolutionService;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.lock.LockCause;
import dev.voidcraft.model.lock.LockCycle;
import dev.voidcraft.model.lock.LockProgression;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.lock.LockStep;
import dev.voidcraft.model.lock.LockTuning;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

/**
 * Advances every lock once a tick, from what the crew knows and what is being done to them.
 *
 * <p>The scheduling is the issue's "schedule locks by active relationships" requirement, and it
 * falls out of the design rather than being imposed on it: a lock exists only where a seat has a
 * standing designation or tracks the contact (ADR-0106), so the per-tick cost is bounded by seats, each
 * at most {@link LockTuning#maxLocksPerObserver()}, rather than by ships, contacts, or the product of
 * the two.
 *
 * <p>A lock the seat has stopped designating is not released — it stops being fed. Nothing is
 * illuminating it any more, so its quality is zero and it breaks, reported as
 * {@link LockCause#UNDESIGNATED} rather than a real signal loss, and it is retained for its
 * reacquisition window before being dropped. That is both what a fire-control channel physically
 * does and what makes re-designating a target you just let go cheaper than acquiring one you never
 * had.
 *
 * <p>Nothing here reads the target. Quality comes from {@link TargetSolutionService}, which reads
 * the observer's own contact; interference comes from {@link InterferenceIndex}, which answers only
 * "how much is landing on me". Neither can reach a {@code ShipTruth}, a frame, or a component
 * belonging to the ship being locked — so a lock cannot become a channel to state the crew has not
 * earned, however carelessly a future caller uses it.
 */
@CalledOn(ThreadRole.GAME)
public final class LockSystem {

    private final KnowledgeLedger ledger;
    private final TargetDesignationRegistry designations;
    private final TargetSolutionService solutions;
    private final LockRegistry locks;
    private final LockTuning tuning;
    private InterferenceIndex interference = InterferenceIndex.NONE;
    private Optional<LockEventHook> eventHook = Optional.empty();

    /**
     * @param ledger the authoritative knowledge ledger
     * @param designations what each seat currently has designated
     * @param solutions how a contact becomes a firing solution
     * @param locks where locks are held
     * @param tuning how quality becomes a lock
     */
    public LockSystem(
            KnowledgeLedger ledger,
            TargetDesignationRegistry designations,
            TargetSolutionService solutions,
            LockRegistry locks,
            LockTuning tuning) {
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.designations = Objects.requireNonNull(designations, "designations");
        this.solutions = Objects.requireNonNull(solutions, "solutions");
        this.locks = Objects.requireNonNull(locks, "locks");
        this.tuning = Objects.requireNonNull(tuning, "tuning");
    }

    /**
     * Supplies the electronic-warfare field locks are advanced against.
     *
     * @param index the field, {@link InterferenceIndex#NONE} for a server with no emitters
     */
    public void useInterference(InterferenceIndex index) {
        this.interference = Objects.requireNonNull(index, "index");
    }

    /**
     * Supplies the presentation and diagnostics hook.
     *
     * @param hook where committed changes go
     */
    public void useEventHook(LockEventHook hook) {
        this.eventHook = Optional.of(Objects.requireNonNull(hook, "hook"));
    }

    /**
     * Advances every lock on the server by one tick.
     *
     * @param now the current tick
     * @return how many locks were advanced
     */
    @CalledIn(TickPhase.P6_SOLVE_SYSTEMS)
    public int tick(TickStamp now) {
        Objects.requireNonNull(now, "now");
        int advanced = 0;
        for (ObserverKnowledge knowledge : ledger.all()) {
            advanced += tickObserver(knowledge, now);
        }
        return advanced;
    }

    /**
     * Releases every lock on a ship that has left the world or ceased to exist.
     *
     * <p>Distinct from the lock simply losing its knowledge, which is what happens when a contact
     * decays. A target that is gone is gone: there is nothing to reacquire, so the lock is released
     * outright rather than retained.
     *
     * @param target the ship that went
     * @param now the current tick
     * @return how many locks were released
     */
    public int targetGone(ShipKey target, TickStamp now) {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(now, "now");
        int released = 0;
        for (LockRecord record : locks.onTarget(target)) {
            release(record, LockCause.TARGET_GONE, now);
            released++;
        }
        return released;
    }

    /**
     * Releases every lock a retiring seat holds.
     *
     * @param observer the seat that has gone
     * @param now the tick it went on, which is what the causal record reports rather than whenever
     *     each lock last happened to change
     * @return how many locks were released
     */
    public int retire(ObserverId observer, TickStamp now) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(now, "now");
        List<LockRecord> held = locks.retire(observer);
        for (LockRecord record : held) {
            notifyChanged(record, record.cycle().state(), LockState.RELEASED,
                    LockCause.OBSERVER_RETIRED, 0, now);
        }
        return held.size();
    }

    private int tickObserver(ObserverKnowledge knowledge, TickStamp now) {
        ObserverContext context = knowledge.context();
        ObserverId observer = context.id();
        // Every ship this seat is feeding a fire-control channel: its designation first, then each contact it
        // tracks (ADR-0106), each with the solution it is fed this tick.
        Map<ShipKey, Optional<TargetSolution>> fed = new LinkedHashMap<>();
        Optional<TargetDesignation> designation = designations.of(observer);
        Optional<ShipKey> designated = Optional.empty();
        if (designation.isPresent()) {
            designated = feed(observer, context, designation.get(), now, fed);
        }
        for (ContactToken contact : designations.tracks(observer)) {
            if (designation.filter(held -> held.contact().equals(contact)).isPresent()) {
                continue;
            }
            feed(observer, context, new TargetDesignation(contact, OptionalInt.empty(), now), now, fed);
        }

        int advanced = 0;
        Set<ShipKey> opened = new HashSet<>();
        for (Map.Entry<ShipKey, Optional<TargetSolution>> each : fed.entrySet()) {
            ShipKey target = each.getKey();
            if (locks.of(observer, target).isPresent()) {
                continue;
            }
            // A tracked contact evicts only a lock nothing feeds and that guides nothing (a broken one kept for a
            // cheap reacquisition); the designation may evict any, as it always could.
            boolean isDesignation = designated.filter(target::equals).isPresent();
            if (!isDesignation && locks.allOf(observer).size() >= tuning.maxLocksPerObserver()) {
                Optional<LockRecord> spent = locks.allOf(observer).stream()
                        .filter(held -> !fed.containsKey(held.target()) && !held.guiding())
                        .findFirst();
                if (spent.isEmpty()) {
                    continue;
                }
                release(spent.orElseThrow(), LockCause.RELEASED_BY_CREW, now);
            }
            if (open(observer, knowledge, target, each.getValue(), now)) {
                // Opening and advancing in one tick would spend two steps on one tick of simulation,
                // so a lock opened this tick is not also advanced this tick. The opening is its step.
                opened.add(target);
                advanced++;
            }
        }
        for (LockRecord record : locks.allOf(observer)) {
            if (opened.contains(record.target())) {
                continue;
            }
            advance(knowledge, record, fed, now);
            advanced++;
        }
        return advanced;
    }

    /**
     * Solves one designation or tracked contact and records the ship it names as fed.
     *
     * @return the ship it names, when the seat still holds it
     */
    private Optional<ShipKey> feed(ObserverId observer, ObserverContext context, TargetDesignation designation,
            TickStamp now, Map<ShipKey, Optional<TargetSolution>> fed) {
        TargetSelection selection = solutions.solve(context, designation, now);
        Optional<TargetSolution> solution = selection.solution();
        Optional<ShipKey> target = solution.map(TargetSolution::target)
                .or(() -> ledger.resolve(observer, designation.contact()).map(ContactRecord::target));
        target.ifPresent(ship -> fed.putIfAbsent(ship, solution));
        return target;
    }

    private boolean open(
            ObserverId observer,
            ObserverKnowledge knowledge,
            ShipKey target,
            Optional<TargetSolution> solution,
            TickStamp now) {
        Optional<ContactRecord> contact = knowledge.of(target);
        if (contact.isEmpty() || !contact.get().state().plotted()) {
            // A contact nobody is plotting is not something a fire-control channel can be pointed
            // at, so there is no lock to open rather than a lock that opens and instantly breaks.
            return false;
        }
        LockStep step = LockProgression.begin(tuning);
        LockRecord record = new LockRecord(
                observer,
                target,
                contact.get().token(),
                step.cycle(),
                0,
                0,
                solution,
                step.cause(),
                now,
                now,
                0L);
        // A seat that is full gives one up, and the one it gives up ends the way every other lock
        // ends: through the table, with a cause, and reported. Dropping it silently would be the
        // one path by which a lock leaves a state without a transition.
        locks.put(record).ifPresent(evicted -> notifyChanged(
                evicted, evicted.cycle().state(), LockState.RELEASED,
                LockCause.RELEASED_BY_CREW, 0, now));
        notifyChanged(record, LockState.UNLOCKED, step.cycle().state(), step.cause(), 0, now);
        return true;
    }

    private void advance(
            ObserverKnowledge knowledge,
            LockRecord record,
            Map<ShipKey, Optional<TargetSolution>> feeding,
            TickStamp now) {
        // Designated or tracked (ADR-0106): either way a channel is pointed at it and fed this tick.
        boolean isDesignated = feeding.containsKey(record.target());
        Optional<TargetSolution> fed = isDesignated ? feeding.get(record.target()) : Optional.empty();
        int raw = fed.map(found -> found.quality().partsPerThousand()).orElse(0);
        int jamming = isDesignated
                ? interference.againstLock(record.observer(), record.target(), now)
                : 0;
        boolean plotted = knowledge.of(record.target())
                .map(contact -> contact.state().plotted())
                .orElse(false);

        LockStep step =
                LockProgression.advance(record.cycle(), raw, jamming, plotted, isDesignated, tuning);
        int delivered =
                LockProgression.deliveredQualityPermille(step.cycle(), raw, jamming, tuning);
        LockState from = record.cycle().state();
        LockState to = step.cycle().state();
        boolean changed = from != to;

        if (to == LockState.RELEASED) {
            locks.remove(record.observer(), record.target());
            notifyChanged(record, from, to, step.cause(), 0, now);
            return;
        }
        locks.put(new LockRecord(
                record.observer(),
                record.target(),
                record.contact(),
                step.cycle(),
                jamming,
                step.cycle().guiding() ? delivered : 0,
                fed.isPresent() ? fed : (step.cycle().guiding() ? record.solution() : Optional.empty()),
                step.cause(),
                record.openedAt(),
                changed ? now : record.changedAt(),
                changed ? record.version() + 1L : record.version()));
        if (changed) {
            notifyChanged(record, from, to, step.cause(),
                    step.cycle().guiding() ? delivered : 0, now, jamming);
        }
    }

    private void release(LockRecord record, LockCause cause, TickStamp now) {
        locks.remove(record.observer(), record.target());
        notifyChanged(record, record.cycle().state(), LockState.RELEASED, cause, 0, now);
    }

    private void notifyChanged(
            LockRecord record,
            LockState from,
            LockState to,
            LockCause cause,
            int delivered,
            TickStamp at) {
        notifyChanged(record, from, to, cause, delivered, at, record.interferencePermille());
    }

    /**
     * Reports a change with the interference measured for the tick that caused it.
     *
     * <p>The overload above reads the interference off the record, which is last tick's on the tick
     * a lock first moves. That made the first jammed tick report cause {@code INTERFERENCE} beside
     * band {@code NONE} — a causal record contradicting itself in the one place it exists to be
     * read.
     */
    private void notifyChanged(
            LockRecord record,
            LockState from,
            LockState to,
            LockCause cause,
            int delivered,
            TickStamp at,
            int interferencePermille) {
        if (eventHook.isEmpty() || from == to) {
            return;
        }
        eventHook.get().onLockChanged(new LockChangeEvent(
                record.observer(),
                record.target(),
                record.contact(),
                from,
                to,
                cause,
                delivered,
                InterferenceBand.of(interferencePermille),
                at));
    }

    /**
     * How many locks are currently held, for diagnostics and scale assertions.
     *
     * @return the count
     */
    public int heldLocks() {
        return locks.size();
    }

    /**
     * Where locks are held, for the guidance provider and the projector.
     *
     * @return the registry
     */
    public LockRegistry registry() {
        return locks;
    }

    /**
     * The tuning locks are advanced against.
     *
     * @return the tuning
     */
    public LockTuning tuning() {
        return tuning;
    }

    /**
     * One seat's cycle on one ship, for diagnostics.
     *
     * @param observer the seat
     * @param target the ship
     * @return the cycle, empty when there is no lock
     */
    public Optional<LockCycle> cycleOf(ObserverId observer, ShipKey target) {
        return locks.of(observer, target).map(LockRecord::cycle);
    }
}
