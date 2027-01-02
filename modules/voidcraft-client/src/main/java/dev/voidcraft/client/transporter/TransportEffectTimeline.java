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
 *
 * <p>Every curve takes the tick with its fraction, so a frame between two ticks draws between their values; at whole
 * ticks each is what it was before #1114. An abort never brightens anything: from the tick it was cut at, the source
 * column, its ring, its ribbons, the dissolve and the anchor keep the value they had there and fall with
 * {@link #cutShare} to nothing over {@value #CUT_TICKS} ticks, however far the clock runs on.
 */
public final class TransportEffectTimeline {

    /** The last tick of the sequence. */
    public static final int LENGTH = 60;

    /** The commit tick. */
    public static final int COMMIT = 32;

    /** How many ticks an aborted beam takes to go. */
    public static final int CUT_TICKS = 12;

    /** The standard tick of a transport nothing cut, and the ticks since that: under 0. */
    public static final double NOT_CUT = -1.0;

    private TransportEffectTimeline() {
    }

    /**
     * How much of what an aborted beam showed at its cut is left: all of it at the cut, falling smoothly to nothing
     * {@value #CUT_TICKS} ticks later.
     *
     * @param since ticks since the cut, with their fraction; under 0 before it
     * @return the share, 1 to 0
     */
    public static double cutShare(double since) {
        if (since <= 0.0) {
            return 1.0;
        }
        if (since >= CUT_TICKS) {
            return 0.0;
        }
        double x = since / CUT_TICKS;
        return 1.0 - x * x * (3.0 - 2.0 * x);
    }

    /**
     * @param tick the standard tick, with its fraction
     * @return the source column's strength, 0 to 1, for a transport nothing cut
     */
    public static double sourceColumn(double tick) {
        if (tick < 6) {
            return Math.max(0.0, tick / 12.0);
        }
        if (tick < COMMIT) {
            return Math.min(1.0, 0.5 + 0.5 * (tick - 6) / 25.0);
        }
        return Math.max(0.0, 1.0 - (tick - COMMIT) / 6.0);
    }

    /**
     * @param tick the standard tick, with its fraction
     * @param cut the standard tick it was aborted at, under 0 when it was not
     * @param since ticks since the abort
     * @return the source column's strength, 0 to 1
     */
    public static double sourceColumn(double tick, double cut, double since) {
        return cut < 0.0 ? sourceColumn(tick) : sourceColumn(cut) * cutShare(since);
    }

    /**
     * @param tick the standard tick, with its fraction
     * @param committed whether the server reported the passengers moved
     * @return the destination column's strength, 0 to 1, for a transport nothing cut
     */
    public static double destinationColumn(double tick, boolean committed) {
        if (tick < 16) {
            return 0.0;
        }
        if (!committed) {
            return Math.min(0.4, (tick - 16) / 40.0);
        }
        if (tick < 50) {
            return 1.0 - 0.6 * Math.max(0.0, tick - 33) / 16.0;
        }
        return Math.max(0.0, 0.4 - (tick - 50) / 25.0);
    }

    /**
     * @param tick the standard tick, with its fraction
     * @param committed whether the server reported the passengers moved
     * @param cut the standard tick it was aborted at, under 0 when it was not
     * @param since ticks since the abort
     * @return the destination column's strength, 0 to 1
     */
    public static double destinationColumn(double tick, boolean committed, double cut, double since) {
        return cut < 0.0 ? destinationColumn(tick, committed) : destinationColumn(cut, false) * cutShare(since);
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
     * reconstructs from tick 33 to solid at 49. A transport ended without the move gives the passenger back: from what
     * they were at the cut to solid over {@value #CUT_TICKS} ticks.
     *
     * @param tick the standard tick, with its fraction
     * @param committed whether the server reported the passengers moved
     * @param cut the standard tick it was aborted at, under 0 when it was not
     * @param since ticks since the abort
     * @return the dissolve
     */
    public static double dissolve(double tick, boolean committed, double cut, double since) {
        if (cut >= 0.0) {
            return dissolve(cut, false, NOT_CUT, NOT_CUT) * cutShare(since);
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
     * @param tick the standard tick, with its fraction
     * @param reducedMotion whether the viewer asked for reduced motion
     * @return its strength
     */
    public static double vignette(double tick, boolean reducedMotion) {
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
     * The flash at the transfer: three ticks, 150 ms, none in reduced-flash mode.
     *
     * @param tick the standard tick, with its fraction
     * @param reducedFlash whether the viewer asked for reduced flashes
     * @return its strength, 0 to 1
     */
    public static double flash(double tick, boolean reducedFlash) {
        if (reducedFlash || tick < COMMIT || tick >= COMMIT + 3) {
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

    /**
     * Where a sequence tick falls on the standard table (plan section 14.2): an involuntary transport, whose commit
     * follows its warning, stretches stages 1 to 3 to fill it and keeps the standard spacing after its commit.
     *
     * @param tick the server's sequence tick, with its fraction
     * @param commitTick the operation's commit tick
     * @return the standard table's tick
     */
    public static double standardTick(double tick, int commitTick) {
        if (commitTick <= 0 || commitTick == COMMIT) {
            return tick;
        }
        if (tick <= commitTick) {
            return tick * COMMIT / commitTick;
        }
        return tick - commitTick + COMMIT;
    }

    /**
     * @param tick the server's sequence tick
     * @param commitTick the operation's commit tick
     * @return the standard table's whole tick, never running ahead of the stretched one
     */
    public static int standardTick(int tick, int commitTick) {
        return (int) Math.floor(standardTick((double) tick, commitTick));
    }

    /**
     * The six helical ribbons around the source slot (plan section 14.2, stage 2): they rise from tick 6, stand to the
     * commit, and go with the column.
     *
     * @param tick the standard tick, with its fraction
     * @param committed whether the server reported the passengers moved
     * @param cut the standard tick it was aborted at, under 0 when it was not
     * @param since ticks since the abort
     * @return their strength, 0 to 1
     */
    public static double ribbons(double tick, boolean committed, double cut, double since) {
        if (cut >= 0.0) {
            return ribbons(cut, false, NOT_CUT, NOT_CUT) * cutShare(since);
        }
        if (tick < 6 || tick >= COMMIT + 2) {
            return 0.0;
        }
        if (tick < 16) {
            return (tick - 6) / 10.0;
        }
        if (tick < COMMIT) {
            return 1.0;
        }
        return 1.0 - (tick - COMMIT) / 2.0;
    }

    /**
     * How far the ribbons have turned: half a turn a second, none in reduced motion.
     *
     * @param tick the standard tick
     * @param reducedMotion whether the viewer asked for reduced motion
     * @return the angle, radians
     */
    public static double ribbonAngle(double tick, boolean reducedMotion) {
        return reducedMotion ? 0.0 : tick * Math.PI / 20.0;
    }

    /**
     * The floor ring decal under the source slot: it expands over the precharge and goes with the column.
     *
     * @param tick the standard tick, with its fraction
     * @param committed whether the server reported the passengers moved
     * @param cut the standard tick it was aborted at, under 0 when it was not
     * @param since ticks since the abort
     * @return its radius share, 0 to 1 (0 when it is not drawn)
     */
    public static double sourceRing(double tick, boolean committed, double cut, double since) {
        if (cut >= 0.0) {
            return sourceRing(cut, false, NOT_CUT, NOT_CUT) * cutShare(since);
        }
        if (tick < 6) {
            return 0.3 + 0.7 * tick / 6.0;
        }
        if (tick < COMMIT + 6) {
            return 1.0;
        }
        return 0.0;
    }

    /**
     * The anchor at the destination slot (plan section 14.2): a faint spark over the precharge, a disc on the floor
     * from tick 6, a bright pulse at the commit, gone by the completion's end; for an abort it fades from what it was.
     *
     * @param tick the standard tick, with its fraction
     * @param committed whether the server reported the passengers moved
     * @param cut the standard tick it was aborted at, under 0 when it was not
     * @param since ticks since the abort
     * @return its brightness, 0 to 1 (above 1 for the commit's pulse, at most 1.6)
     */
    public static double anchor(double tick, boolean committed, double cut, double since) {
        if (cut >= 0.0) {
            return anchor(cut, false, NOT_CUT, NOT_CUT) * cutShare(since);
        }
        if (tick < 6) {
            return 0.15;
        }
        if (tick < COMMIT) {
            return 0.15 + 0.6 * Math.min(1.0, (tick - 6) / 10.0);
        }
        if (!committed) {
            return 0.75;
        }
        if (tick < COMMIT + 3) {
            return 1.6 - 0.3 * (tick - COMMIT);
        }
        if (tick < 50) {
            return 0.75;
        }
        return Math.max(0.0, 0.75 * (1.0 - (tick - 50) / 10.0));
    }

    /**
     * An emergency extraction's amber pulse (plan section 14.2): twice a second, as a share of the beam's colour.
     *
     * @param tick the server's sequence tick, with its fraction
     * @return its weight, 0 to 1
     */
    public static double emergencyPulse(double tick) {
        return 0.5 + 0.5 * Math.sin(tick * Math.PI / 5.0);
    }
}
