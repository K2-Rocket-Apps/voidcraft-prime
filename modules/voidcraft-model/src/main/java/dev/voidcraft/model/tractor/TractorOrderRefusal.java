package dev.voidcraft.model.tractor;

import java.util.Objects;

/**
 * Why the crew's newest tractor order on a seat's designation was refused (the owner's Aeternum bug, 1 January 2027):
 * the one line the Operations console says instead of nothing. It is told only to the seat that gave the order, and
 * only while that seat still designates the hull it was given for, for {@link #SHOWN_TICKS} at most.
 *
 * @param reason why, in the console's words
 * @param metres for {@link Reason#OUT_OF_RANGE}, how far the nearest emitter is from her, whole metres; else 0
 * @param reachMetres for {@link Reason#OUT_OF_RANGE}, how far that emitter reaches, whole metres; else 0
 * @param count which refusal this is, 0 to {@link #MAXIMUM_COUNT}, counting on and wrapping, so the same reason given
 *     again for a new order is told as new
 */
public record TractorOrderRefusal(Reason reason, int metres, int reachMetres, int count) {

    /** How long a refusal is told, server ticks: ten seconds. */
    public static final int SHOWN_TICKS = 200;

    /** The largest distance the wire carries; a farther one is told as this. */
    public static final int MAXIMUM_METRES = 0xFFFF;

    /** The largest count; the one after it is 0 (one byte on the wire). */
    public static final int MAXIMUM_COUNT = 0xFF;

    public TractorOrderRefusal {
        Objects.requireNonNull(reason, "reason");
        if (metres < 0 || metres > MAXIMUM_METRES || reachMetres < 0 || reachMetres > MAXIMUM_METRES) {
            throw new IllegalArgumentException("metres out of range");
        }
        if (count < 0 || count > MAXIMUM_COUNT) {
            throw new IllegalArgumentException("count out of range");
        }
    }

    /** The first refusal: count 0. */
    public TractorOrderRefusal(Reason reason, int metres, int reachMetres) {
        this(reason, metres, reachMetres, 0);
    }

    /**
     * @param number the refusal's number; only its low byte is kept
     * @return this refusal, as that one
     */
    public TractorOrderRefusal numbered(long number) {
        return new TractorOrderRefusal(reason, metres, reachMetres, (int) (number & MAXIMUM_COUNT));
    }

    /**
     * A refusal by one fault code, with a distance and a reach for an order no emitter reaches.
     *
     * @param code the code the order was refused for
     * @param metres the nearest emitter's distance to her, for {@link TractorFaultCode#OUT_OF_RANGE}
     * @param reachMetres that emitter's reach
     * @param busy whether every emitter that bears on her is busy with something else
     * @return the refusal
     */
    public static TractorOrderRefusal of(TractorFaultCode code, double metres, double reachMetres, boolean busy) {
        Objects.requireNonNull(code, "code");
        Reason reason = busy ? Reason.BUSY : Reason.of(code);
        if (reason != Reason.OUT_OF_RANGE) {
            return new TractorOrderRefusal(reason, 0, 0);
        }
        return new TractorOrderRefusal(reason, wholeMetres(metres), wholeMetres(reachMetres));
    }

    private static int wholeMetres(double metres) {
        if (!Double.isFinite(metres) || metres <= 0.0) {
            return 0;
        }
        return (int) Math.min(MAXIMUM_METRES, Math.round(metres));
    }

    /**
     * Why an order was refused, as the console says it. <b>Declaration order is wire order</b>: a new reason is
     * appended, never inserted.
     */
    public enum Reason {
        /** The seat designates nobody the ship's sensors resolve. */
        NO_DESIGNATION,
        /** The seat designates her, but holds no guiding lock on her yet. */
        NO_LOCK,
        /** Every emitter is too far from her. */
        OUT_OF_RANGE,
        /** One is near enough, but none faces her: the ship must turn. */
        OUT_OF_ARC,
        /** The ship's own hull is in every line that faces her. */
        OWN_HULL,
        /** Another hull is in the way. */
        SOMETHING_IN_THE_WAY,
        /** Nothing solid of her is on the emitters' lines. */
        NOTHING_ON_THE_LINE,
        /** Her shield turns the beam. */
        SHIELDED,
        /** She may not be taken (protection, or not hers to catch). */
        PROTECTED,
        /** The emitters that face her have no power. */
        NO_POWER,
        /** The emitters that face her are too hot and cooling. */
        TOO_HOT,
        /** Every emitter that faces her is busy with something else. */
        BUSY,
        /** The ship holds as many beams as she can. */
        LINK_CAP,
        /** No emitter aboard works. */
        NO_EMITTER,
        /** There is no dock point for her, or she does not fit it. */
        NO_DOCK,
        /** A beam cannot take her own ship. */
        SELF_TARGET,
        /** Any other refusal. */
        OTHER;

        /**
         * @param code a fault code
         * @return the reason it is told as
         */
        public static Reason of(TractorFaultCode code) {
            return switch (Objects.requireNonNull(code, "code")) {
                case NO_DESIGNATION -> NO_DESIGNATION;
                case NO_LOCK -> NO_LOCK;
                case OUT_OF_RANGE -> OUT_OF_RANGE;
                case OUT_OF_ARC -> OUT_OF_ARC;
                case OWN_HULL_OCCLUDED -> OWN_HULL;
                case LINE_OCCLUDED -> SOMETHING_IN_THE_WAY;
                case NO_HULL_ON_LINE -> NOTHING_ON_THE_LINE;
                case TARGET_SHIELDED -> SHIELDED;
                case TARGET_PROTECTED, CATCH_CONSENT -> PROTECTED;
                case POWER_LOST -> NO_POWER;
                case EMITTER_OVERHEATED -> TOO_HOT;
                case LINK_CAP -> LINK_CAP;
                case NO_EMITTER, EMITTER_OFFLINE, EMITTER_DESTROYED -> NO_EMITTER;
                case NO_DOCK_POINT, DOCK_UNFIT -> NO_DOCK;
                case SELF_TARGET -> SELF_TARGET;
                default -> OTHER;
            };
        }

        /**
         * The reason with this ordinal, as read off the wire.
         *
         * @param ordinal the stored value
         * @return the reason, or {@code null} when the value names none
         */
        public static Reason ofOrdinal(int ordinal) {
            Reason[] all = values();
            return ordinal >= 0 && ordinal < all.length ? all[ordinal] : null;
        }
    }
}
