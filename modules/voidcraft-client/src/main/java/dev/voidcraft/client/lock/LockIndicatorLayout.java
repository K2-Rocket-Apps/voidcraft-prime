package dev.voidcraft.client.lock;

import dev.voidcraft.client.lock.LockIndicatorPresentation.Readout;
import dev.voidcraft.client.lock.LockIndicatorPresentation.Tone;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.lock.LockState;

/**
 * The drawing decisions of the lock indicator: which ring, which text, how full, how tall.
 *
 * <p>Kept apart from the renderer so they are proved without a screen. What the renderer is left
 * with is turning these answers into rectangles and strings, and it takes every one of its numbers
 * from here. The pixel constants are in scaled GUI pixels and were chosen so a fully settled ring
 * still fits inside its own row ({@code LockIndicatorLayoutTest#aSettledRingFitsItsRow}), so
 * stacking rows can never overlap them.
 */
public final class LockIndicatorLayout {

    /** The ring's resting radius. */
    public static final int RING_RADIUS = 9;

    /** How much larger the ring is at the moment a lock is acquired, before it settles. */
    public static final int SETTLE_GROWTH_PIXELS = 3;

    /** How far a ring square reaches from its own centre. Squares are twice this wide. */
    public static final int SEGMENT_REACH = 1;

    /** The ring's centre, in both axes, from the row's top-left: room for a fully settled ring. */
    public static final int RING_CENTRE = RING_RADIUS + SETTLE_GROWTH_PIXELS + SEGMENT_REACH;

    /** Where the text column starts, clear of a fully settled ring. */
    public static final int TEXT_X = 2 * RING_CENTRE + 4;

    /** Height of a row before any detail line. */
    public static final int ROW_HEIGHT = 2 * RING_CENTRE;

    /** Height of each detail line: the reason, then the interference marker. */
    public static final int DETAIL_HEIGHT = 10;

    /** Width of the quality meter. */
    public static final int METER_WIDTH = 60;

    /** How bright a lost lock's ring is once its loss has finished landing, against the moment it broke. */
    private static final double LOST_RING_FLOOR = 0.55;

    private LockIndicatorLayout() {
    }

    /** How the acquisition ring is drawn. */
    public enum RingMode {
        /** Only the dim backing ring: nothing is held. */
        EMPTY,
        /** Filled clockwise as far as progress has got. */
        PROGRESS,
        /** Every segment lit: a lock that is held. */
        CLOSED,
        /**
         * Every segment but the gaps lit ({@link #brokenGap}): a lock that was held and is lost. The
         * ring is visibly broken, so a lost lock is told from a degraded one by shape as well as by its
         * word, never by colour or brightness alone (Issue #216).
         */
        BROKEN
    }

    /** How many consecutive ring segments form one lit run of a broken ring, and then one gap. */
    public static final int BROKEN_RUN = 2;

    /**
     * Whether one segment of a {@link RingMode#BROKEN} ring is a gap.
     *
     * @param segment the segment, 0 at twelve o'clock, increasing clockwise
     * @return true for every other run of {@link #BROKEN_RUN} segments
     */
    public static boolean brokenGap(int segment) {
        return Math.floorMod(segment, 2 * BROKEN_RUN) >= BROKEN_RUN;
    }

    /** What the text beside the quality meter says. */
    public enum StatusKind {
        /** The delivered quality, as a percentage and a word. */
        QUALITY,
        /** The acquisition progress, as a percentage. */
        PROGRESS,
        /** That the lock is not guiding. */
        NONE
    }

    /**
     * How a state's ring is drawn.
     *
     * @param state the published lock state
     * @return the ring mode; exhaustive, so a new state must be given a ring
     */
    public static RingMode ringModeOf(LockState state) {
        return switch (state) {
            case UNLOCKED, RELEASED -> RingMode.EMPTY;
            case ACQUIRING -> RingMode.PROGRESS;
            case LOCKED, DEGRADED -> RingMode.CLOSED;
            case BROKEN -> RingMode.BROKEN;
        };
    }

    /**
     * What the status text beside the meter says.
     *
     * @param readout the decided lock
     * @return quality while it guides, progress while it acquires, otherwise none
     */
    public static StatusKind statusOf(Readout readout) {
        if (readout.qualityVisible()) {
            return StatusKind.QUALITY;
        }
        return readout.progressVisible() ? StatusKind.PROGRESS : StatusKind.NONE;
    }

    /**
     * The ring's radius while it settles.
     *
     * @param settle {@code 1} at the moment of acquisition, falling to {@code 0}; clamped
     * @return the radius in pixels
     */
    public static int ringRadius(double settle) {
        double clamped = Double.isNaN(settle) ? 0.0 : Math.max(0.0, Math.min(1.0, settle));
        return RING_RADIUS + (int) Math.round(SETTLE_GROWTH_PIXELS * clamped);
    }

