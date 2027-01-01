package dev.voidcraft.client.warp;

import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.List;

/**
 * What a listener hears of the ships warping round them: one going and one coming a ship, each from where that ship is.
 * The game fades a sound with distance and gives it its side; this decides which are due, so that none is heard twice,
 * and how loud each starts, so that several ships are several ships and not one roar. A listener's own ship is not
 * heard here: her crew have her own sound ({@link WarpTrack}), and while it plays it is the fullest.
 *
 * <p>Pure; the client thread's.
 *
 * @param <S> the sound that was started
 */
public final class WarpEars<S> {

    /** From aboard a ship that is not herself warping, through her hull. */
    public static final double ABOARD = 0.7;
    /** While the listener's own ship is jumping or dropping out. */
    public static final double UNDER_OWN = 0.45;
    /** Ships that go or come within this many seconds of each other share the loudness. */
    static final double TOGETHER_SECONDS = 2;
    /**
     * A spin-up's sound runs through the snap, so the departure that follows it is no sound of its own. One whose
     * spin-up was out of range is not heard: the sound begins three seconds before the snap, which would come late.
     */
    private static final double GOING_SECONDS = 6;
    private static final double COMING_SECONDS = 4;

    /** A sound due. */
    public enum Cue {
        /** She is going. */
        GOING,
        /** The place she will come out at is cracking open. */
        OPENING,
        /** She has come. */
        COMING
    }

    /** Where the listener is. */
    public enum Place {
        /** Outside, or aboard nothing. */
        OUTSIDE,
        /** Aboard a ship at rest or under way in ordinary space. */
        ABOARD,
        /** Aboard a ship that is jumping or dropping out now. */
        ABOARD_WARPING,
        /** Aboard a ship in warp: nothing outside is heard. */
        IN_WARP
    }

    /**
     * @param cue which sound
     * @param volume how loud it starts, before distance
     */
    public record Due(Cue cue, double volume) {
    }

    private static final class Voice<S> {
        private final Cue cue;
        private final Warp.Event event;
        private final double at;
        private S sound;

        private Voice(Cue cue, Warp.Event event, double at) {
            this.cue = cue;
            this.event = event;
            this.at = at;
        }
    }

    private final List<Voice<S>> voices = new ArrayList<>();

    /**
     * A ship went or came.
     *
     * @param event what the server told
     * @param seconds the clock
     * @param place where the listener is
     * @param own the middle of the listener's own ship (x, y, z), or null
     * @return the sound due, or null for none
     */
    public Due hear(Warp.Event event, double seconds, Place place, double[] own) {
        voices.removeIf(v -> seconds - v.at > 10);
        Cue cue = switch (event.kind()) {
            case ENGAGE -> Cue.GOING;
            case OPENING -> Cue.OPENING;
            case ARRIVE, DROP_OUT -> Cue.COMING;
            default -> null;
        };
        if (cue == null || place == Place.IN_WARP || own != null && near(event, own[0], own[1], own[2])) {
            return null;
        }
        double once = cue == Cue.GOING ? GOING_SECONDS : COMING_SECONDS;
        int together = 0;
        for (Voice<S> v : voices) {
            if (v.cue != cue) {
                continue;
            }
            if (seconds - v.at < once && same(v.event, event)) {
                return null;
            }
            if (seconds - v.at < TOGETHER_SECONDS) {
                together++;
            }
        }
        voices.add(new Voice<>(cue, event, seconds));
        double volume = switch (place) {
            case ABOARD -> ABOARD;
            case ABOARD_WARPING -> UNDER_OWN;
            case OUTSIDE, IN_WARP -> 1;
        };
        // The k-th to start together starts at sqrt(2 / (k (k + 1))): the first is as loud as one ship alone, and
        // however many come at once (seven, in scenario warp 7) their power sums to under twice one's (3 dB) and,
        // started in step, their level to under three times one's. Each is still heard from its own side.
        // 1 / sqrt(k), as it was, let seven sum to 2.6 times one's power and four times its level.
        return new Due(cue, volume * Math.sqrt(2.0 / ((together + 1.0) * (together + 2.0))));
    }

    /** Keeps the sound that was started for the last one due. */
    public void started(S sound) {
        if (!voices.isEmpty()) {
            voices.get(voices.size() - 1).sound = sound;
        }
    }

    /**
     * A spin-up was stood down.
     *
     * @param event the server's word of it
     * @return the sound to stop, that ship's alone, or null
     */
    public S cancelled(Warp.Event event) {
        for (int i = voices.size() - 1; i >= 0; i--) {
            Voice<S> v = voices.get(i);
            if (v.cue == Cue.GOING && same(v.event, event)) {
                voices.remove(i);
                return v.sound;
            }
        }
        return null;
    }

    /**
     * Ships heard going or coming who are hidden from the listener since (ADR-0148 D11: camouflaged or cloaked, and
     * they are not aboard her): their sounds stop, since a sound goes on telling where she is. Each is still
     * remembered, so that she is not heard again for being told again.
     *
     * @param hidden whether a ship, by the server's word of her, is hidden from the listener now
     * @return the sounds to stop, each once
     */
    public List<S> silence(java.util.function.Predicate<Warp.Event> hidden) {
        List<S> stop = new ArrayList<>();
        for (Voice<S> v : voices) {
            if (v.sound != null && hidden.test(v.event)) {
                stop.add(v.sound);
                v.sound = null;
            }
        }
        return stop;
    }

    /** Forgets every ship. @return the sounds to stop */
    public List<S> clear() {
        List<S> playing = new ArrayList<>();
        for (Voice<S> v : voices) {
            if (v.sound != null) {
                playing.add(v.sound);
            }
        }
        voices.clear();
        return playing;
    }

    /** Whether two events are the same ship's: she moves little between them, and two hulls cannot share a place. */
    private static boolean same(Warp.Event a, Warp.Event b) {
        return a.way() == b.way() && near(a, b.x(), b.y(), b.z());
    }

    private static boolean near(Warp.Event e, double x, double y, double z) {
        double dx = e.x() - x;
        double dy = e.y() - y;
        double dz = e.z() - z;
        double r = Math.max(8, e.radius() * 0.5);
        return dx * dx + dy * dy + dz * dz <= r * r;
    }
}
