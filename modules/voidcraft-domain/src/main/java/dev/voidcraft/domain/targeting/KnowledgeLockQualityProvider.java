package dev.voidcraft.domain.targeting;

import dev.voidcraft.domain.ewar.InterferenceIndex;
import dev.voidcraft.domain.lock.LockQualityProvider;
import dev.voidcraft.domain.lock.LockRecord;
import dev.voidcraft.domain.lock.LockRegistry;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.model.ewar.EwarMath;
import dev.voidcraft.model.lock.LockProgression;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.lock.LockQualityView;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.lock.LockTuning;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;

/**
 * Guidance quality from what the crew actually knows, and from whether anybody aboard has actually
 * locked the thing.
 *
 * <p>Issue #35 replaced a range falloff with knowledge, which is what stopped a ship locking a hull
 * nobody had detected. Issue #36 adds the second half: a lock is a thing a seat earns over time and
 * can lose, so the number a weapon gets depends on whether the bridge is holding the target rather
 * than only on whether somebody once looked at it.
 *
 * <p>There are therefore two paths, and the difference between them is the whole point.
 *
 * <p><strong>Locked.</strong> Where a seat on the firing ship holds a guiding lock, the weapon gets
 * that lock's delivered quality — which has already paid for acquisition time, hysteresis and
 * whatever electronic warfare is being run against it — and the believed position that lock is
 * aiming by. The best lock on the ship wins, because the whole bridge's fire control is available
 * to the whole ship's weapons; keying it to one nominated chair would make guidance depend on where
 * somebody happened to sit.
 *
 * <p><strong>Unlocked.</strong> With no lock, a ship can still shoot at a contact it holds, and
 * shoots badly: the knowledge-derived quality is capped at {@code unlockedCeilingPermille}. Refusing
 * outright was the other option and is worse — it would mean a crew that has a target plotted on
 * every display cannot fire a torpedo at it until a fire-control channel finishes converging, which
 * reads as a bug rather than as a trade. Capping instead makes a lock an upgrade a crew chooses to
 * spend time on.
 *
 * <p>Both paths carry a believed position rather than a real one, so a decoy or a stale estimate
 * moves where the round flies. Nothing in this class can see the target's actual state.
 */
public final class KnowledgeLockQualityProvider implements LockQualityProvider {

    private final KnowledgeLedger ledger;
    private final TargetSolutionService solutions;
    private final TargetDesignationRegistry designations;
    private final LockRegistry locks;
    private final LockTuning tuning;
    private InterferenceIndex interference = InterferenceIndex.NONE;

    /**
     * @param ledger the authoritative knowledge ledger
     * @param solutions how a contact becomes a quality
     * @param designations what each seat currently has designated
     * @param locks where locks are held
     * @param tuning the lock tuning, whose unlocked ceiling caps a shot taken without one
     */
    public KnowledgeLockQualityProvider(
            KnowledgeLedger ledger,
            TargetSolutionService solutions,
            TargetDesignationRegistry designations,
            LockRegistry locks,
            LockTuning tuning) {
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.solutions = Objects.requireNonNull(solutions, "solutions");
        this.designations = Objects.requireNonNull(designations, "designations");
        this.locks = Objects.requireNonNull(locks, "locks");
        this.tuning = Objects.requireNonNull(tuning, "tuning");
    }

    /**
     * Supplies the electronic-warfare field the unlocked path is degraded by.
     *
     * <p>The locked path needs no such thing: a lock has already paid for whatever is being run
     * against it, tick by tick, and reading the field again here would charge it twice. The
     * unlocked path has paid nothing, and without this it would be the hole in the whole
     * countermeasure — a crew could shrug off jamming by declining to lock, and firing without a
     * lock would become the correct answer to being jammed.
     *
     * @param index the field, {@link InterferenceIndex#NONE} for a server with no emitters
     */
    public void useInterference(InterferenceIndex index) {
        this.interference = Objects.requireNonNull(index, "index");
    }

