package dev.voidcraft.client.warp;

import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;

/**
 * The warps a player not aboard sees from outside (Issue #43, the Movie's normal warp), from the server's
 * {@code voidcraft:warp_event}s alone: one sighting a ship, from her spin-up to the snap and the wake she leaves, or
 * from her arrival through the net's catch. Each keeps the clocks {@link WarpMotion} reads: the departure's from the
 * snap, which is the end of the 3 s spin-up the {@link Warp.EventKind#ENGAGE} began (or the {@code DEPART} itself, for
 * a watcher who saw no spin-up), and the arrival's from the moment she drops out.
 *
 * <p>A sighting is matched to her by where it happened, never by a ship id the server did not send. Not thread safe;
 * the client thread owns it.
 */
public final class WarpSightings {

    /** At most this many at once; the oldest goes first. */
    public static final int MAX = 16;
    /** How long after the snap a departure is still drawn: the strings' whip and the wake. */
    public static final double DEPARTURE_AFTER = WarpVisuals.SNAP_SECONDS;
    /**
     * How long a drawn bow is held for the server's word that she has gone before it is forgotten: longer than the
     * server waits for the corridor's chunks. A spin-up called off is told, so this is only for a word that was lost.
     */
    public static final double SPIN_UP_GRACE = 12;
    /**
     * How long an arrival waits for her hull to reach this client before it plays without her: she is announced once
     * she has settled, and a ship newly in range takes a few ticks to stream in.
     */
    public static final double ARRIVAL_WAIT = 1.5;

    /**
     * How much of her going someone who leaves her in her spin-up always sees, seconds before the snap: from here she
     * is still in her place, so she goes from under them, and is not already on her way.
     */
    public static final double LAST_LOOK = 1.2;

    /** One ship seen going or coming. */
    public static final class Sighting {
        private Warp.Event event;
        private long engageAt = Long.MIN_VALUE;
        private long departAt = Long.MIN_VALUE;
        private long arriveAt = Long.MIN_VALUE;
        private long cancelAt = Long.MIN_VALUE;
        private double cancelFrom;
        /** Whether the viewer was aboard her, and how far from the snap she was for them when she really went. */
        private boolean left;
        private double departFrom;
        private boolean waiting;
        /** The adapter's own memo of her hull, kept while she is seen. */
        public Object memo;

        private Sighting(Warp.Event event) {
            this.event = event;
        }

        /** @return the event that began or last moved this sighting */
        public Warp.Event event() {
            return event;
        }

        /** @return whether she arrived (or dropped out) rather than left */
        public boolean arriving() {
            return arriveAt != Long.MIN_VALUE;
        }

        /** @return whether she dropped out on an emergency rather than arriving */
        public boolean emergency() {
            return event.kind() == Warp.EventKind.DROP_OUT;
        }

        /** @return whether her spin-up was seen */
        public boolean spinUpSeen() {
            return engageAt != Long.MIN_VALUE;
        }

        /** @return whether the viewer left her in her spin-up, and sees her go from where they last saw her */
        public boolean leftBehind() {
            return left;
        }

        /** @return whether the server has said she went */
        public boolean departed() {
            return departAt != Long.MIN_VALUE;
        }

        /**
         * @param now the clock, nanoseconds
         * @return seconds from her snap (negative through the spin-up), NaN for an arrival
         */
        public double departureClock(long now) {
            if (arriving()) {
                return Double.NaN;
            }
            if (cancelAt != Long.MIN_VALUE) {
                return cancelFrom - (now - cancelAt) / 1e9 * WarpVisuals.UNWIND_RATE;
            }
            if (departAt != Long.MIN_VALUE) {
                // The snap is when she went, as it is for her own crew.
                return departFrom + (now - departAt) / 1e9;
            }
            // Drawn and held until the server says she has gone: she may still be waiting, or stay.
            return Math.min(-WarpVisuals.HELD_SECONDS, spunUp(now));
        }

        /** Seconds past the end of her spin-up, by this client's clock. */
        private double spunUp(long now) {
            return engageAt == Long.MIN_VALUE ? Double.NEGATIVE_INFINITY
                    : (now - engageAt) / 1e9 - WarpVisuals.BOW_SECONDS;
        }

        /**
         * @param now the clock, nanoseconds
         * @return seconds from her drop-out (negative while she is still coming in), NaN for a departure; while her
         *     hull has not been seen it stays before her lead-in, for up to {@link #ARRIVAL_WAIT}
         */
        public double arrivalClock(long now) {
            if (!arriving()) {
                return Double.NaN;
            }
            return (now - arriveAt) / 1e9 - (waiting ? ARRIVAL_WAIT : 0) - WarpMotion.ARRIVAL_LEAD;
        }

        /** @return whether her arrival is still waiting for her hull to be seen */
        public boolean waitingForHull() {
            return waiting;
        }

