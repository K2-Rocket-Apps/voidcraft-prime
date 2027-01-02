package dev.voidcraft.adapter.fabric.client.transporter.look;

import dev.voidcraft.adapter.fabric.client.transporter.TransportScene;

/**
 * What one end of a transport looks like at one moment (#1114), from the server's moments alone. Pure.
 *
 * <p>Leaving: light falls from the emitter to the pad (0 to 7), strands climb round the passenger (5 to 15), a bright
 * band rises through them as they come apart (16 to 31). At the commit the column closes to a white thread in an eighth
 * of a second, a ring runs out over the deck, and the thread is drawn up. Arriving is the other way about: the thread
 * drops, opens, and two bands close on the middle of the body as it is filled in.
 *
 * <p>Cut off, it runs backwards to where the passenger was whole, while its light goes down. A transport first heard of
 * part way is drawn from there: nothing here remembers anything.
 */
final class TransportFilm {

    /** When the server moves the passenger, on the standard table. */
    static final double COMMIT = 32.0;
    /** How long a transport that was cut off takes to go out, ticks. */
    static final double WIND_DOWN = 12.0;
    /** How much of a texel's turn to go is its place on the body; the rest is chance. The body's shader has it too. */
    static final double SWEEP = 0.7;
    /** What is left of the white thread and of the ring where flashes are reduced. */
    static final double SOFT_THREAD = 0.35;
    static final double SOFT_RING = 0.5;

    private static final double GONE_FROM = 16.0;
    private static final double GONE_BY = 30.0;
    private static final double BACK_FROM = 33.0;
    private static final double BACK_BY = 49.0;

    private TransportFilm() {
    }

    /**
     * One end of a beam at one moment.
     *
     * @param tick where in the sequence its motes are: behind the clock when it was cut off
     * @param power how bright the column is, 1 as it takes the passenger
     * @param width how wide it is against its full width
     * @param low where its light begins, as a share of the column from the pad up
     * @param high where its light ends
     * @param thread how bright the white thread down its middle is
     * @param strands how bright the strands round the passenger are
     * @param climb how far up they have come, as a share of the column
     * @param gone how much of the body is not there, 0 to 1
     * @param band how bright the edge is where the body comes apart or together
     * @param ring how far out the ring on the deck is, metres
     * @param ringLight how bright it is
     * @param lens how bright the emitter's lens is
     * @param lamp how much light the whole of it throws on the room
     * @param motes how many of its motes show, 0 to 1
     * @param outline how bright the light on the passenger's outline is
     */
    record Picture(double tick, double power, double width, double low, double high, double thread, double strands,
            double climb, double gone, double band, double ring, double ringLight, double lens, double lamp,
            double motes, double outline) {

        /** The same with less light in it, and a little wider as it lets go. */
        private Picture dimmed(double share) {
            return new Picture(tick, power * share, width + 0.35 * (1.0 - share), low, high, thread * share,
                    strands * share, climb, gone, band * share, ring, ringLight * share, lens * share, lamp * share,
                    motes * share, outline * share);
        }

        /** @return whether there is anything to draw */
        boolean shows() {
            return power > 0.004 || thread > 0.004 || ringLight > 0.004 || lens > 0.004 || motes > 0.004
                    || outline > 0.004;
        }
    }

    /**
     * @param scene the transport this frame
     * @param arriving whether it is the end they arrive at
     * @return what to draw there
     */
    static Picture at(TransportScene scene, boolean arriving) {
        return at(scene, arriving, false);
    }

    /**
     * @param scene the transport this frame
     * @param arriving whether it is the end they arrive at
     * @param soft no peak of light as the passenger is moved: the room is never lit brighter than the beam lights it,
     *     and the thread and the ring are faint
     * @return what to draw there
     */
    static Picture at(TransportScene scene, boolean arriving, boolean soft) {
        if (scene.aborted()) {
            double share = 1.0 - ease(0.0, WIND_DOWN, Math.max(0.0, scene.since()));
            double cut = Math.min(scene.cut(), COMMIT - 0.01);
            return arriving ? before(cut).dimmed(share)
                    : leaving(cut > GONE_FROM ? GONE_FROM + (cut - GONE_FROM) * share : cut, false, soft).dimmed(share);
        }
        if (arriving) {
            return scene.committed() ? arriving(Math.max(COMMIT, scene.tick()), soft) : before(scene.tick());
        }
        return leaving(scene.committed() ? Math.max(COMMIT, scene.tick()) : scene.tick(), scene.committed(),
                soft);
    }

    /** @return how much of a passenger who is leaving is gone at a tick */
    static double gone(double tick) {
        if (tick < GONE_BY) {
            return 0.95 * clamp((tick - GONE_FROM) / (GONE_BY - GONE_FROM));
        }
        return 0.95 + 0.05 * clamp(tick - GONE_BY);
    }