    @Override
    public LockQualityView query(ShipHandle observer, TargetRef target, TickStamp tick) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(tick, "tick");
        LockQualityView unlocked = unlocked(observer, target, tick);
        Optional<LockRecord> locked = bestLock(observer, target);
        if (locked.isEmpty()) {
            return unlocked;
        }
        LockQualityView held = fromLock(locked.get(), target, tick);
        // The better of the two, and this is not belt and braces. A degraded lock delivers a tuned
        // fraction of a quality already below the hold threshold, which can be worse than what the
        // same crew would have got from the contact alone — so before this line, holding a lock
        // under heavy jamming was strictly worse than not holding one, and releasing the
        // designation was the correct response to being jammed. That is the same inversion D8 of
        // the record describes, arriving by a second route. Fire control uses the best information
        // available to it; it does not get worse for having tried to lock.
        return held.quality().partsPerThousand() >= unlocked.quality().partsPerThousand()
                ? held
                : unlocked;
    }

    /** The best guiding lock any seat on this hull holds on this target. */
    private Optional<LockRecord> bestLock(ShipHandle observer, TargetRef target) {
        Optional<LockRecord> best = Optional.empty();
        for (ObserverKnowledge knowledge : ledger.all()) {
            if (!knowledge.context().ship().equals(observer.ship())) {
                continue;
            }
            Optional<LockRecord> held = locks.of(knowledge.context().id(), target.ship());
            if (held.isEmpty() || !held.get().guiding()) {
                continue;
            }
            if (best.isEmpty()
                    || held.get().deliveredQualityPermille() > best.get().deliveredQualityPermille()) {
                best = held;
            }
        }
        return best;
    }

    private static LockQualityView fromLock(LockRecord record, TargetRef target, TickStamp tick) {
        int quality = record.deliveredQualityPermille();
        Optional<TargetSolution> solution = record.solution();
        if (quality == 0 || solution.isEmpty()) {
            return LockQualityView.none(target, tick);
        }
        return LockQualityView.believing(
                target,
                new LockQuality(quality),
                record.cycle().state(),
                solution.get().aimPoint(),
                solution.get().aimVelocity(),
                tick);
    }

    /**
     * What a ship with no lock can do with the contact it holds: the same knowledge-derived quality
     * Issue #35 shipped, capped so that taking the time to lock is worth something.
     */
    private LockQualityView unlocked(ShipHandle observer, TargetRef target, TickStamp tick) {
        int best = 0;
        int bestJamming = 0;
        Optional<ContactRecord> bestContact = Optional.empty();
        for (ObserverKnowledge knowledge : ledger.all()) {
            if (!knowledge.context().ship().equals(observer.ship())) {
                continue;
            }
            Optional<ContactRecord> held = knowledge.of(target.ship());
            if (held.isEmpty() || !held.get().state().plotted()) {
                continue;
            }
            // Both kinds of jamming, not just the wide one. Targeted jamming is emitted by the
            // hull being shot at and contributes nothing to a suite measurement, so reading only
            // the suite left an unlocked shot completely undegraded by the very countermeasure
            // aimed at the shot — and therefore made declining to lock the correct answer to being
            // jammed, which is exactly the hole this issue exists to close.
            int jamming = EwarMath.combine(
                    interference.againstSuite(observer.ship(), tick),
                    interference.againstLock(knowledge.context().id(), target.ship(), tick));
            int quality = qualityFor(knowledge.context(), held.get(), tick);
            if (quality > best) {
                best = quality;
                bestJamming = jamming;
                bestContact = held;
            }
        }
        int capped = Math.min(
                LockProgression.effectiveQualityPermille(best, bestJamming),
                tuning.unlockedCeilingPermille());
        if (capped == 0 || bestContact.isEmpty()) {
            return LockQualityView.none(target, tick);
        }
        return LockQualityView.believing(
                target,
                new LockQuality(capped),
                LockState.UNLOCKED,
                bestContact.get().estimate().position(),
                bestContact.get().estimate().velocity(),
                tick);
    }

    /**
     * One seat's contribution: its standing designation of this target when it has one, and its
     * plain knowledge of it otherwise.
     */
    private int qualityFor(ObserverContext context, ContactRecord record, TickStamp tick) {
        Optional<TargetDesignation> designation = designations.of(context.id());
        if (designation.isPresent() && designation.get().contact().equals(record.token())) {
            TargetSelection selection = solutions.solve(context, designation.get(), tick);
            if (selection.resolved()) {
                return selection.solution().orElseThrow().quality().partsPerThousand();
            }
        }
        return solutions.qualityPermille(record, record.ageTicks(tick));
    }
}
