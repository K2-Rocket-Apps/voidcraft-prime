package dev.voidcraft.model.transporter;

/**
 * The tick table of a transport sequence (ADR-0152 D5; the plan's canonical table in section 4.5).
 *
 * <p>Ticks count from the accepted ENERGIZE. Stage boundaries, the journal deadline and the passengers' control lock
 * are all here, so the server's stage clock and the client's animation read one table. Only the standard profile
 * exists besides {@link #INVOLUNTARY} (T12), whose commit follows its warning by at least 48 ticks. The profile becomes
 * data-driven, with a version, when T3's tuning loader reads it; until then this constant is the only table.
 *
 * @param energyFieldStart first tick of the energy-field part of {@link TransportStage#ENERGIZING}
 * @param dematerializeStart first tick of {@link TransportStage#DEMATERIALIZING}
 * @param journalDeadline last tick by which the journal intent must be acknowledged, before the commit
 * @param commitTick the commit tick
 * @param controlReturnTick the first tick a passenger may move and act again
 * @param completeStart first tick of the completion fade
 * @param length ticks in the whole sequence
 */
public record TransportTimingProfile(int energyFieldStart, int dematerializeStart, int journalDeadline,
        int commitTick, int controlReturnTick, int completeStart, int length) {

    /** The standard voluntary profile: 60 ticks, commit at tick 32 (1.6 s), control back at 40. */
    public static final TransportTimingProfile STANDARD = new TransportTimingProfile(6, 16, 28, 32, 40, 50, 60);

    /**
     * An emergency extraction's profile (plan section 4.5): the same 60 ticks as {@link #STANDARD}, never shorter. What
     * makes it an emergency is not its timing but that it may energize on an unstable lock (D-14), at a power premium.
     */
    public static final TransportTimingProfile EMERGENCY = new TransportTimingProfile(6, 16, 28, 32, 40, 50, 60);

    /**
     * The least warning an involuntary transport gives before its commit, ticks (plan section 11.4, ADR-0156 D4): fixed
     * in code, so neither a rules file nor a tuning can bring it lower.
     */
    public static final int INVOLUNTARY_WARNING_FLOOR = 48;

    /** The involuntary transport's warning by default, ticks (3.2 s, D-13). */
    public static final int INVOLUNTARY_WARNING_DEFAULT = 64;

    /** The involuntary profile at its default warning: commit at tick 64. */
    public static final TransportTimingProfile INVOLUNTARY = involuntary(INVOLUNTARY_WARNING_DEFAULT);

    /**
     * The involuntary profile (plan section 11.4): the sequence starts when the warning is sent, and the commit comes
     * {@code warningTicks} later; the rest of the table keeps the standard profile's spacing around its commit.
     *
     * @param warningTicks ticks from the warning to the commit, at least {@link #INVOLUNTARY_WARNING_FLOOR}
     * @return the table
     * @throws IllegalArgumentException below the floor
     */
    public static TransportTimingProfile involuntary(int warningTicks) {
        if (warningTicks < INVOLUNTARY_WARNING_FLOOR) {
            throw new IllegalArgumentException("an involuntary transport warns at least " + INVOLUNTARY_WARNING_FLOOR
                    + " ticks before its commit, got " + warningTicks);
        }
        int commit = warningTicks;
        return new TransportTimingProfile(STANDARD.energyFieldStart(),
                commit - (STANDARD.commitTick() - STANDARD.dematerializeStart()),
                commit - (STANDARD.commitTick() - STANDARD.journalDeadline()), commit,
                commit + (STANDARD.controlReturnTick() - STANDARD.commitTick()),
                commit + (STANDARD.completeStart() - STANDARD.commitTick()),
                commit + (STANDARD.length() - STANDARD.commitTick()));
    }

    /** How far a passenger may drift from their slot before the commit without being interrupted, in metres. */
    public static final double SLOT_TOLERANCE_METRES = 0.5;

    public TransportTimingProfile {
        if (!(0 < energyFieldStart && energyFieldStart < dematerializeStart && dematerializeStart <= journalDeadline
                && journalDeadline < commitTick && commitTick < controlReturnTick && controlReturnTick <= completeStart
                && completeStart < length)) {
            throw new IllegalArgumentException("tick table out of order: " + energyFieldStart + ", "
                    + dematerializeStart + ", " + journalDeadline + ", " + commitTick + ", " + controlReturnTick + ", "
                    + completeStart + ", " + length);
        }
    }

    /**
     * The stage at a tick of the sequence.
     *
     * @param tick ticks since the accepted ENERGIZE, from 0
     * @return the stage that tick belongs to; {@link TransportStage#COMPLETING} from {@link #completeStart()} to the
     *     end of the sequence, and {@link TransportStage#COMPLETED} after it
     */
    public TransportStage stageAt(int tick) {
        if (tick < 0) {
            throw new IllegalArgumentException("tick must be non-negative, got " + tick);
        }
        if (tick < dematerializeStart) {
            return TransportStage.ENERGIZING;
        }
        if (tick < commitTick) {
            return TransportStage.DEMATERIALIZING;
        }
        if (tick == commitTick) {
            return TransportStage.COMMIT;
        }
        if (tick < completeStart) {
            return TransportStage.MATERIALIZING;
        }
        return tick < length ? TransportStage.COMPLETING : TransportStage.COMPLETED;
    }

    /**
     * Whether a passenger may move and act at a tick (the plan's passenger rule table, section 4.5a).
     *
     * @param tick ticks since the accepted ENERGIZE
     * @return false from tick 0 until {@link #controlReturnTick()}
     */
    public boolean passengerMayAct(int tick) {
        return tick < 0 || tick >= controlReturnTick;
    }

    /** @return the commit tick in seconds at 20 ticks a second */
    public double commitSeconds() {
        return commitTick / 20.0;
    }
}
