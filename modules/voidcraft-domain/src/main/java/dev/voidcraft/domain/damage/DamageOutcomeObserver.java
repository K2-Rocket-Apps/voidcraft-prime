package dev.voidcraft.domain.damage;

import dev.voidcraft.model.damage.DamageFaultCode;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.QueuedDamage;
import dev.voidcraft.model.shield.ShieldImpactOutcome;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;

/**
 * Notified when a queued damage request reaches its end: its plan committed, or it was refused for
 * good.
 *
 * <p>{@link DamageSubmitObserver} hears that a hull was attacked and {@link DamageCommitObserver}
 * hears that a plan changed it; neither can tell the shooter what became of <em>their</em> shot. A
 * request whose claim was denied never commits and a request whose shield absorbed all of it
 * commits a plan that changes no block, so the fire-result channel (ADR-0067) needs both halves of
 * the answer, keyed by the request itself. A transient fault — a deferral the request survives in
 * the queue — is not an end and is not reported.
 *
 * <p>Observers run on the game thread, synchronously, after the engine's own bookkeeping for that
 * request is complete. They must not mutate damage state. One that throws is counted
 * ({@link DamageEngine#outcomeObserverFailures}) and changes nothing else.
 */
@FunctionalInterface
@CalledOn(ThreadRole.GAME)
public interface DamageOutcomeObserver {

    /**
     * One request ended.
     *
     * @param outcome how it ended
     */
    void onDamageOutcome(DamageOutcome outcome);

    /**
     * How one queued request ended.
     *
     * @param queued the request as it was queued, naming the struck ship, its sequence, its cause and
     *     who fired it
     * @param plan the committed plan, present exactly when the request committed
     * @param shield the struck face's committed impact, present when the request met a shield face
     * @param fault the terminal refusal, present exactly when the request did not commit
     * @param tick the tick it ended in
     * @param nextSequence server sequence of the continuation holding the entire exit share, or zero
     * @param carriedTo where in her own space what a torpedo or missile had left struck her hull, when it collapsed
     *     the face it met and was carried through it (ADR-0108 Amendment 2); present only with a committed plan
     */
    record DamageOutcome(
            QueuedDamage queued,
            Optional<DamagePlan> plan,
            Optional<ShieldImpactOutcome> shield,
            Optional<DamageFaultCode> fault,
            TickStamp tick,
            long nextSequence,
            Optional<ModelPoint> carriedTo) {

        public DamageOutcome(QueuedDamage queued, Optional<DamagePlan> plan, Optional<ShieldImpactOutcome> shield,
                Optional<DamageFaultCode> fault, TickStamp tick) {
            this(queued, plan, shield, fault, tick, 0, Optional.empty());
        }

        /** An outcome that handed nothing on to a continued ray and was not carried through a face. */
        public DamageOutcome(QueuedDamage queued, Optional<DamagePlan> plan, Optional<ShieldImpactOutcome> shield,
                Optional<DamageFaultCode> fault, TickStamp tick, long nextSequence) {
            this(queued, plan, shield, fault, tick, nextSequence, Optional.empty());
        }

        /** An outcome that handed nothing on to a continued ray (ADR-0108 Amendment 2's carry is a blast). */
        public DamageOutcome(QueuedDamage queued, Optional<DamagePlan> plan, Optional<ShieldImpactOutcome> shield,
                Optional<DamageFaultCode> fault, TickStamp tick, Optional<ModelPoint> carriedTo) {
            this(queued, plan, shield, fault, tick, 0, carriedTo);
        }

        /** Amount already handed to the next part of this ray. */
        public int forwarded() {
            return nextSequence == 0 ? 0 : plan.orElseThrow().energy().leftoverExit();
        }

        public int availableExit() {
            return plan.map(p -> p.energy().leftoverExit()).orElse(0) - forwarded();
        }

        public DamageOutcome {
            if (nextSequence < 0 || nextSequence > 0
                    && (plan.isEmpty() || plan.orElseThrow().energy().leftoverExit() == 0)) {
                throw new IllegalArgumentException("forwarded energy exceeds the exit share");
            }
            Objects.requireNonNull(queued, "queued");
            Objects.requireNonNull(plan, "plan");
            Objects.requireNonNull(shield, "shield");
            Objects.requireNonNull(fault, "fault");
            Objects.requireNonNull(tick, "tick");
            Objects.requireNonNull(carriedTo, "carriedTo");
            if (plan.isPresent() == fault.isPresent()) {
                throw new IllegalArgumentException("an outcome is either a committed plan or a terminal fault");
            }
            if (carriedTo.isPresent() && plan.isEmpty()) {
                throw new IllegalArgumentException("only a committed plan can have carried a round to the hull");
            }
        }

        /** @return whether the request's plan committed */
        public boolean committed() {
            return plan.isPresent();
        }
    }
}