        /**
         * Her hull has been seen where she arrived: her arrival plays from now, if it was still waiting for her.
         *
         * @param now the clock, nanoseconds
         */
        public void hullSeen(long now) {
            if (!waiting) {
                return;
            }
            if (arrivalClock(now) < -WarpMotion.ARRIVAL_LEAD) {
                arriveAt = now;
            } else {
                // It already began to play without her: it goes on from where it is.
                arriveAt += (long) (ARRIVAL_WAIT * 1e9);
            }
            waiting = false;
        }

        /** @return whether it is over and can be forgotten */
        boolean over(long now) {
            if (arriving()) {
                return arrivalClock(now) > WarpMotion.ARRIVAL_SECONDS;
            }
            double k = departureClock(now);
            if (cancelAt != Long.MIN_VALUE) {
                return k < -WarpVisuals.BOW_SECONDS;
            }
            return departed() ? k > DEPARTURE_AFTER : spunUp(now) > SPIN_UP_GRACE;
        }
    }

    private final List<Sighting> sightings = new ArrayList<>();

    /**
     * One event from the server.
     *
     * @param event the event; turbulence is the crew's and is ignored here
     * @param now the clock, nanoseconds
     * @return the sighting it began or moved on, or null for turbulence
     */
    public Sighting accept(Warp.Event event, long now) {
        Objects.requireNonNull(event, "event");
        switch (event.kind()) {
            case ENGAGE -> {
                Sighting s = new Sighting(event);
                s.engageAt = now;
                add(s);
                return s;
            }
            case DEPART -> {
                Sighting spinning = spinningUp(event);
                if (spinning != null) {
                    // For one who has just left her, her going runs on from where they see her; else this is the snap.
                    spinning.departFrom = spinning.left ? spinning.departureClock(now) : 0;
                    spinning.departAt = now;
                    spinning.event = event;
                    return spinning;
                }
                Sighting s = new Sighting(event);
                s.departAt = now;
                add(s);
                return s;
            }
            case CANCEL -> {
                Sighting s = spinningUp(event);
                if (s != null) {
                    // The spin-up runs back the way it came, from where it had got to and never past the snap.
                    s.cancelFrom = Math.min(0, s.departureClock(now));
                    s.cancelAt = now;
                }
                return s;
            }
            case ARRIVE, DROP_OUT -> {
                Sighting s = new Sighting(event);
                s.arriveAt = now;
                s.waiting = true;
                add(s);
                return s;
            }
            default -> {
                return null;
            }
        }
    }

    /** The spin-up an event is about: the nearest one, because ships side by side may be spinning up together. */
    private Sighting spinningUp(Warp.Event event) {
        Sighting nearest = null;
        for (Sighting s : sightings) {
            if (!s.arriving() && !s.departed() && s.cancelAt == Long.MIN_VALUE && near(s.event, event)
                    && (nearest == null || apart(s.event, event) < apart(nearest.event, event))) {
                nearest = s;
            }
        }
        return nearest;
    }

    /**
     * A ship the viewer was aboard until part way through her spin-up: seen from outside from there on.
     *
     * @param event her spin-up, as those outside are told of it
     * @param clock seconds from her snap, negative; NaN when it is not known, and she is taken to be about to go
     * @param now the clock, nanoseconds
     * @return the sighting
     */
    public Sighting steppedOff(Warp.Event event, double clock, long now) {
        double k = Double.isNaN(clock) ? -LAST_LOOK : Math.max(-WarpVisuals.BOW_SECONDS, Math.min(-LAST_LOOK, clock));
        Sighting s = new Sighting(event);
        s.left = true;
        s.engageAt = now - (long) ((k + WarpVisuals.BOW_SECONDS) * 1e9);
        add(s);
        return s;
    }

    private void add(Sighting s) {
        if (sightings.size() >= MAX) {
            sightings.remove(0);
        }
        sightings.add(s);
    }

    /**
     * The sightings still being drawn; the finished ones are forgotten.
     *
     * @param now the clock, nanoseconds
     * @return the live sightings, oldest first (a view; do not keep it)
     */
    public List<Sighting> live(long now) {
        for (Iterator<Sighting> it = sightings.iterator(); it.hasNext(); ) {
            if (it.next().over(now)) {
                it.remove();
            }
        }
        return sightings;
    }

    /** Forgets everything: a disconnect, a join, a dimension change. */
    public void clear() {
        sightings.clear();
    }

    /**
     * @param a one event
     * @param b another
     * @return whether they are the same ship's, by where they happened
     */
    static boolean near(Warp.Event a, Warp.Event b) {
        double r = Math.max(a.radius(), b.radius()) * 2 + 8;
        return apart(a, b) <= r * r;
    }

    /** How far apart two events happened, squared. */
    private static double apart(Warp.Event a, Warp.Event b) {
        double dx = a.x() - b.x();
        double dy = a.y() - b.y();
        double dz = a.z() - b.z();
        return dx * dx + dy * dy + dz * dz;
    }
}
