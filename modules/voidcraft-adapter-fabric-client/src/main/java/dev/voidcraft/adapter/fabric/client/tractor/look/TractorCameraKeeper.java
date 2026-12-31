package dev.voidcraft.adapter.fabric.client.tractor.look;

import dev.voidcraft.adapter.fabric.client.tractor.look.BeamLives.Life;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.ToDoubleFunction;
import org.jetbrains.annotations.Nullable;

/**
 * Whose beam the tractor movie watches and when it closes. Once open it stays open through anything but the key, a
 * hurt, a warp to watch, both ships gone for good, or the end of its last shot. Pure; the clock is seconds.
 */
final class TractorCameraKeeper {

    /** Why it closed by itself. */
    enum Close {
        HURT, WARP, LOST, OVER
    }

    /** How long after the last beam it goes on: the films' release and end shots, and a moment. */
    private static final double SEEN_OUT = TractorShots.Shot.RELEASE.seconds() + TractorShots.Shot.END.seconds() + 1.0;
    /** How long a ship may be nowhere this client can find. */
    private static final double LOST = 5.0;
    /** How far off a beam between other ships may be and still be watched. */
    private static final double NEARBY = 512.0;
    /** How long what was told of a beam is still news, seconds. */
    static final double FRESH = 10.0;

    private boolean open;
    private double held;
    private double lost;

    /**
     * What it watches.
     *
     * @param lead the beam that has held her longest
     * @param second the next one on the same hull, if there is one
     * @param beams how many hold her
     */
    record Pair(Life lead, @Nullable Life second, int beams) {
    }

    void open(double now) {
        open = true;
        held = now;
        lost = Double.NaN;
    }

    void close() {
        open = false;
    }

    boolean isOpen() {
        return open;
    }

    /**
     * @param now the clock
     * @param warp whether there is a warp to watch
     * @param hurt whether the viewer was hurt
     * @param gone whether what it watches cannot come back: another world, or a ship hidden from the viewer
     * @param holds whether a beam holds, or is charging to
     * @param there whether both ships can be found
     * @return why it closes now, nothing while it stays open
     */
    Optional<Close> tick(double now, boolean warp, boolean hurt, boolean gone, boolean holds,
            boolean there) {
        if (!open) {
            return Optional.empty();
        }
        held = holds ? now : held;
        lost = there ? Double.NaN : Double.isNaN(lost) ? now : lost;
        Close why = hurt ? Close.HURT : warp ? Close.WARP : gone || now - lost > LOST ? Close.LOST
                : now - held > SEEN_OUT ? Close.OVER : null;
        open = why == null;
        return Optional.ofNullable(why);
    }

    /**
     * @param lives every beam there is
     * @param aboard the viewer's ship, under 0 for none
     * @param away how far off a beam is, metres
     * @return the beam to watch: one of the viewer's own ship, or else the nearest of the others
     */
    static Optional<Pair> pick(List<Life> lives, long aboard, ToDoubleFunction<Life> away) {
        List<Life> holding = lives.stream().filter(life -> life.ended() < 0.0).toList();
        Comparator<Life> eldest = Comparator.comparingDouble(Life::age).reversed();
        Optional<Life> found = aboard < 0 ? Optional.empty() : holding.stream()
                .filter(life -> life.source() == aboard || life.sample().targetId() == aboard).min(eldest);
        Optional<Life> any = found.isPresent() ? found : holding.stream()
                .filter(life -> away.applyAsDouble(life) <= NEARBY).min(Comparator.comparingDouble(away));
        return any.map(one -> pair(holding, one.source(), one.sample().targetId()));
    }

    /**
     * @param own whether the viewer's own ship is one of the two
     * @param away how far off the emitter is, metres
     * @param same whether it is about the two ships the film already follows
     * @param since how long ago the film was last told something, seconds
     * @return whether what the server says of an emitter is something this viewer may open the movie on
     */
    static boolean follows(boolean own, double away, boolean same, double since) {
        return own || away <= NEARBY && (same || since >= FRESH);
    }

    /** @return the beams of one ship on another, nothing when there are none */
    static @Nullable Pair pair(List<Life> lives, long source, long target) {
        List<Life> both = lives.stream().filter(life -> life.ended() < 0.0 && life.source() == source
                && life.sample().targetId() == target).sorted(Comparator.comparingDouble(Life::age).reversed())
                .toList();
        return both.isEmpty() ? null : new Pair(both.get(0), both.size() > 1 ? both.get(1) : null, both.size());
    }

    /** How much a beam shakes the camera that watches it, as the film has it. */
    static double shakes(double age, double ended, boolean snapped, double strain) {
        if (ended >= 0.0) {
            return snapped ? 1.6 * Math.exp(-3.0 * ended) : 0.0;
        }
        return (age < BeamFilm.REACH ? 0.0 : 1.2 * Math.exp(-4.0 * (age - BeamFilm.REACH))) + 0.5 * strain;
    }
}
