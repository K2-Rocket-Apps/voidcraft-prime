package dev.voidcraft.domain.tractor;

import dev.voidcraft.domain.lock.LockRecord;
import dev.voidcraft.domain.lock.LockRegistry;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.domain.targeting.TargetDesignation;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.domain.targeting.TargetSelection;
import dev.voidcraft.domain.targeting.TargetSolution;
import dev.voidcraft.domain.targeting.TargetSolutionService;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.tractor.TractorFaultCode;
import java.util.Objects;
import java.util.Optional;

/**
 * What a designated engage grabs: the submitting seat's own designation, resolved against that
 * seat's own knowledge and that seat's own lock, on the server (ADR-0072 D8, ADR-0050 D5).
 *
 * <p>The station payload carries no ship. The handler resolves the seat to its observer through
 * {@code ObserverDirectory}, which refuses an observer that belongs to another actor, ship or role, so
 * a seat can only ever spend its own designation — another ship's designation is unreachable, not
 * merely refused. At engage the designation must still resolve (the contact is still plotted) and
 * the seat must hold a <em>guiding</em> lock on it; the beam is aimed at the lock's believed
 * position. Once latched the link is physical and none of this is consulted again: losing the lock,
 * or the seat standing up, does not drop a tow.
 */
@FunctionalInterface
public interface TractorDesignations {

    /** Nothing is ever designated. The fail-closed default of an unwired system. */
    TractorDesignations NONE = (observer, source, tick) -> Resolution.refused(TractorFaultCode.NO_DESIGNATION);

    /**
     * Resolves one seat's designation for an engage from one ship.
     *
     * @param observer the seat's observer, resolved from its session by the handler
     * @param source the ship whose emitter would latch
     * @param tick the resolving tick
     * @return the target and aim point, or the refusal
     */
    Resolution resolve(ObserverId observer, ShipHandle source, TickStamp tick);

    /**
     * The hull one seat designates from one ship, lock or none: what a Release of the group on her lets go. Only an
     * engage needs the guiding lock; letting go does not.
     *
     * @param observer the seat's observer
     * @param source the ship whose beams would let go
     * @param tick now
     * @return the designated hull, empty when the seat designates none this ship could hold
     */
    default Optional<ShipKey> designatedHull(ObserverId observer, ShipHandle source, TickStamp tick) {
        return resolve(observer, source, tick).target();
    }

    /**
     * What a designation resolved to.
     *
     * @param target the designated ship, server side only
     * @param aimPoint the believed position the beam is aimed at
     * @param refusal why there is no target, when there is none
     */
    record Resolution(Optional<ShipKey> target, Optional<WorldPoint> aimPoint, Optional<TractorFaultCode> refusal) {
        public Resolution {
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(aimPoint, "aimPoint");
            Objects.requireNonNull(refusal, "refusal");
            if (refusal.isPresent() == target.isPresent() || target.isPresent() != aimPoint.isPresent()) {
                throw new IllegalArgumentException("a resolution is a target with an aim point, or a refusal");
            }
        }

        /**
         * @param target the designated ship
         * @param aimPoint where to aim
         * @return a resolved designation
         */
        public static Resolution of(ShipKey target, WorldPoint aimPoint) {
            return new Resolution(Optional.of(target), Optional.of(aimPoint), Optional.empty());
        }

        /**
         * @param code why nothing resolved
         * @return a refusal
         */
        public static Resolution refused(TractorFaultCode code) {
            return new Resolution(Optional.empty(), Optional.empty(), Optional.of(code));
        }
    }

    /**
     * The production binding, over the seat's knowledge, designation and lock.
     *
     * @param ledger every seat's knowledge
     * @param designations every seat's standing designation
     * @param solutions how a designation becomes a solution
     * @param locks every seat's locks
     * @return the resolver
     */
    static TractorDesignations of(
            KnowledgeLedger ledger,
            TargetDesignationRegistry designations,
            TargetSolutionService solutions,
            LockRegistry locks) {
        Objects.requireNonNull(ledger, "ledger");
        Objects.requireNonNull(designations, "designations");
        Objects.requireNonNull(solutions, "solutions");
        Objects.requireNonNull(locks, "locks");
        return new TractorDesignations() {
            @Override
            public Resolution resolve(ObserverId observer, ShipHandle source, TickStamp tick) {
                Optional<TargetSolution> solution = solved(observer, source, tick);
                if (solution.isEmpty()) {
                    return Resolution.refused(TractorFaultCode.NO_DESIGNATION);
                }
                if (solution.get().target().equals(source.ship())) {
                    return Resolution.refused(TractorFaultCode.SELF_TARGET);
                }
                Optional<LockRecord> lock = locks.of(observer, solution.get().target()).filter(LockRecord::guiding);
                if (lock.isEmpty()) {
                    return Resolution.refused(TractorFaultCode.NO_LOCK);
                }
                WorldPoint aim = lock.get().solution().map(TargetSolution::aimPoint)
                        .orElse(solution.get().aimPoint());
                return Resolution.of(solution.get().target(), aim);
            }

            @Override
            public Optional<ShipKey> designatedHull(ObserverId observer, ShipHandle source, TickStamp tick) {
                return solved(observer, source, tick).map(TargetSolution::target)
                        .filter(target -> !target.equals(source.ship()));
            }

            private Optional<TargetSolution> solved(ObserverId observer, ShipHandle source, TickStamp tick) {
                Optional<ObserverKnowledge> seat = ledger.knowledgeOf(observer);
                if (seat.isEmpty() || !seat.get().context().ship().equals(source.ship())) {
                    // A seat aboard another hull is not this ship's fire control; its designation is
                    // not ours to spend.
                    return Optional.empty();
                }
                Optional<TargetDesignation> designation = designations.of(observer);
                if (designation.isEmpty()) {
                    return Optional.empty();
                }
                TargetSelection selection = solutions.solve(seat.get().context(), designation.get(), tick);
                return selection.resolved() ? selection.solution() : Optional.empty();
            }
        };
    }
}