    /** @return how much of a passenger who arrives is still missing at a tick */
    static double missing(double tick) {
        return 1.0 - clamp((tick - BACK_FROM) / (BACK_BY - BACK_FROM));
    }

    private static Picture leaving(double at, boolean committed, boolean soft) {
        // A server that is late with its word holds the beam at its brightest: it never closes on its own.
        double tick = committed ? at : Math.min(at, COMMIT - 0.01);
        double c = tick - COMMIT;
        double power = 0.32 * ease(0.0, 7.0, tick) + 0.30 * ease(6.0, 16.0, tick) + 0.38 * ease(16.0, 31.0, tick);
        double width = 1.3 - 0.3 * ease(0.0, 9.0, tick);
        double strands = ease(5.0, 14.0, tick);
        double band = ease(16.0, 18.5, tick) * (1.0 - ease(30.0, 32.0, tick));
        double motes = ease(4.0, 14.0, tick);
        double lens = ease(0.0, 4.0, tick);
        double outline = ease(1.0, 13.0, tick) * (1.0 - 0.35 * ease(17.0, 24.0, tick));
        if (c < 0.0) {
            return new Picture(tick, power, width, 1.0 - ease(0.0, 7.0, tick), 1.0, 0.0, strands,
                    ease(5.0, 15.0, tick), gone(tick), band, 0.25 + 0.6 * ease(0.0, 8.0, tick),
                    0.55 * ease(0.0, 2.0, tick) * (1.0 - ease(5.0, 13.0, tick)), lens, power, motes, outline);
        }
        double thread = (1.0 - ease(3.0, 7.5, c)) * (soft ? SOFT_THREAD : 1.0);
        double ring = (1.0 - ease(1.0, 14.0, c)) * (soft ? SOFT_RING * ease(0.0, 2.0, c) : 1.0);
        return new Picture(tick, power * (1.0 - ease(0.0, 4.0, c)), 1.0 - 0.94 * ease(0.0, 2.5, c),
                ease(2.5, 7.0, c), 1.0, thread * ease(0.0, 1.0, c), 1.0 - ease(0.0, 2.0, c), 1.0, 1.0, 0.0,
                0.4 + 4.4 * out(c / 14.0), ring, 1.0 - ease(4.0, 11.0, c),
                (1.0 - ease(0.0, 8.0, c)) + (soft ? 0.0 : 1.4 * Math.exp(-c * 0.55)), 1.0 - ease(0.0, 16.0, c), 0.0);
    }

    /** Where they will arrive, before they have moved: a light low over the pad and a few motes, never a figure. */
    private static Picture before(double at) {
        double tick = Math.min(at, COMMIT - 0.01);
        double gather = ease(5.0, 20.0, tick);
        return new Picture(tick, 0.20 * gather, 1.25, 0.0, 0.5 * ease(5.0, 28.0, tick), 0.0, 0.0, 0.0, 1.0, 0.0,
                0.25 + 0.5 * ease(0.0, 12.0, tick), 0.28 * ease(1.0, 6.0, tick), 0.35 * gather, 0.18 * gather,
                0.35 * gather, 0.0);
    }

    private static Picture arriving(double tick, boolean soft) {
        double c = tick - COMMIT;
        double power = 0.95 * ease(0.8, 4.5, c) * (1.0 - ease(13.0, 26.0, c));
        double thread = ease(0.0, 0.7, c) * (1.0 - ease(2.5, 6.5, c)) * (soft ? SOFT_THREAD : 1.0);
        double peak = soft ? 0.0 : 1.2 * ease(0.0, 1.2, c) * Math.exp(-Math.max(0.0, c - 1.2) * 0.45);
        return new Picture(tick, power, 0.06 + 0.94 * ease(1.4, 6.0, c) + 0.3 * ease(15.0, 26.0, c),
                1.0 - ease(0.0, 1.8, c), 1.0, thread, ease(3.0, 6.5, c) * (1.0 - ease(12.0, 20.0, c)), 1.0,
                missing(tick), ease(2.0, 4.0, c) * (1.0 - ease(14.5, 17.0, c)), 0.35 + 3.2 * out((c - 1.2) / 12.0),
                (soft ? SOFT_RING : 0.9) * ease(1.2, 2.0, c) * (1.0 - ease(2.5, 13.0, c)),
                ease(0.0, 0.6, c) * (1.0 - ease(18.0, 27.0, c)), power + peak,
                ease(1.0, 4.0, c) * (1.0 - ease(17.0, 27.0, c)),
                ease(1.0, 3.0, c) * (1.0 - ease(15.0, 24.0, c)));
    }

    /** Fast, then slower and slower: how a ring runs out. */
    private static double out(double share) {
        double left = 1.0 - clamp(share);
        return 1.0 - left * left * left;
    }

    static double ease(double from, double to, double at) {
        double t = clamp((at - from) / (to - from));
        return t * t * (3.0 - 2.0 * t);
    }

    private static double clamp(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }
}
