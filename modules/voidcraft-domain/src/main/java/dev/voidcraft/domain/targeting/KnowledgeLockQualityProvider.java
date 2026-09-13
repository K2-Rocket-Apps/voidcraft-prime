package dev.voidcraft.domain.targeting;

import dev.voidcraft.domain.lock.LockQualityProvider;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.lock.LockQualityView;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;

/**
 * Guidance quality from what the crew actually knows, rather than from how far away the target is.
 *
 * <p>{@code DefaultLockQualityProvider} was explicit that its range falloff was "deliberately not
 * real sensors: no line-of-sight, occlusion, or EWAR term exists yet", and named the sensor issue
 * as what replaces or wraps it. This is that replacement, and it drops in without an API change
 * because {@code LockQualityProvider} was designed for it.
 *
 * <p>The substantive change is what a missile can be fired at. Under the range-falloff provider,
 * every hull inside the envelope was lockable, so guidance was a property of geometry. Here a
 * target the crew has not detected produces {@link LockQuality#NONE} no matter how close it is,
 * and depth, freshness, and electronic warfare all move the number — because they all move the
 * knowledge it is computed from. An unscanned ship at point-blank range is not a hard shot; it is
 * not a shot.
 *
 * <p>Quality is the best any seat on the firing ship holds. The ship's fire control has the whole
 * bridge's picture available to it, so taking the maximum is what matches the fiction; taking one
 * nominated seat's would make guidance depend on which chair somebody happened to be sitting in.
 */
public final class KnowledgeLockQualityProvider implements LockQualityProvider {

    private final KnowledgeLedger ledger;
    private final TargetSolutionService solutions;
    private final TargetDesignationRegistry designations;

    /**
     * @param ledger the authoritative knowledge ledger
     * @param solutions how a contact becomes a quality
     * @param designations what each seat currently has designated
     */
    public KnowledgeLockQualityProvider(
            KnowledgeLedger ledger,
            TargetSolutionService solutions,
            TargetDesignationRegistry designations) {
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.solutions = Objects.requireNonNull(solutions, "solutions");
        this.designations = Objects.requireNonNull(designations, "designations");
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

    @Override
    public LockQualityView query(ShipHandle observer, TargetRef target, TickStamp tick) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(tick, "tick");
        int best = 0;
        for (ObserverKnowledge knowledge : ledger.all()) {
            if (!knowledge.context().ship().equals(observer.ship())) {
                continue;
            }
            Optional<ContactRecord> held = knowledge.of(target.ship());
            if (held.isEmpty() || !held.get().state().plotted()) {
                continue;
            }
            best = Math.max(best, qualityFor(knowledge.context(), held.get(), tick));
        }
        return new LockQualityView(target, new LockQuality(best), tick);
    }
}
