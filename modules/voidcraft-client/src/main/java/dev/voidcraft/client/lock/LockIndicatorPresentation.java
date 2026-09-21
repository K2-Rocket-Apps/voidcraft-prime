package dev.voidcraft.client.lock;

import dev.voidcraft.client.sensor.ScienceHudPresentation.LockRow;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.lock.LockCause;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.ScanTier;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * What one published lock looks like to the seat that holds it: the pure derivation behind the lock
 * indicator, shared by every surface that draws one.
 *
 * <p><b>The row is the whole input.</b> {@link LockRow} is already the observer's own, already
 * narrowed on the server, and this class only decides how to read it. It never computes a state, a
 * progress, or a quality of its own: a lock that says {@code ACQUIRING} at 1000 permille is drawn as
 * an acquisition, because a client-side guess that "full progress means locked" would be a client
 * advancing a lock the server has not committed. The one thing it may be handed beyond the row is
 * the reason a lock broke, which the wire carries for a single tick — see
 * {@link #readoutOf(LockRow, Optional)}.
 *
 * <p><b>The progression uses the real {@link LockState} members</b> and no vocabulary of its own.
 * "No target" and "released" are {@code UNLOCKED} and {@code RELEASED}, "lost" is {@code BROKEN}, and
 * "jammed" is not a state at all: it is a {@link CauseKind}, because the server itself says a jammer
 * degrades and stalls but never breaks a lock in one tick. The three things the issue asks a crew to
 * tell apart are read as {@code docs/dev-commands.md} already reads them:
 *
 * <ul>
 *   <li><b>jammed</b> — the committed cause is {@link LockCause#INTERFERENCE};
 *   <li><b>contact lost</b> — {@link LockCause#SIGNAL_LOST} or {@link LockCause#KNOWLEDGE_LOST};
 *   <li><b>never classified</b> — an acquisition that gained nothing ({@code ACQUIRING},
 *       {@link LockCause#PROGRESS}, progress zero) <em>on a contact whose own scan tier is below
 *       {@link ScanTier#BETTER}</em>. Below the acquire threshold the server decays progress towards
 *       zero and reports {@code PROGRESS}, and ADR-0040 D1 sets the acquire threshold above what a
 *       basic-tier detection can ever produce, so for such a contact classification is the fix.
 *       The same row on a well-scanned contact is only a {@link CauseKind#WEAK_TRACK}: range,
 *       aspect, age, or a relock decaying its head start all produce it, and telling that crew to
 *       classify a contact they already have would be wrong. The tier is the observer's own, from
 *       the same report, so this discloses nothing new.
 * </ul>
 *
 * <p>A fourth thing a crew is owed telling apart from a loss, Issue #182: clearing or switching a
 * designation retains the lock and breaks it, exactly as a real signal loss does, but with cause
 * {@link LockCause#UNDESIGNATED} rather than {@code SIGNAL_LOST}. It reads as its own
 * {@link CauseKind#UNDESIGNATED} — an idle tone rather than critical, and no {@code LOCK_LOST} cue
 * (see {@link LockTracker}) — because a crew that let go on purpose did not lose anything.
 *
 * <p>Jamming has a second, independent channel: the {@link InterferenceBand} on the row, shown
 * whenever it is not {@code NONE}. A band says how hard the suite is being worked; the cause says
 * whether that changed the outcome. A jammer that has not yet mattered is still felt.
 *
 * <p>Engine-agnostic: no Minecraft type appears here, so all of it is exercised without a client.
 */
public final class LockIndicatorPresentation {

    /** Lowest delivered quality, in permille, that reads as a medium lock rather than a weak one. */
    public static final int MEDIUM_QUALITY_FLOOR_PERMILLE = 400;

    /** Lowest delivered quality, in permille, that reads as a strong lock. */
    public static final int HIGH_QUALITY_FLOOR_PERMILLE = 700;

    /** Lang key for the heading line: the contact, then the state word. */
    public static final String HEAD_KEY = "voidcraft.lock.head";

    /** Lang key for the quality readout: whole percent, then the band word. */
    public static final String QUALITY_LABEL_KEY = "voidcraft.lock.quality_label";

    /** Lang key for the acquisition readout: whole percent. */
    public static final String PROGRESS_LABEL_KEY = "voidcraft.lock.progress_label";

    /** Lang key for the interference marker: the band word. */
    public static final String JAM_LABEL_KEY = "voidcraft.lock.jam_label";

    private LockIndicatorPresentation() {
    }

    /**
     * How loudly a lock should read, independent of colour: the channel a palette maps to a hue.
     */
    public enum Tone {
        /** Nothing held: no lock yet, or one that has ended. */
        IDLE,
        /** An acquisition that is gaining. */
        PROGRESS,
        /** A lock held at or above the hold threshold. */
        GOOD,
        /** Something is wrong but the lock may still be saved: degraded, jammed, or a weak track. */
        WARNING,
        /** The lock is lost. */
        CRITICAL
    }

    /**
     * A coarse reading of delivered quality, for a colour and a word beside the continuous meter.
     *
     * <p>Presentation bands only. They are not the server's acquire, hold, or break thresholds —
     * those are tuning the client is never sent — so nothing here claims to know where a lock will
     * degrade. The edges sit on multiples of the wire's 100-permille disclosure step, so a
     * published value never straddles two bands.
     */
    public enum QualityBand {
        /** The lock delivers nothing, because it is not guiding. */
        NONE,
        /** Guiding, but weakly. */
        LOW,
        /** Guiding adequately. */
        MEDIUM,
        /** Guiding well. */
        HIGH
    }

    /**
     * Why a lock reads the way it does, grouped into the reasons a crew acts differently on.
     *
     * <p>Every {@link LockCause} lands in exactly one of these, and a new cause that has not been
     * placed fails to compile in {@link #kindOf}. The grouping is a presentation choice; the
     * committed cause is still carried on the {@link Readout}.
     */
    public enum CauseKind {
        /** Nothing to explain: the lock is doing what a lock does. */
        CLEAN,
        /** An acquisition that gained nothing on a contact that has not been scanned deeply enough to lock. */
        UNCLASSIFIED,
        /** An acquisition that gained nothing on a contact that is well known: the track itself is weak. */
        WEAK_TRACK,
        /** Quality fell below what a held lock needs, for reasons other than jamming. */
        WEAKENING,
        /** Electronic warfare is what changed the outcome. */
        JAMMED,
        /** The signal collapsed, or the contact stopped being plotted. */
        CONTACT_LOST,
        /** The crew cleared or changed the designation: a deliberate release, not a loss. */
        UNDESIGNATED,
        /** A degraded lock stayed degraded until its grace ran out. */
        GRACE_EXPIRED,
        /** A lost lock still held for reacquisition, whose reason is no longer published. */
        RETAINED,
        /** The lock has ended for good: released, expired, target gone, or session over. */
        RELEASED
    }

    /**
     * One lock, fully decided for display. Everything a surface draws comes from here, so no
     * surface re-decides what a state means.
     *
     * @param contact the observer's own handle on the locked contact
     * @param state the published lifecycle state
     * @param committedCause the published cause of the last transition
     * @param cause that cause grouped into the reason a crew acts on, after any remembered loss
     * @param tone how loudly the lock reads
     * @param progressVisible whether an acquisition arc is meaningful, true only while acquiring
     * @param progressPermille published acquisition progress, 0 to 1000
     * @param qualityVisible whether the lock delivers a quality to show, true only while guiding
     * @param qualityPermille published delivered quality, 0 to 1000, in the wire's tenths
     * @param qualityBand the coarse reading of that quality
     * @param jamming the published interference band against this lock
     * @param stateKey lang key for the state word
     * @param causeKey lang key for the reason sentence
     * @param qualityKey lang key for the quality band word
     * @param jamKey lang key for the interference band word
     */
    public record Readout(
            ContactToken contact,
            LockState state,
            LockCause committedCause,
            CauseKind cause,
            Tone tone,
            boolean progressVisible,
            int progressPermille,
            boolean qualityVisible,
            int qualityPermille,
            QualityBand qualityBand,
            InterferenceBand jamming,
            String stateKey,
            String causeKey,
            String qualityKey,
            String jamKey) {

        /**
         * Whether the reason line is worth showing: whenever the lock is not simply clean.
         *
         * @return true when {@link #cause} is anything but {@link CauseKind#CLEAN}
         */
        public boolean causeVisible() {
            return cause != CauseKind.CLEAN;
        }

        /**
         * Whether the suite is being interfered with on this lock at all.
         *
         * @return true when the band is not {@link InterferenceBand#NONE}
         */
        public boolean jamVisible() {
            return jamming != InterferenceBand.NONE;
        }

        /**
         * The delivered quality as the whole percent a crew reads.
         *
         * @return the published quality in percent; never finer than the wire disclosed
         */
        public int qualityPercent() {
            return qualityPermille / 10;
        }
    }

    /**
     * Decides how one published lock is drawn.
     *
     * <p>{@code lossCause} exists for one reason. The server overwrites a broken lock's cause with
     * {@link LockCause#RETAINED} on the tick after it breaks, so the reason for the loss is on the
     * wire for one tick and gone from every report after it. A crew that looks up a beat late would
     * otherwise learn that they lost the lock and never why. The caller — the tracker, which saw the
     * break go by — passes the loss cause it remembered; a caller that never saw it passes empty and
     * the readout says only that the lock is retained. It is a published value held over, never a
     * guess, and a fresh committed cause always outranks it.
     *
     * @param row the published lock row, already the observer's own
     * @param lossCause the loss cause seen when this lock broke, if the caller saw it
     * @return the readout, with the contact's tier unknown
     */
    public static Readout readoutOf(LockRow row, Optional<LockCause> lossCause) {
        return readoutOf(row, lossCause, Optional.empty());
    }

    /**
     * Decides how one published lock is drawn, knowing how deeply its contact has been scanned.
     *
     * <p>The tier only ever changes one reading: whether an acquisition that gained nothing asks
     * for the contact to be classified ({@link CauseKind#UNCLASSIFIED}) or only says the track is
     * weak ({@link CauseKind#WEAK_TRACK}). With the tier unknown it makes no claim about
     * classification and says the latter.
     *
     * @param row the published lock row, already the observer's own
     * @param lossCause the loss cause seen when this lock broke, if the caller saw it
     * @param contactTier the observer's own scan tier on this contact, from the same report, if known
     * @return the readout
     */
    public static Readout readoutOf(LockRow row, Optional<LockCause> lossCause, Optional<ScanTier> contactTier) {
        Objects.requireNonNull(row, "row");
        Objects.requireNonNull(lossCause, "lossCause");
        Objects.requireNonNull(contactTier, "contactTier");
        LockState state = row.state();
        CauseKind kind = kindOf(state, row.cause(), row.progressPermille(), lossCause, contactTier);
        boolean guiding = state.guiding();
        QualityBand band = guiding
                ? (row.qualityPermille() == 0 ? QualityBand.LOW : bandOf(row.qualityPermille()))
                : QualityBand.NONE;
        return new Readout(
                row.contact(),
                state,
                row.cause(),
                kind,
                toneOf(state, kind),
                state == LockState.ACQUIRING,
                row.progressPermille(),
                guiding,
                row.qualityPermille(),
                band,
                row.interference(),
                key("voidcraft.lock.state.", state),
                key("voidcraft.lock.reason.", kind),
                key("voidcraft.lock.quality.", band),
                key("voidcraft.ewar.band.", row.interference()));
    }

    /**
     * The coarse reading of one delivered quality.
     *
     * @param qualityPermille delivered quality, 0 to 1000
     * @return {@link QualityBand#NONE} at zero, then low, medium, and high
     */
    public static QualityBand bandOf(int qualityPermille) {
        if (qualityPermille <= 0) {
            return QualityBand.NONE;
        }
        if (qualityPermille < MEDIUM_QUALITY_FLOOR_PERMILLE) {
            return QualityBand.LOW;
        }
        if (qualityPermille < HIGH_QUALITY_FLOOR_PERMILLE) {
            return QualityBand.MEDIUM;
        }
        return QualityBand.HIGH;
    }

    /**
     * Whether a cause is one that ends a guiding lock, and so is worth remembering once the wire
     * stops saying it.
     *
     * @param cause a committed cause
     * @return true for the causes that break a held lock
     */
    public static boolean isLossCause(LockCause cause) {
        Objects.requireNonNull(cause, "cause");
        return cause == LockCause.SIGNAL_LOST
                || cause == LockCause.KNOWLEDGE_LOST
                || cause == LockCause.GRACE_EXPIRED
                || cause == LockCause.UNDESIGNATED;
    }

    private static CauseKind kindOf(
            LockState state,
            LockCause cause,
            int progressPermille,
            Optional<LockCause> lossCause,
            Optional<ScanTier> contactTier) {
        return switch (cause) {
            case DESIGNATED, ACQUIRED, SUSTAINED, QUALITY_RECOVERED, REACQUIRED -> CauseKind.CLEAN;
            case PROGRESS -> state != LockState.ACQUIRING || progressPermille != 0
                    ? CauseKind.CLEAN
                    : (contactTier.map(tier -> !tier.atLeast(ScanTier.BETTER)).orElse(false)
                            ? CauseKind.UNCLASSIFIED
                            : CauseKind.WEAK_TRACK);
            case QUALITY_FELL -> CauseKind.WEAKENING;
            case INTERFERENCE -> CauseKind.JAMMED;
            case SIGNAL_LOST, KNOWLEDGE_LOST -> CauseKind.CONTACT_LOST;
            case UNDESIGNATED -> CauseKind.UNDESIGNATED;
            case GRACE_EXPIRED -> CauseKind.GRACE_EXPIRED;
            case RETAINED -> lossCause.map(LockIndicatorPresentation::keptLossKind).orElse(CauseKind.RETAINED);
            case EXPIRED, TARGET_GONE, RELEASED_BY_CREW, OBSERVER_RETIRED -> CauseKind.RELEASED;
        };
    }

    private static CauseKind keptLossKind(LockCause remembered) {
        return switch (remembered) {
            case SIGNAL_LOST, KNOWLEDGE_LOST -> CauseKind.CONTACT_LOST;
            case UNDESIGNATED -> CauseKind.UNDESIGNATED;
            case GRACE_EXPIRED -> CauseKind.GRACE_EXPIRED;
            default -> CauseKind.RETAINED;
        };
    }

    private static Tone toneOf(LockState state, CauseKind kind) {
        return switch (state) {
            case UNLOCKED, RELEASED -> Tone.IDLE;
            case ACQUIRING -> kind == CauseKind.UNCLASSIFIED
                    || kind == CauseKind.WEAK_TRACK
                    || kind == CauseKind.JAMMED
                    ? Tone.WARNING
                    : Tone.PROGRESS;
            case LOCKED -> Tone.GOOD;
            case DEGRADED -> Tone.WARNING;
            case BROKEN -> kind == CauseKind.UNDESIGNATED ? Tone.IDLE : Tone.CRITICAL;
        };
    }

    private static String key(String prefix, Enum<?> constant) {
        return prefix + constant.name().toLowerCase(Locale.ROOT);
    }
}
