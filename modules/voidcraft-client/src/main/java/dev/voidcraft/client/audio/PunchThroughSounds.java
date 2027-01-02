package dev.voidcraft.client.audio;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * When a punch-through's explosion is heard (ADR-0108 Amendment 2): as the jet reaches her hull, the moment
 * {@code PunchThroughs} bursts it, not in the tick the packet came. It waits on the picture's own clock (seconds,
 * slowed with the simulation by {@code /voidcraftdev timescale}), from the same start the picture is given, so the
 * two agree in normal time and in slow motion.
 *
 * <p>That is also what lets it be heard at all. The server sends the round's own impact event and the
 * punch-through in the same tick, and both play {@link dev.voidcraft.model.audio.CombatCue#EXPLOSION}, whose
 * budget admits one a tick ({@link CombatCueProfile}); played together, the second would be refused. The wait
 * follows {@code PunchThroughs.travel()}: the distance at 900 m/s, held to 0.05 to 0.22 s, and it is never played
 * in the client tick it was told. Points are in the struck ship's own space, so the sound is placed through her
 * transform when it plays.
 *
 * <p>The hull impact the server sends for the same hit gives way to it, but only to an explosion that really plays.
 * A knock beside one still waiting is held on it ({@link #knock}); when its moment comes and the explosion is
 * refused (its budget is three voices of 48 ticks, so a salvo fills it), out of earshot, silenced or has no ship to
 * sound from, the held knock plays instead, so a carried hit is never silent at her hull. Once one has played
 * ({@link ImpactSoundGate}), a knock beside it that comes a moment later is not played over it.
 *
 * <p>At most {@link #MOST} wait; the oldest gives way, and its knocks play. One thread only.
 */
public final class PunchThroughSounds {

    /** The most waiting at once. */
    static final int MOST = 8;
    private static final double JET_METRES_PER_SECOND = 900.0;
    private static final double LEAST_SECONDS = 0.05;
    private static final double MOST_SECONDS = 0.22;
    /** How far past the clock a burst may fall and still count as within the frames to come, seconds. */
    private static final double SAME_MOMENT = 1e-9;

    /**
     * One to play now.
     *
     * @param ship the struck ship's id
     * @param x the hull point, her own space
     * @param y the hull point's y
     * @param z the hull point's z
     * @param share how much of the round was left, 0 to 1
     */
    public record Due(long ship, double x, double y, double z, double share) {
    }

    private record Waiting(Due due, long told, double at, List<Runnable> knocks) {

        void knock() {
            knocks.forEach(Runnable::run);
        }
    }

    private final Deque<Waiting> waiting = new ArrayDeque<>();
    private final ImpactSoundGate heard = new ImpactSoundGate();

    /**
     * How long the jet takes from the bubble to her hull, as the picture draws it.
     *
     * @param metres from the strike on the bubble to the hull point
     * @return seconds of the picture's clock, 0.05 to 0.22; 0.05 for an unreadable distance
     */
    public static double travelSeconds(double metres) {
        if (!Double.isFinite(metres)) {
            return LEAST_SECONDS;
        }
        return Math.max(LEAST_SECONDS, Math.min(MOST_SECONDS, metres / JET_METRES_PER_SECOND));
    }

    /**
     * A punch-through was told of.
     *
     * @param ship the struck ship's id
     * @param x the hull point, her own space
     * @param y the hull point's y
     * @param z the hull point's z
     * @param share how much of the round was left
     * @param tick the client tick it was told in
     * @param start the picture's clock as it was told, the start the picture is given, seconds
     * @param travel from {@link #travelSeconds(double)}
     */
    public void queue(long ship, double x, double y, double z, double share, long tick, double start, double travel) {
        double wait = Double.isFinite(travel) ? Math.max(0.0, travel) : LEAST_SECONDS;
        waiting.addLast(new Waiting(new Due(ship, x, y, z, share), tick, start + wait, new ArrayList<>(1)));
        while (waiting.size() > MOST) {
            // Its explosion will never play now, so what it held must.
            waiting.removeFirst().knock();
        }
    }

    /**
     * Hands over, once each, every one whose moment has come. One that plays is remembered, and the knocks held on
     * it are given up; one that does not play has its knocks played.
     *
     * @param tick the client tick
     * @param until the picture's clock at the end of the frames this tick is followed by, seconds: one whose burst
     *     falls before it is heard now, as those frames draw it
     * @param play plays it, and says whether it really played
     */
    public void due(long tick, double until, Predicate<Due> play) {
        Objects.requireNonNull(play, "play");
        List<Waiting> now = new ArrayList<>();
        for (Iterator<Waiting> it = waiting.iterator(); it.hasNext(); ) {
            Waiting one = it.next();
            if (one.told() < tick && until > one.at() + SAME_MOMENT) {
                it.remove();
                now.add(one);
            }
        }
        for (Waiting one : now) {
            Due due = one.due();
            if (play.test(due)) {
                heard.punched(due.ship(), due.x(), due.y(), due.z(), tick);
            } else {
                one.knock();
            }
        }
    }

    /**
     * The hull impact of a hit asks whether its knock gives way to a punch-through's explosion here.
     *
     * @param ship the struck ship's id
     * @param x the struck point, her own space
     * @param y the point's y
     * @param z the point's z
     * @param tick the client tick
     * @param knock what plays the knock, if it must play later
     * @return true when this took it over: it is held on an explosion still waiting, to be played if that one does
     *     not play, or it is given up for one that has just played; false when the caller plays it now
     */
    public boolean knock(long ship, double x, double y, double z, long tick, Runnable knock) {
        Objects.requireNonNull(knock, "knock");
        for (Waiting one : waiting) {
            Due due = one.due();
            if (due.ship() == ship && ImpactSoundGate.near(due.x() - x, due.y() - y, due.z() - z)) {
                one.knocks().add(knock);
                return true;
            }
        }
        return heard.heardNear(ship, x, y, z, tick);
    }

    /** Forgets every one waiting and every one heard: a new connection. */
    public void clear() {
        waiting.clear();
        heard.clear();
    }
}
