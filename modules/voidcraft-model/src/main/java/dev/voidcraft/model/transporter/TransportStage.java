package dev.voidcraft.model.transporter;

import java.util.EnumSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The stages of one transporter operation (ADR-0152 D2) and the only transitions between them.
 *
 * <p>{@link #CANCELLED} is reachable only before {@link #COMMIT}: once the commit tick has moved a passenger, an
 * operation can end only by materializing and completing, never by being undone. Every other change is refused by
 * {@link #canAdvanceTo}; the guards that decide <i>when</i> a legal transition is taken are {@link TransportSequence}.
 *
 * <p>Cooldown is not an operation stage: it is the installation's own timer (ADR-0152 amendment 1), started when an
 * operation reaches {@link #COMPLETED}, or when it is {@link #CANCELLED} after its capacitor energy was spent, so a
 * cancelled sequence still cools.
 */
public enum TransportStage {

    /** A target is being chosen; no lock yet. */
    TARGETING,
    /** Acquiring a lock on the target. */
    LOCKING,
    /** Locked and pre-charging; ENERGIZE is offered once the capacitor holds the operation's energy. */
    LOCKED,
    /** Ticks 0 to 15 of the sequence: precharge and energy field. */
    ENERGIZING,
    /** Ticks 16 to 31: dematerialization, passengers still physically at the source. */
    DEMATERIALIZING,
    /** Tick 32: P7 decided and P8 moved each passenger at most once. */
    COMMIT,
    /** Ticks 33 to 49: the passengers at the destination. */
    MATERIALIZING,
    /** Ticks 50 to 59: the completion fade. */
    COMPLETING,
    /** Ended before the commit; nobody was moved. */
    CANCELLED,
    /** Ended after the commit. */
    COMPLETED;

    private static final Map<TransportStage, Set<TransportStage>> NEXT = Map.of(
            TARGETING, EnumSet.of(LOCKING, CANCELLED),
            LOCKING, EnumSet.of(LOCKED, CANCELLED),
            LOCKED, EnumSet.of(LOCKING, ENERGIZING, CANCELLED),
            ENERGIZING, EnumSet.of(DEMATERIALIZING, CANCELLED),
            DEMATERIALIZING, EnumSet.of(COMMIT, CANCELLED),
            COMMIT, EnumSet.of(MATERIALIZING),
            MATERIALIZING, EnumSet.of(COMPLETING),
            COMPLETING, EnumSet.of(COMPLETED),
            CANCELLED, EnumSet.noneOf(TransportStage.class),
            COMPLETED, EnumSet.noneOf(TransportStage.class));

    /**
     * Whether this stage may be followed by another.
     *
     * @param next the proposed next stage
     * @return true when the transition is legal
     */
    public boolean canAdvanceTo(TransportStage next) {
        Objects.requireNonNull(next, "next");
        return NEXT.get(this).contains(next);
    }

    /** @return true for every stage before the commit, the only stages a cancel may leave from */
    public boolean isBeforeCommit() {
        return switch (this) {
            case TARGETING, LOCKING, LOCKED, ENERGIZING, DEMATERIALIZING -> true;
            default -> false;
        };
    }

    /** @return true for the stages of the 60-tick sequence, when the capacitor's energy is being spent */
    public boolean isInSequence() {
        return switch (this) {
            case ENERGIZING, DEMATERIALIZING, COMMIT, MATERIALIZING, COMPLETING -> true;
            default -> false;
        };
    }

    /** @return true when the operation has ended */
    public boolean isTerminal() {
        return this == CANCELLED || this == COMPLETED;
    }
}
