package dev.voidcraft.adapter.fabric.client.tractor.look;

import dev.voidcraft.adapter.fabric.client.tractor.look.TractorShots.Shot;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.jetbrains.annotations.Nullable;

/**
 * Cuts from shot to shot on what the server says has happened, never on a clock of its own: a heavier beat cuts into
 * a lighter one once that has had a second, a lighter one waits a second and a half and is then left out, because late
 * is worse than missing. The whole movie goes on between the beats with the films' shots for what the beam does; the
 * small live picture shows only the beats. Pure; one viewer's.
 */
final class TractorReel {

    /** How long a beat's shot runs before a heavier one may cut in, seconds. */
    private static final double FIRST = 1.0;
    /** How long a lighter beat waits for its turn, seconds. */
    private static final double WAITS = 1.5;
    /** How long before the live picture shows the same shot again, seconds. */
    private static final double AGAIN = 8.0;
    /** The least a shot between beats is held, seconds. */
    private static final double LEAST = 6.0;
    /** Longer than the slowest emitter charges: past it, it was called off. */
    private static final double CHARGES = 9.0;
    /** Strain past which her fight with the beam is still the picture. */
    private static final double FIGHTS = 0.5;

    /** What happens to a beam, as the server says it. */
    enum Beat {
        RELEASE(Shot.RELEASE, 2, 3.0, Shot.END), CHARGE(Shot.CHARGE, 3, CHARGES, null),
        HANDOVER(Shot.BRAID, 4, 2.5, null), LATCH(Shot.FIRE, 5, 3.0, null),
        PUSHED_CLEAR(Shot.LET_GO, 5, 3.0, Shot.DRIFTING), DOCKED(Shot.DOCKED, 5, 3.0, Shot.HOME_END),
        STRAIN(Shot.SURGE, 6, 2.5, null), TRIP(Shot.TRIP, 7, 2.0, null), SYNC_LATCH(Shot.SECOND, 8, 2.5, null),
        SNAP(Shot.SNAP, 9, 2.0, Shot.ALARM);

        private final Shot shot;
        private final int weight;
        private final double live;
        private final Shot then;

        Beat(Shot shot, int weight, double live, @Nullable Shot then) {
            this.shot = shot;
            this.weight = weight;
            this.live = live;
            this.then = then;
        }
    }

    /**
     * What a beam does now.
     *
     * @param mode what it is set to, nothing when none holds
     * @param beams how many hold her
     * @param strain 0 to 1
     */
    record Told(@Nullable TractorMode mode, int beams, double strain) {
    }

    /** What to show: a shot and how long it has run, seconds. */
    record Now(Shot shot, double age) {
    }

    private final boolean whole;
    private final double[] shown = new double[Shot.values().length];
    private Shot shot;
    private double since;
    /** The beat this shot is for, nothing for one between beats. */
    private Beat beat;
    private Beat waiting;
    private double asked;
    private boolean latched;
    /** When the last one broke, seconds. */
    private double snapped = Double.NEGATIVE_INFINITY;
    private TractorMode mode;
    private int beams;
    private int turn;
    private boolean follows;
    /** The shots whose words were read since the last beat or order. */
    private final Set<Shot> read = EnumSet.noneOf(Shot.class);
    private boolean said;

    /** @param whole the whole movie, which always shows something; otherwise only the beats */
    TractorReel(boolean whole) {
        this.whole = whole;
        java.util.Arrays.fill(shown, Double.NEGATIVE_INFINITY);
    }

    /** Something has happened. */
    void beat(Beat what, double now) {
        latched |= what != Beat.CHARGE;
        if (what == Beat.SNAP) {
            snapped = now;
        }
        if (!whole && now - shown[what.shot.ordinal()] < AGAIN) {
            return;
        }
        if (waiting == null || now - asked > WAITS || what.weight >= waiting.weight) {
            waiting = what;
            asked = now;
        }
    }