    /**
     * A ring drawn around something larger than a lock row's own ring — a contact's bracket on the
     * conformal overlay — settling out from its own base radius exactly as the row's ring does.
     *
     * @param baseRadius the settled radius in pixels, positive
     * @param settle {@code 1} at the moment of acquisition, falling to {@code 0}; clamped
     * @return the radius in pixels
     */
    public static int ringRadiusAround(int baseRadius, double settle) {
        if (baseRadius < 1) {
            throw new IllegalArgumentException("radius must be positive, got " + baseRadius);
        }
        return baseRadius + ringRadius(settle) - RING_RADIUS;
    }

    /** How far outside its settled radius an acquiring lock ring starts, in pixels (ADR-0078 D5). */
    public static final int CLOSE_REACH_PIXELS = 12;

    /**
     * The lock-on ring's radius as it closes (ADR-0078 D5): an acquiring ring starts
     * {@link #CLOSE_REACH_PIXELS} outside its settled radius and closes in as the acquisition fills, so
     * the ring visibly tightens on the target; at {@code LOCKED} it is at its settled radius, where the
     * lock's own settle snaps it. A viewer who reduced motion sees the settled ring throughout, filling.
     *
     * @param baseRadius the settled radius in pixels, positive
     * @param state the lock's state
     * @param shownProgress the acquisition as drawn, {@code [0, 1]}; clamped, NaN is none
     * @param motionReduced whether the viewer reduced motion
     * @return the radius to draw the ring at, before the lock's own settle
     */
    public static int closingRadius(int baseRadius, dev.voidcraft.model.lock.LockState state, double shownProgress,
            boolean motionReduced) {
        if (baseRadius < 1) {
            throw new IllegalArgumentException("radius must be positive, got " + baseRadius);
        }
        if (motionReduced || state != dev.voidcraft.model.lock.LockState.ACQUIRING) {
            return baseRadius;
        }
        double progress = Double.isNaN(shownProgress) ? 0.0 : Math.max(0.0, Math.min(1.0, shownProgress));
        return baseRadius + (int) Math.round(CLOSE_REACH_PIXELS * (1.0 - progress));
    }

    /**
     * How strongly to draw the flash a lock-on ring snaps with when the lock is made: the lock's own
     * settle, and nothing for a viewer who reduced motion or flashing.
     *
     * @param state the lock's state
     * @param settle {@code 1} at the moment of acquisition, falling to {@code 0}
     * @param motionReduced whether the viewer reduced motion
     * @param flashReduced whether the viewer reduced flashing
     * @return 0 to 1
     */
    public static double snapFlash(dev.voidcraft.model.lock.LockState state, double settle, boolean motionReduced,
            boolean flashReduced) {
        if (motionReduced || flashReduced || state != dev.voidcraft.model.lock.LockState.LOCKED
                || Double.isNaN(settle)) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, settle));
    }

    /**
     * How many pixels of the quality meter are filled.
     *
     * @param shownQuality the eased quality in {@code [0, 1]}; clamped, and NaN is empty
     * @return whole pixels, {@code 0} through {@link #METER_WIDTH}
     */
    public static int meterFill(double shownQuality) {
        double clamped = Double.isNaN(shownQuality) ? 0.0 : Math.max(0.0, Math.min(1.0, shownQuality));
        return (int) Math.round(clamped * METER_WIDTH);
    }

    /**
     * How strongly the ring's lit segments are drawn, as a blend from the dim ring to the tone.
     *
     * <p>A lost lock's ring is at full strength when the loss lands and settles to a steady, dimmer
     * level as {@code lossFade} runs out. Everything else follows the pulse alone.
     *
     * @param state the published lock state
     * @param lossFade {@code 1} when the loss landed, falling to {@code 0}
     * @param pulse the attention pulse, {@code 1} when steady
     * @return the blend in {@code [0, 1]}
     */
    public static double ringIntensity(LockState state, double lossFade, double pulse) {
        if (state != LockState.BROKEN) {
            return pulse;
        }
        double settled = LOST_RING_FLOOR + (1.0 - LOST_RING_FLOOR) * Math.max(0.0, Math.min(1.0, lossFade));
        return settled * pulse;
    }

    /**
     * Whether a tone draws attention with a pulse.
     *
     * @param tone how loudly the lock reads
     * @return true only for warnings and losses
     */
    public static boolean pulses(Tone tone) {
        return tone == Tone.WARNING || tone == Tone.CRITICAL;
    }

    /**
     * How loudly the interference marker reads.
     *
     * @param band the published interference band
     * @return a warning for light interference and critical for anything harder
     */
    public static Tone jamTone(InterferenceBand band) {
        return band == InterferenceBand.LIGHT ? Tone.WARNING : Tone.CRITICAL;
    }

    /**
     * How many detail lines a row shows below its main body.
     *
     * @param readout the decided lock
     * @return one for the reason and one for interference, when each is shown
     */
    public static int detailLines(Readout readout) {
        return (readout.causeVisible() ? 1 : 0) + (readout.jamVisible() ? 1 : 0);
    }

    /**
     * The height a row takes, so a caller can stack the next one below it.
     *
     * @param readout the decided lock
     * @return the row height in pixels
     */
    public static int rowHeight(Readout readout) {
        return ROW_HEIGHT + detailLines(readout) * DETAIL_HEIGHT;
    }
}
