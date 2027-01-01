package dev.voidcraft.client.audio;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * When a punch-through's explosion is heard (ADR-0108 Amendment 2): as the jet reaches her hull, the moment
 * {@code PunchThroughs} bursts it, not in the tick the packet came.
 *
 * <p>That is also what lets it be heard at all. The server sends the round's own impact event and the
 * punch-through in the same tick, and both play {@link dev.voidcraft.model.audio.CombatCue#EXPLOSION}, whose
 * budget admits one a tick ({@link CombatCueProfile}); played together, the second would be refused. The wait
 * follows {@code PunchThroughs.travel()}: the distance at 900 m/s, held to 0.05 to 0.22 s, and never less than a
 * tick. Points are in the struck ship's own space, so the sound is placed through her transform when it plays.
 * At most {@link #MOST} wait; the oldest gives way. One thread only.
 */
public final class PunchThroughSounds {

    /** The most waiting at once. */
    static final int MOST = 8;
    private static final double JET_METRES_PER_SECOND = 900.0;
    private static final double LEAST_SECONDS = 0.05;
    private static final double MOST_SECONDS = 0.22;
    private static final double TICKS_PER_SECOND = 20.0;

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

    private record Waiting(Due due, long at) {
    }

    private final Deque<Waiting> waiting = new ArrayDeque<>();

    /**
     * How many client ticks after it is told a punch-through's explosion is heard.
     *
     * @param metres from the strike on the bubble to the hull point
     * @return one to four
     */
    public static int delayTicks(double metres) {
        if (!Double.isFinite(metres)) {
            return 1;
        }
        double seconds = Math.max(LEAST_SECONDS, Math.min(MOST_SECONDS, metres / JET_METRES_PER_SECOND));
        return (int) Math.max(1, Math.round(seconds * TICKS_PER_SECOND));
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
     * @param delayTicks from {@link #delayTicks(double)}
     */
    public void queue(long ship, double x, double y, double z, double share, long tick, int delayTicks) {
        waiting.addLast(new Waiting(new Due(ship, x, y, z, share), tick + Math.max(1, delayTicks)));
        while (waiting.size() > MOST) {
            waiting.removeFirst();
        }
    }

    /**
     * Hands over, once each, every one whose moment has come.
     *
     * @param tick the client tick
     * @param play what plays it
     */
    public void due(long tick, Consumer<Due> play) {
        Objects.requireNonNull(play, "play");
        for (Iterator<Waiting> it = waiting.iterator(); it.hasNext(); ) {
            Waiting one = it.next();
            if (one.at() <= tick) {
                it.remove();
                play.accept(one.due());
            }
        }
    }

    /** Forgets every one waiting: a new connection. */
    public void clear() {
        waiting.clear();
    }
}