    /** @return what to show, nothing when there is nothing to */
    @Nullable Now at(double now, Told told) {
        double over = beat == null ? since : since + length(told);
        boolean running = beat != null && now < over;
        if (waiting != null) {
            double from = !running ? Math.max(asked, beat == null ? asked : Math.min(over, now))
                    : waiting.weight > beat.weight ? Math.max(asked, since + FIRST) : Double.POSITIVE_INFINITY;
            if (from - asked > WAITS && from != Double.POSITIVE_INFINITY) {
                waiting = null;
            } else if (from <= now) {
                read.clear();
                cut(waiting.shot, now);
                read.add(Shot.FIRE);
                beat = waiting;
                waiting = null;
                return new Now(shot, 0.0);
            } else if (now - asked > WAITS) {
                waiting = null;
            }
        }
        if (running) {
            return new Now(shot, now - since);
        }
        Beat done = beat;
        beat = null;
        if (!whole) {
            shot = null;
            return null;
        }
        between(done, now, told);
        return new Now(shot, now - since);
    }

    /**
     * @param heldFor how long the beam that has held her longest has held her, seconds
     * @return whether the break is the picture and nothing has caught her since
     */
    boolean lost(double now, double heldFor) {
        return (shot == Shot.SNAP || shot == Shot.ALARM) && heldFor > now - snapped;
    }

    /** @return whether the shot has come round again while nothing new happened: its words have been read */
    boolean saidBefore() {
        return said;
    }

    private double length(Told told) {
        if ((beat == Beat.LATCH || beat == Beat.SYNC_LATCH) && waiting != null && told.mode() == null) {
            // Let go again before its shot was over: what holds nothing is not called latched.
            return FIRST;
        }
        if (beat == Beat.CHARGE) {
            return CHARGES;
        }
        if (beat == Beat.STRAIN && told.strain() > FIGHTS) {
            return Double.POSITIVE_INFINITY;
        }
        return whole ? beat.shot.seconds() : beat.live;
    }

    private void cut(Shot next, double now) {
        // Each shot's words are read once for what the beam does; what happened to it is always said.
        said = !read.add(next);
        shot = next;
        since = now;
        shown[next.ordinal()] = now;
        follows = false;
    }

    /** The shots for what the beam does, one after another, until something happens. */
    private void between(@Nullable Beat done, double now, Told told) {
        if (done != null && done.then != null) {
            cut(done.then, now);
            follows = true;
            mode = null;
            return;
        }
        if (follows && (told.mode() == null || now - since < shot.seconds())) {
            return;
        }
        if (told.mode() == null) {
            Shot rest = latched ? Shot.END : Shot.ADRIFT;
            mode = null;
            if (shot != rest) {
                cut(rest, now);
            }
            return;
        }
        latched = true;
        boolean other = told.mode() != mode || told.beams() > 1 != beams > 1;
        // A shot that has only just come on is not cut away again because she is told to do something else.
        if (shot != null && done == null && now - since < (other && mode != null ? 4.2 : other ? 0.0
                : Math.max(LEAST, shot.seconds()))) {
            return;
        }
        turn = other ? 0 : turn + 1;
        mode = told.mode();
        beams = told.beams();
        List<Shot> shots = shots(mode, beams > 1);
        if (other) {
            read.clear();
            // Latched is what happened, not what it does: its shot comes round without the word.
            read.add(Shot.FIRE);
        }
        cut(shots.get(turn % shots.size()), now);
    }

    private static List<Shot> shots(TractorMode mode, boolean two) {
        return switch (mode) {
            case PULL -> two ? List.of(Shot.REEL, Shot.BRAID, Shot.HOLD) : List.of(Shot.REEL, Shot.HOLD, Shot.DIES);
            case PUSH -> List.of(Shot.PUSH_ORDER, Shot.PUSHING, Shot.PUSH_FAR);
            case TOW -> two ? List.of(Shot.TOW, Shot.BRAID, Shot.END, Shot.REEL)
                    : List.of(Shot.TOW, Shot.END, Shot.REEL, Shot.HOLD);
            default -> two ? List.of(Shot.BRAID, Shot.HOLD, Shot.DIES, Shot.END)
                    : List.of(Shot.HOLD, Shot.DIES, Shot.FIRE, Shot.END);
        };
    }
}
