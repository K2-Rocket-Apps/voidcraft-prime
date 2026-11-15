package dev.voidcraft.model.transporter;

import java.util.Objects;

/**
 * The guards of the operation state machine (plan section 4.4, ADR-0152 D2): given where an operation is and what
 * this tick's authoritative state says, which stage it is in next. Pure, so the server's P6 stage clock and the tests
 * apply exactly one rule.
 *
 * <p>An operation may also be cancelled by a fault before the commit; that is the caller's decision from a named
 * {@link TransportFaultCode} and is not a guard here. This function only moves an operation forward, or back from
 * {@link TransportStage#LOCKED} to {@link TransportStage#LOCKING} when the lock degrades.
 */
public final class TransportSequence {

    private TransportSequence() {
    }

    /**
     * What the guards read this tick.
     *
     * @param lockBand the lock's band now
     * @param capacitorFull whether the capacitor holds the operation's energy
     * @param energizeRequested whether an accepted ENERGIZE is pending (only meaningful in {@link
     *     TransportStage#LOCKED})
     * @param journalAcknowledged whether the journal intent has been acknowledged as durable
     * @param emergency whether the operation may energize on an unstable lock (an emergency recall)
     */
    public record Inputs(LockQualityMath.Band lockBand, boolean capacitorFull, boolean energizeRequested,
            boolean journalAcknowledged, boolean emergency) {

        public Inputs {
            Objects.requireNonNull(lockBand, "lockBand");
        }
    }

    /** The outcome of one evaluation. */
    public sealed interface Step permits Step.Stay, Step.Advance, Step.Abort {

        /** Stay in the current stage. */
        record Stay() implements Step {
        }

        /**
         * Move to the given stage.
         *
         * @param next the next stage
         */
        record Advance(TransportStage next) implements Step {
        }

        /**
         * Cancel before the commit.
         *
         * @param fault why
         */
        record Abort(TransportFaultCode fault) implements Step {
        }
    }

    private static final Step STAY = new Step.Stay();

    /**
     * Whether ENERGIZE may be offered for an operation in {@link TransportStage#LOCKED}.
     *
     * @param inputs this tick's inputs
     * @return true when the lock band allows it and the capacitor is full
     */
    public static boolean energizeOffered(Inputs inputs) {
        Objects.requireNonNull(inputs, "inputs");
        boolean bandAllows = inputs.lockBand() == LockQualityMath.Band.STABLE
                || inputs.emergency() && inputs.lockBand() == LockQualityMath.Band.UNSTABLE;
        return bandAllows && inputs.capacitorFull();
    }

    /**
     * One evaluation of the guards.
     *
     * @param stage the operation's stage
     * @param sequenceTick ticks since the accepted ENERGIZE, or a negative value before it
     * @param profile the operation's tick table
     * @param inputs this tick's inputs
     * @return stay, advance or abort
     */
    public static Step next(TransportStage stage, int sequenceTick, TransportTimingProfile profile, Inputs inputs) {
        Objects.requireNonNull(stage, "stage");
        Objects.requireNonNull(profile, "profile");
        Objects.requireNonNull(inputs, "inputs");
        Step step = switch (stage) {
            case TARGETING -> STAY;
            case LOCKING -> inputs.lockBand() == LockQualityMath.Band.STABLE
                    || inputs.emergency() && inputs.lockBand() == LockQualityMath.Band.UNSTABLE
                    ? new Step.Advance(TransportStage.LOCKED) : STAY;
            case LOCKED -> {
                if (inputs.lockBand() == LockQualityMath.Band.REFUSED
                        || !inputs.emergency() && inputs.lockBand() != LockQualityMath.Band.STABLE) {
                    yield new Step.Advance(TransportStage.LOCKING);
                }
                yield inputs.energizeRequested() && energizeOffered(inputs)
                        ? new Step.Advance(TransportStage.ENERGIZING) : STAY;
            }
            case ENERGIZING -> sequenceTick >= profile.dematerializeStart()
                    ? new Step.Advance(TransportStage.DEMATERIALIZING) : STAY;
            case DEMATERIALIZING -> {
                if (!inputs.journalAcknowledged() && sequenceTick >= profile.journalDeadline()) {
                    yield new Step.Abort(TransportFaultCode.JOURNAL_NOT_DURABLE);
                }
                yield sequenceTick >= profile.commitTick() ? new Step.Advance(TransportStage.COMMIT) : STAY;
            }
            case COMMIT -> sequenceTick > profile.commitTick()
                    ? new Step.Advance(TransportStage.MATERIALIZING) : STAY;
            case MATERIALIZING -> sequenceTick >= profile.completeStart()
                    ? new Step.Advance(TransportStage.COMPLETING) : STAY;
            case COMPLETING -> sequenceTick >= profile.length() ? new Step.Advance(TransportStage.COMPLETED) : STAY;
            case CANCELLED, COMPLETED -> STAY;
        };
        if (step instanceof Step.Advance advance && !stage.canAdvanceTo(advance.next())) {
            throw new IllegalStateException("guard produced an illegal transition " + stage + " -> " + advance.next());
        }
        return step;
    }

    /**
     * Whether an operation that ended leaves its installation cooling (ADR-0152 amendment 1): every completed
     * operation, and a cancelled one whose capacitor energy was already being spent.
     *
     * @param endedFrom the stage it was in when it ended
     * @param outcome how it ended
     * @return true when the installation's cooldown timer starts
     */
    public static boolean startsCooldown(TransportStage endedFrom, TransportStage outcome) {
        Objects.requireNonNull(endedFrom, "endedFrom");
        Objects.requireNonNull(outcome, "outcome");
        if (outcome == TransportStage.COMPLETED) {
            return true;
        }
        return outcome == TransportStage.CANCELLED && endedFrom.isInSequence();
    }
}
