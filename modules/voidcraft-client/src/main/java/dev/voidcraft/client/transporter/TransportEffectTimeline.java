package dev.voidcraft.client.transporter;

import dev.voidcraft.model.audio.CombatCue;
import java.util.ArrayList;
import java.util.List;

/**
 * What a transport looks and sounds like at each tick of its sequence (plan section 14.2), from the server's moments
 * alone: the sequence tick it reported, and whether it reported the commit and the end. Pure, so the rules that matter
 * most are tested: the passenger is never seen in two places, a success cue never sounds for an abort, and a late or
 * lagging client snaps to the server's moment rather than replay the film.
 *
 * <p>Stages (STANDARD profile): 0-5 precharge, 6-15 energy field, 16-31 dematerialize, 32 transfer, 33-49 materialize,
 * 50-59 completion. The passenger is hidden from tick 31 until the materialize begins at 33, the fallback dissolve of
 * section 14.4; the beam and its motes carry the effect around it.
 */
public final class TransportEffectTimeline {

    /** The last tick of the sequence. */
    public static final int LENGTH = 60;

    /** The commit tick. */
    public static final int COMMIT = 32;

    private TransportEffectTimeline() {
    }

    /**
     * @param tick the sequence tick
     * @param ended whether the server has ended it
     * @return the source column's strength, 0 to 1
     */
    public static double sourceColumn(int tick, boolean ended) {
        if (ended && tick < COMMIT) {
            return 0.0;
        }
        if (tick < 6) {
            return tick / 12.0;
        }
        if (tick < COMMIT) {
            return 0.5 + 0.5 * (tick - 6) / 25.0;
        }
        return Math.max(0.0, 1.0 - (tick - COMMIT) / 6.0);
    }

    /**
     * @param tick the sequence tick
     * @param committed whether the server reported the passengers moved
     * @return the destination column's strength, 0 to 1
     */
    public static double destinationColumn(int tick, boolean committed) {
        if (tick < 16) {
            return 0.0;
        }
        if (!committed) {
            return Math.min(0.4, (tick - 16) / 40.0);
        }
        if (tick < 50) {
            return 1.0 - 0.6 * Math.max(0, tick - 33) / 16.0;
        }
        return Math.max(0.0, 0.4 - (tick - 50) / 25.0);
    }

    /**
     * Whether a passenger is hidden: from tick 31 until the materialize begins, and only while the transport stands.
     *
     * @param tick the sequence tick
     * @param committed whether the server reported the passengers moved
     * @param ended whether the server ended it without anyone moved
     * @return whether to hide them
     */
    public static boolean hidden(int tick, boolean committed, boolean ended) {
        if (ended && !committed) {
            return false;
        }
        return tick >= 31 && tick < 33;
    }

    /**
     * How far a passenger's body, armour and held items have dissolved (plan section 14.2), 0 solid to 1 gone. At the
     * source the dissolve runs from tick 16 to at least 95% by tick 30 and is whole at 31; after the commit the body
     * reconstructs from tick 33 to solid at 49. A transport ended without the move leaves the passenger solid.
     *
     * @param tick the sequence tick, with its fraction
     * @param committed whether the server reported the passengers moved
     * @param ended whether the server ended it without anyone moved
     * @return the dissolve
     */
    public static double dissolve(double tick, boolean committed, boolean ended) {
        if (ended && !committed) {
            return 0.0;
        }
        if (!committed || tick < 33) {
            if (tick < 16) {
                return committed ? 1.0 : 0.0;
            }
            if (tick < 30) {
                return committed ? 1.0 : 0.95 * (tick - 16) / 14.0;
            }
            return tick < 31 && !committed ? 0.95 + 0.05 * (tick - 30) : 1.0;
        }
        if (tick >= 49) {
            return 0.0;
        }
        return 1.0 - (tick - 33) / 16.0;
    }

    /**
     * @param committed whether the passengers have moved
     * @return whether the dissolve runs from the feet upward (leaving), or from the head and feet toward the middle
     *     (arriving)
     */
    public static boolean fromFeet(boolean committed) {
        return !committed;
    }

    /**
     * The first-person shimmer over the passenger's view, 0 to 1.
     *
     * @param tick the sequence tick
     * @param reducedMotion whether the viewer asked for reduced motion
     * @return its strength
     */
    public static double vignette(int tick, boolean reducedMotion) {
        if (reducedMotion) {
            return 0.0;
        }
        if (tick >= 12 && tick < COMMIT) {
            return (tick - 12) / 20.0;
        }
        if (tick >= COMMIT && tick < 50) {
            return 1.0 - (tick - COMMIT) / 18.0;
        }
        return 0.0;
    }

    /**
     * The flash at the transfer: at most 150 ms, none in reduced-flash mode.
     *
     * @param tick the sequence tick
     * @param reducedFlash whether the viewer asked for reduced flashes
     * @return its strength, 0 to 1
     */
    public static double flash(int tick, boolean reducedFlash) {
        if (reducedFlash || tick < COMMIT || tick > COMMIT + 2) {
            return 0.0;
        }
        return 1.0 - (tick - COMMIT) / 3.0;
    }

    /**
     * The cues due between two ticks seen, never one for a moment the server has not reported.
     *
     * @param from the last tick drawn, exclusive; -1 before the first
     * @param to the tick now, inclusive
     * @param committed whether the server reported the passengers moved
     * @return the cues, in order
     */
    public static List<CombatCue> cues(int from, int to, boolean committed) {
        List<CombatCue> cues = new ArrayList<>();
        if (from < 0 && to < 6) {
            cues.add(CombatCue.TRANSPORTER_ENERGIZE);
        }
        if (from < 16 && to >= 16) {
            cues.add(CombatCue.TRANSPORTER_DEMATERIALIZE);
        }
        if (committed && from < 33 && to >= 33) {
            cues.add(CombatCue.TRANSPORTER_MATERIALIZE);
        }
        if (committed && from < 50 && to >= 50) {
            cues.add(CombatCue.TRANSPORTER_COMPLETE);
        }
        return cues;
    }
}
