package dev.voidcraft.client.warp;

import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.DropCause;
import dev.voidcraft.model.warp.Warp.Kind;
import dev.voidcraft.model.warp.Warp.Progress;
import dev.voidcraft.model.warp.Warp.State;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * What the crew's client shows of her warp drive (Issue #43, ADR-0171 D9), derived only from the server's progress
 * records: the HUD strip's lines and the sky's warp layer, every amount a pure function of the last record and the
 * clock. A phase begins when its record arrives. A connected client uses the server's time messages
 * for confirmation. A spin-up can also survive a delayed record while server packets continue to arrive.
 *
 * <p>Not thread safe; the client thread owns it.
 */
public final class WarpVisuals {

    private final WarpFollow follow;

    /** Standalone playback uses the recording clock. */
    public WarpVisuals() {
        follow = null;
    }

    /** Live crew visuals share the connection's server-time lease with the sound and camera. */
    public WarpVisuals(WarpFollow follow) {
        this.follow = Objects.requireNonNull(follow, "follow");
    }

    /** A busy record not renewed for this long fades: the server renews it four times a second, if it keeps up. */
    public static final long STALE_NANOS = 10_000_000_000L;
    /** How long spin-up takes on screen (the server's 60 ticks). */
    public static final long SPIN_UP_NANOS = 3_000_000_000L;
    /** How long the tunnel takes to open after the bubble forms. */
    public static final long OPEN_NANOS = 400_000_000L;
    /** How long the streaks take to collapse back into stars at drop-out. */
    public static final long COLLAPSE_NANOS = 1_200_000_000L;
    /** How long a flash takes to fade. */
    public static final long FLASH_NANOS = 700_000_000L;

    private Progress current = Progress.idle();
    private Kind way = Kind.NORMAL;
    private long receivedAt;
    private long stateSince;
    private long flashAt = Long.MIN_VALUE;
    private boolean flashRed;
    private long collapseAt = Long.MIN_VALUE;

    /**
     * One record from the server.
     *
     * @param progress the record
     * @param now the client's monotonic clock, nanoseconds
     * @return whether it was taken: an old trip's record changes nothing, and must sound nothing either
     */
    public boolean accept(Progress progress, long now) {
        Objects.requireNonNull(progress, "progress");
        if (progress.request() < current.request() && current.state() != State.IDLE
                && progress.state() != State.IDLE) {
            return false;
        }
        State before = current.state();
        if (progress.state() == State.ENGAGING || progress.state() == State.TRANSIT) {
            // Held after she is out: another kind picked for the next trip must not change this one's end.
            way = progress.kind();
        }
        if (progress.state() != before || progress.request() != current.request()) {
            stateSince = now;
            if (progress.state() == State.ENGAGING && before != State.ENGAGING) {
                engageAt = now;
            }
            if (before == State.ENGAGING && progress.state() != State.TRANSIT && engageAt != Long.MIN_VALUE) {
                // Stood down in the spin-up: the bow is let down from where it was drawn to.
                unwindFrom = Math.min(0, (now - engageAt) / 1e9 - spinUpSeconds(way));
                unwindAt = now;
            } else if (progress.state() == State.ENGAGING) {
                unwindAt = Long.MIN_VALUE;
            }
            if (progress.state() == State.TRANSIT && before != State.TRANSIT) {
                // Joined in transit (a login mid-warp): she has long since gone, so nothing flashes.
                boolean joined = before == State.IDLE;
                flashAt = joined ? Long.MIN_VALUE : now;
                flashRed = false;
                transitAt = joined ? now - SPIN_UP_NANOS : now;
                if (before != State.ENGAGING) {
                    // Joined in transit: no bow was drawn, so none snaps.
                    engageAt = Long.MIN_VALUE;
                }
            }
            if (before == State.TRANSIT && progress.state() != State.TRANSIT) {
                collapseAt = now;
                flashAt = now;
                flashRed = progress.dropCause() != DropCause.NONE && progress.dropCause() != DropCause.ABORTED
                        || progress.state() == State.DROPPING_OUT;
            }
        }
        current = progress;
        receivedAt = now;
        givenUp = false;
        return true;
    }

    /**
     * What a trip was for this player when it ended for them, taken before anything of it is forgotten.
     *
     * @param request the trip's request
     * @param way which kind of warp she went by
     * @param clock where her spin-up had got to, on {@link #snapClock}; NaN when she was not spinning up
     * @param heading the lane she was on, flat in world space, when the server had named one
     */
    public record Ended(long request, Kind way, double clock, Optional<double[]> heading) {

        /** @throws NullPointerException for a null way or heading */
        public Ended {
            Objects.requireNonNull(way, "way");
            Objects.requireNonNull(heading, "heading");
        }
    }

    /**
     * Forgets everything (a disconnect, a join, a dimension change, a release, a step-off), and gives back what the
     * trip was. A caller that needs anything of the trip it ends takes it from this record: after this call the
     * visuals hold no trip, and {@link #way()} reads {@link Kind#NORMAL} (round 5, 2026-12-28: a step-off asked for
     * the way after forgetting it and drew a transwarp or a Riptide going with normal warp's bubble and net).
     *
     * @param now the client's monotonic clock, nanoseconds
     * @return the trip as it was at {@code now}
     */
    public Ended end(long now) {
        Ended ended = new Ended(current.request(), way, snapClock(now), heading());
        forgetAll();
        return ended;
    }

    private void forgetAll() {
        current = Progress.idle();
        receivedAt = 0;
        stateSince = 0;
        flashAt = Long.MIN_VALUE;
        collapseAt = Long.MIN_VALUE;
        engageAt = Long.MIN_VALUE;
        transitAt = Long.MIN_VALUE;
        unwindAt = Long.MIN_VALUE;
        warnedAt = Long.MIN_VALUE;
        heardAt = Long.MIN_VALUE;
        givenUp = false;
        group = List.of();
        // The way of a trip that is over for them: kept, it would time the next one's spin-up (review, 2026-12-28).
        way = Kind.NORMAL;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // The Movie's normal warp (the Voidcraft bridge demo): a clock for each of its moments, read by the sky's warp
    // space, the bow and the net, and the camera's shake. 0 is the moment itself; negative is before it.

    /** How long before the snap the bow is drawn: the server's 3 s spin-up. */
    public static final double BOW_SECONDS = SPIN_UP_NANOS / 1e9;
    /** How far short of the snap a drawn bow waits for it. */
    static final double HELD_SECONDS = 1e-3;
    /** How long a hull held at the snap for a late server takes to stop shaking, seconds. */
    private static final double SETTLES_SECONDS = 0.5;

    /**
     * The snap clock of a ship nobody has said is gone yet: it runs to {@link #HELD_SECONDS} short of the snap, waits
     * there, and in the next half second creeps through what is left without ever reaching it. The hull's shake goes
     * by that last bit ({@link WarpMotion#departure}): whole when the word comes on time, gone when it is late.
     *
     * @param run seconds past the end of her spin-up, negative before it
     * @return the clock, always under 0
     */
    static double heldClock(double run) {
        return run < -HELD_SECONDS ? run : -HELD_SECONDS * (1 - 0.999 * WarpMotion.ease(0, SETTLES_SECONDS, run));
    }

    /** How long after the snap the strings still whip. */
    public static final double SNAP_SECONDS = 2.2;
    /** How long the net goes on catching her after she drops out. */
    public static final double CATCH_SECONDS = 3.4;
    /** How long before the drop-out the net is already there, read from the eta. */
    public static final double CATCH_LEAD_SECONDS = 0.6;

    /**
     * @param kind a kind of warp
     * @return how long its spin-up is, from the first sign of it to the jump
     */
    public static double spinUpSeconds(Kind kind) {
        return switch (kind) {
            case NORMAL -> BOW_SECONDS;
            case TRANSWARP -> TranswarpMotion.SPIN_UP_SECONDS;
            case RIPTIDE -> RiptideMotion.SPIN_UP_SECONDS;
        };
    }

    /** @return which kind of warp she is on, or was last on */
    public Kind way() {
        return way;
    }

    private double catchSeconds() {
        return switch (way) {
            case NORMAL -> CATCH_SECONDS;
            case TRANSWARP -> TranswarpMotion.ARRIVAL_SECONDS;
            case RIPTIDE -> RiptideMotion.ARRIVAL_SECONDS;
        };
    }

    private long engageAt = Long.MIN_VALUE;
    private long transitAt = Long.MIN_VALUE;
    /** How many times faster than it was drawn the bow is let down when a spin-up is stood down. */
    public static final double UNWIND_RATE = 2;
    private long unwindAt = Long.MIN_VALUE;
    private double unwindFrom;

    /** The snap clock running back after a spin-up was stood down, NaN when none was or it is done. */
    private double unwinding(long now) {
        if (unwindAt == Long.MIN_VALUE || now < unwindAt || current.state() == State.TRANSIT) {
            return Double.NaN;
        }
        double k = unwindFrom - (now - unwindAt) / 1e9 * UNWIND_RATE;
        return k < -spinUpSeconds(way) ? Double.NaN : k;
    }

    /**
     * @param now the clock
     * @return seconds from the snap (the bubble forming and her going): from {@code -BOW_SECONDS} while the spin-up
     *     draws the bow, to {@link #SNAP_SECONDS} after it; NaN outside that
     */
    public double snapClock(long now) {
        double back = unwinding(now);
        if (!Double.isNaN(back)) {
            return back;
        }
        if (engageAt == Long.MIN_VALUE || !fresh(now)) {
            return Double.NaN;
        }
        double k;
        if (current.state() == State.ENGAGING) {
            // Drawn and held until the server says she has gone: 0 is the snap itself, and nothing may flash before it.
            k = heldClock((now - engageAt) / 1e9 - spinUpSeconds(way));
        } else if (transitAt != Long.MIN_VALUE && transitAt >= engageAt
                && (current.state() == State.TRANSIT || collapseAt >= transitAt)) {
            k = (now - transitAt) / 1e9;
        } else {
            return Double.NaN;
        }
        return k > SNAP_SECONDS ? Double.NaN : k;
    }

    /**
     * @param now the clock
     * @return seconds from the drop-out: a little before it, read from the eta, to {@link #CATCH_SECONDS} after it;
     *     NaN outside that
     */
    public double catchClock(long now) {
        if (current.state() == State.TRANSIT && fresh(now)) {
            double left = current.etaTicks() / 20.0 - sinceRecord(now);
            return left <= CATCH_LEAD_SECONDS && current.etaTicks() > 0 ? -Math.max(0, left) : Double.NaN;
        }
        if (collapseAt != Long.MIN_VALUE && now >= collapseAt) {
            double q = (now - collapseAt) / 1e9;
            return q <= catchSeconds() ? q : Double.NaN;
        }
        return Double.NaN;
    }

    /**
     * The Movie's bubble round her hull: it forms over the spin-up, sweeping on from her bow (its alpha from 3 s
     * before the snap to 1.3 s before, its sweep from 3.1 s to 1.2 s before), holds the whole way in warp, and after
     * the drop-out fades as it swells by two-fifths.
     *
     * @param now the clock
     * @return {alpha, sweep 0 to 1, swell from 1}, or empty when there is no bubble
     */
    public Optional<double[]> bubble(long now) {
        if (way != Kind.NORMAL) {
            // The Movie's transwarp has the tunnel round her instead, and its Riptide her own light.
            return Optional.empty();
        }
        double back = unwinding(now);
        if (!Double.isNaN(back)) {
            return Optional.of(new double[] {ease(-3, -1.3, back), ease(-3.1, -1.2, back), 1});
        }
        if (!fresh(now) && (collapseAt == Long.MIN_VALUE || now < collapseAt)) {
            return Optional.empty();
        }
        if (current.state() == State.ENGAGING && engageAt != Long.MIN_VALUE) {
            double x = (now - engageAt) / 1e9 - BOW_SECONDS;
            return Optional.of(new double[] {ease(-3, -1.3, x), ease(-3.1, -1.2, x), 1});
        }
        if (current.state() == State.TRANSIT) {
            return Optional.of(new double[] {1, 1, 1});
        }
        if (collapseAt != Long.MIN_VALUE && now >= collapseAt) {
            double q = (now - collapseAt) / 1e9;
            return q > CATCH_SECONDS ? Optional.empty()
                    : Optional.of(new double[] {Math.exp(-q * 1.9), 1, 1 + 0.4 * (1 - Math.exp(-q * 3))});
        }
        return Optional.empty();
    }

    /** The Movie's {@code ez}: a smooth step from a to b. */
    public static double ease(double a, double b, double v) {
        double x = clamp((v - a) / (b - a));
        return x * x * (3 - 2 * x);
    }

    /**
     * @param now the clock
     * @return seconds left in her transit, read from the eta; NaN when she is not in transit
     */
    public double secondsToDropOut(long now) {
        if (current.state() != State.TRANSIT || !fresh(now) || current.etaTicks() <= 0) {
            return Double.NaN;
        }
        return Math.max(0, current.etaTicks() / 20.0 - sinceRecord(now));
    }

    /**
     * @param now the clock
     * @return seconds since the jump that took her into the transit she is in, NaN when she is in none
     */
    public double secondsSinceJump(long now) {
        return current.state() == State.TRANSIT && fresh(now) && transitAt != Long.MIN_VALUE ? (now - transitAt) / 1e9
                : Double.NaN;
    }

    /**
     * @param now the clock
     * @return how much of the sky is warp space: all of it from just after the snap, inside its flash, and none from
     *     the moment she drops out. The Movie cuts between the two; it never fades
     */
    public double warpSpace(long now) {
        if (current.state() == State.TRANSIT && fresh(now) && transitAt != Long.MIN_VALUE) {
            return now - transitAt >= (way == Kind.TRANSWARP ? TRANSWARP_CUT_NANOS : CUT_NANOS) ? 1 : 0;
        }
        return 0;
    }

    /** How long after the snap the sky cuts to warp space, inside the flash. */
    static final long CUT_NANOS = (long) (WarpMotion.THROWN_SECONDS * 1e9);
    private static final long TRANSWARP_CUT_NANOS = (long) (TranswarpMotion.CUT_SECONDS * 1e9);

    /**
     * How much of the Movie's slow look-round and roll the view has: it comes in through the spin-up, holds under way
     * and settles after the drop-out, so the view never jumps into it or out of it.
     *
     * @param now the clock
     * @return 0 to 1
     */
    public double swayAmount(long now) {
        double k = snapClock(now);
        if (!Double.isNaN(k)) {
            return WarpMotion.ease(-3, -1.8, k);
        }
        if (current.state() == State.TRANSIT && fresh(now)) {
            return 1;
        }
        double q = catchClock(now);
        return Double.isNaN(q) ? 0 : 1 - WarpMotion.ease(1.6, catchSeconds(), q);
    }

    /**
     * The Movie's shake aboard: it rises as the bow is drawn, peaks at the snap, and comes again, shorter, as the net
     * catches her. Between them, under way, she rides smoothly.
     *
     * @param now the clock
     * @param reducedMotion whether motion is reduced: none
     * @return how hard she shakes, 0 to about 3.5 at the snap
     */
    public double shake(long now, boolean reducedMotion) {
        if (reducedMotion) {
            return 0;
        }
        double k = snapClock(now);
        double q = catchClock(now);
        // Held at the snap for a late server, she trembles; the spin-up's shake would otherwise stay at its peak.
        double held = 1 - 0.88 * WarpMotion.ease(0, 2, overdue(now));
        if (way == Kind.TRANSWARP) {
            double left = secondsToDropOut(now);
            return TranswarpMotion.shake(k, Double.isNaN(left) ? q : -left, warpSpace(now) > 0) * held
                    + shudder(now, false) * 0.8;
        }
        if (way == Kind.RIPTIDE) {
            return RiptideMotion.shake(k, q) * held + shudder(now, false) * 0.8;
        }
        double s = 0;
        if (!Double.isNaN(k)) {
            s += bump(k, -1.2, -0.05, 0.2, 1.3) * 0.8 + 1.7 * WarpMotion.rattle(k, 0, 1);
        }
        if (!Double.isNaN(q)) {
            s += bump(q, -0.3, 0, 0.2, 1.1) * 0.7 + 1.7 * WarpMotion.rattle(q, 0, 1);
        }
        return s * held + shudder(now, false) * 0.8;
    }

    /**
     * @param now the clock
     * @return whether she is anywhere in a warp the camera feels: drawing the bow, in warp space, or being caught
     */
    public boolean underWay(long now) {
        return !Double.isNaN(snapClock(now)) || !Double.isNaN(catchClock(now))
                || current.state() == State.TRANSIT && fresh(now);
    }

    /** Metres in one light-year (IAU). */
    public static final double METRES_PER_LIGHT_YEAR = 9_460_730_472_580_800.0;
    private static final double LIGHT_METRES_PER_SECOND = 299_792_458.0;

    /**
     * What her sensors read in transit: the speed and the distance going by, from the leg's length, the progress and
     * the eta, run on between records so the numbers move every frame.
     *
     * @param now the clock
     * @return the sensor line, or empty when there is nothing to read (no leg length, or not in transit)
     */
    public Optional<String> sensors(long now) {
        Progress p = current;
        double leg = p.legMetres();
        if (p.state() != State.TRANSIT || !fresh(now) || leg <= 0 || p.etaTicks() <= 0) {
            return Optional.empty();
        }
        double done = p.progressPermille() / 1000.0;
        double left = leg * (1 - done);
        double speed = left / (p.etaTicks() / 20.0);
        double since = sinceRecord(now);
        double gone = Math.min(leg, leg * done + speed * since);
        return Optional.of(String.format(Locale.ROOT, "speed %s c   gone %.2f ly   to go %.2f ly",
                big(speed / LIGHT_METRES_PER_SECOND), gone / METRES_PER_LIGHT_YEAR,
                Math.max(0, leg - gone) / METRES_PER_LIGHT_YEAR));
    }

    private static String big(double value) {
        if (value >= 1e6) {
            return String.format(Locale.ROOT, "%.2f million", value / 1e6);
        }
        if (value >= 1e3) {
            return String.format(Locale.ROOT, "%,.0f", value);
        }
        return String.format(Locale.ROOT, "%.1f", value);
    }

    private static double smooth(double a, double b, double v) {
        double x = clamp((v - a) / (b - a));
        return x * x * (3 - 2 * x);
    }

    /** Up from a to b, held, down from c to d: the Movie's {@code bump}. */
    static double bump(double t, double a, double b, double c, double d) {
        return smooth(a, b, t) * (1 - smooth(c, d, t));
    }

    /** @return the last record */
    public Progress current() {
        return current;
    }

    /** Interpolate to the next scheduled record. A stalled server may still be a long way from arrival. */
    private double sinceRecord(long now) {
        double elapsed = Math.max(0, (now - receivedAt) / 1e9);
        return follow == null ? elapsed : Math.min(0.25, elapsed);
    }

    private boolean fresh(long now) {
        return current.state() == State.IDLE || follow != null && follow.confirmed()
                || now - receivedAt <= STALE_NANOS
                || current.state() == State.ENGAGING && !givenUp && heardAt != Long.MIN_VALUE
                && now - heardAt <= STALE_NANOS;
    }

    /** When anything at all was last heard from the server, or {@link Long#MIN_VALUE}. */
    private long heardAt = Long.MIN_VALUE;
    /** Her spin-up was let go for a silence: only a record of hers takes it up again, not any packet that comes. */
    private boolean givenUp;

    /**
     * Anything at all was heard from the server: a packet of any kind, however late its warp record is. The Cosco hang
     * of 2026-12-29: her server's tick stood still for 8 s right after ENGAGE while her client went on hearing it (the
     * engine's packets, 22 a second), and at {@link #STALE_NANOS} her spin-up would have been let go, her warp light
     * put out and her hull leapt back to rest. So a spin-up is held drawn while the server is heard from at all, and
     * let go only when it has said nothing whatever for {@link #STALE_NANOS}: a server that is really gone. Only the
     * spin-up is held so: a tunnel or a charge the server stops confirming still fades on its own record's age.
     *
     * @param now the client's monotonic clock when it was heard, nanoseconds
     */
    public void heard(long now) {
        if (current.state() == State.ENGAGING && now - Math.max(heardAt, receivedAt) > STALE_NANOS) {
            givenUp = true;
        }
        if (heardAt == Long.MIN_VALUE || now > heardAt) {
            heardAt = now;
        }
    }

    /**
     * @param now the clock
     * @return seconds the spin-up has run past its own length while the server has not yet said she has gone; 0 when
     *     she is not spinning up, the spin-up is not yet over, or she has been let go
     */
    public double overdue(long now) {
        if (current.state() != State.ENGAGING || engageAt == Long.MIN_VALUE || !fresh(now)) {
            return 0;
        }
        return Math.max(0, (now - engageAt) / 1e9 - spinUpSeconds(way));
    }

    /**
     * @param now the clock
     * @param reducedMotion whether motion is reduced: no stretch, the tunnel cross-fades in
     * @return how far spin-up has stretched the stars, 0 to 1
     */
    public double stretch(long now, boolean reducedMotion) {
        if (reducedMotion || current.state() != State.ENGAGING || !fresh(now)) {
            return 0;
        }
        return clamp((now - stateSince) / (double) SPIN_UP_NANOS);
    }

    /**
     * @param now the clock
     * @return how much of the sky is the warp tunnel, 0 to 1
     */
    public double tunnel(long now) {
        if (current.state() == State.TRANSIT && fresh(now)) {
            return clamp((now - stateSince) / (double) OPEN_NANOS);
        }
        if (collapseAt != Long.MIN_VALUE && now - collapseAt < COLLAPSE_NANOS) {
            return 1 - clamp((now - collapseAt) / (double) COLLAPSE_NANOS);
        }
        return 0;
    }

    /**
     * @param now the clock
     * @param reducedFlash whether flashes are reduced: none is drawn
     * @return how bright the bubble's flash is, 0 to 1
     */
    public double flash(long now, boolean reducedFlash) {
        if (reducedFlash || flashAt == Long.MIN_VALUE || now - flashAt >= FLASH_NANOS || now < flashAt) {
            return 0;
        }
        double t = (now - flashAt) / (double) FLASH_NANOS;
        return (1 - t) * (1 - t);
    }

    private List<Warp.Mate> group = List.of();

    /**
     * The group her ship goes to warp in was told (the owner's order of 2026-12-29).
     *
     * @param told the group, every ship of it in place order
     */
    public void grouped(Warp.Group told) {
        group = told.mates().size() > 1 ? told.mates() : List.of();
    }

    /**
     * @return the group her ship goes to warp in, every ship of it (herself too) in place order, each with her place
     *     and her beat after the leader; empty when she goes alone
     */
    public List<Warp.Mate> group() {
        return group;
    }

    /** When the crew were warned of turbulence ahead, or {@link Long#MIN_VALUE}. */
    private long warnedAt = Long.MIN_VALUE;
    private long turbulenceSeed;

    /**
     * Issue #43's turbulence, as the owner ordered it on 2026-12-29: the crew were warned it is ahead. It strikes
     * {@link TurbulenceMotion#WARNING} seconds later, three times, and is over {@link TurbulenceMotion#END} seconds
     * after its first blow.
     *
     * @param now the clock
     * @param seed the turbulence's own number, from the server, the same for every ship of a group
     */
    public void warned(long now, long seed) {
        warnedAt = now;
        turbulenceSeed = seed;
    }

    /** @return the seed of the turbulence last told, zero before any */
    public long turbulenceSeed() {
        return turbulenceSeed;
    }

    /** Seconds from the first blow, or {@code NaN} with no turbulence told. */
    private double turbulenceClock(long now) {
        return warnedAt == Long.MIN_VALUE ? Double.NaN : (now - warnedAt) / 1e9 - TurbulenceMotion.WARNING;
    }

    /**
     * @param now the clock
     * @param calm reduced motion: she is not thrown about
     * @return the turbulence now, {@link TurbulenceMotion.Frame#NONE} outside it
     */
    public TurbulenceMotion.Frame turbulence(long now, boolean calm) {
        return TurbulenceMotion.at(turbulenceClock(now), turbulenceSeed, calm);
    }

    /**
     * @param index which blow, 0 to {@link TurbulenceMotion#blows()} - 1
     * @param now the clock
     * @return the blow now; with no turbulence told, one a thousand seconds off, so a shader never strikes it
     */
    public TurbulenceMotion.Blow blow(int index, long now) {
        double q = turbulenceClock(now);
        return TurbulenceMotion.blow(index, Double.isNaN(q) ? -1000 : q, turbulenceSeed);
    }

    /**
     * @param now the clock
     * @param reducedMotion whether motion is reduced: the shudder is then only a tint, never a shake, at half strength
     * @return how hard the field shudders, 0 to 1: the lane's strain between the blows and their light
     */
    public double shudder(long now, boolean reducedMotion) {
        TurbulenceMotion.Frame f = turbulence(now, false);
        double hard = Math.max(0, Math.min(1, Math.max(f.strain(), f.flash() / 1.3)));
        return (reducedMotion ? 0.5 : 1.0) * hard;
    }

    /**
     * The shock thrown out of the vanishing point as the tunnel collapses, at arrival or drop-out.
     *
     * @param now the clock
     * @return 1 the moment the tunnel starts to collapse, falling to 0 as it is gone; 0 otherwise
     */
    public double exitShock(long now) {
        if (collapseAt == Long.MIN_VALUE || now < collapseAt || now - collapseAt >= COLLAPSE_NANOS) {
            return 0;
        }
        return 1 - (now - collapseAt) / (double) COLLAPSE_NANOS;
    }

    /** @return whether the drive is on an emergency warp (ADR-0171 Amendment 5): its effects burn amber and red */
    public boolean emergency() {
        return current.emergency();
    }

    /** @return whether the last flash was an emergency drop-out's, so it is drawn red */
    public boolean flashRed() {
        return flashRed;
    }

    /** @return the direction of travel in the world's horizontal plane, when a leg is in hand */
    public Optional<double[]> heading() {
        double x = current.headingX();
        double z = current.headingZ();
        double length = Math.hypot(x, z);
        return length < 0.5 ? Optional.empty() : Optional.of(new double[] {x / length, z / length});
    }

    /**
     * @param now the clock
     * @return how far along the lane the drive is, 0 to 1, for the destination star's growth
     */
    public double progress(long now) {
        return current.progressPermille() / 1000.0;
    }

    /**
     * @param now the clock
     * @return whether the HUD strip is shown
     */
    public boolean strip(long now) {
        if (!fresh(now)) {
            return false;
        }
        return current.state() != State.IDLE || current.refusal() != Warp.Refusal.NONE && now - stateSince < 8e9;
    }

    /** @return the strip's headline, by the name of the drive she goes by */
    public String headline() {
        Progress p = current;
        String drive = switch (p.kind()) {
            case NORMAL -> "WARP";
            case TRANSWARP -> "TRANSWARP";
            case RIPTIDE -> "RIPTIDE";
        };
        String how = p.emergency() ? "EMERGENCY " + drive : drive;
        return switch (p.state()) {
            case IDLE -> p.refusal() == Warp.Refusal.NONE ? "WARP DRIVE IDLE" : "WARP DRIVE STOOD DOWN";
            case VALIDATING -> how + (p.emergency() ? " AUTHORIZED  " : " DRIVE ARMED  ") + arrow(p);
            case CHARGING -> (p.refusal() != Warp.Refusal.NONE ? how + (p.emergency() ? " HOLDING  "
                    : " FIELD HOLDING  ") : p.emergency() ? how + " FIELD CHARGING  "
                    : "CHARGING " + drive + " FIELD  ") + arrow(p);
            case READY -> how + (p.emergency() ? " READY  " : " FIELD READY  ") + arrow(p);
            case ENGAGING -> (p.emergency() ? "ENGAGING " + how : "ENGAGING") + "  " + arrow(p);
            case TRANSIT -> how + "  " + arrow(p);
            case DROPPING_OUT -> "EMERGENCY DROP OUT";
            case ARRIVING -> "DROPPING OUT OF " + drive;
            case COOLDOWN -> "WARP COILS VENTING";
            case RECOVERING -> "WARP DRIVE RECOVERING";
            case QUARANTINED -> "WARP DRIVE HELD FOR THE OPERATOR";
        };
    }

    /** @return the strip's detail line */
    public String detail() {
        Progress p = current;
        if (p.refusal() != Warp.Refusal.NONE && (p.state() == State.IDLE || p.state() == State.CHARGING)) {
            return p.refusal().text() + (p.refusal().fix().isEmpty() ? "" : ": " + p.refusal().fix());
        }
        if (p.waiting() != Warp.Waiting.NONE) {
            // Longer than anybody should wait without a word: why, in place of the times that no longer run.
            return p.waiting().text();
        }
        return switch (p.state()) {
            case VALIDATING -> p.emergency() ? String.format(Locale.ROOT, "checking what she has left: %d of %d coils"
                    + " working", p.functionalCoils(), p.coils()) : "checking her systems";
            case CHARGING -> String.format(Locale.ROOT, "field %d%%  coils %d%%%s", p.chargePermille() / 10,
                    p.coilHeatPermille() / 10, p.etaTicks() > 0 ? "  full in " + time(p.etaTicks()) : "");
            case READY -> p.emergency() ? "Engineering confirmation overridden. ENGAGE when ready."
                    : p.confirmed() ? "Engineering confirms. ENGAGE when ready."
                    : "awaiting Engineering's confirmation";
            case ENGAGING -> "the bubble is forming";
            case TRANSIT -> String.format(Locale.ROOT, "%d%%  arrival in %s  coils %d%%", p.progressPermille() / 10,
                    time(p.etaTicks()), p.coilHeatPermille() / 10);
            case DROPPING_OUT -> String.format(Locale.ROOT, "%d%% along the lane: %s", p.progressPermille() / 10,
                    dropText(p.dropCause()));
            case ARRIVING -> "arriving at " + p.toName();
            case COOLDOWN -> String.format(Locale.ROOT, "coil heat %d%%", p.coilHeatPermille() / 10);
            default -> "";
        };
    }

    /** @return the strip's bar, 0 to 1: the field while charging, the lane in transit, coil heat while venting */
    public double bar() {
        Progress p = current;
        return switch (p.state()) {
            case CHARGING, READY, VALIDATING -> p.chargePermille() / 1000.0;
            case TRANSIT, DROPPING_OUT, ARRIVING -> p.progressPermille() / 1000.0;
            case COOLDOWN -> Math.min(1, p.coilHeatPermille() / 1000.0);
            default -> 0;
        };
    }

    private static String arrow(Progress p) {
        return p.fromName().isEmpty() ? p.toName() : p.fromName() + " → " + p.toName();
    }

    private static String dropText(DropCause cause) {
        return switch (cause) {
            case NONE -> "arrived";
            case ABORTED -> "aborted from the bridge";
            case POWER_LOST -> "the coils lost power";
            case COIL_OVERHEAT -> "the coils overheated";
            case COIL_LOST -> "a warp coil was lost";
            case CORE_LOST -> "the warp core went offline";
            case INTERDICTED -> "something pulled us out";
            case RECOVERY -> "the drive was restarted";
            case DESTINATION_LOST -> "the destination could not take us";
            case DRIVE_CORE_LOST -> "the drive core was lost";
            case HOST_DROPPED -> "the bubble we rode collapsed";
            case LEFT_BUBBLE -> "we flew out of the bubble we rode";
        };
    }

    /**
     * How one arming check reads on the warp panel: what is in order when it passes, the refusal's own words when it
     * does not. A passing "no route" read as a fault live.
     *
     * @param check the check
     * @param passes whether it passes
     * @return the line's words, lower case
     */
    public static String checkLabel(Warp.Refusal check, boolean passes) {
        if (!passes) {
            return check.text();
        }
        return switch (check) {
            case NO_ROUTE, ROUTE_STALE, ROUTE_SUPERSEDED -> "route confirmed";
            case NO_WARP_LEG, NOT_AT_LEG_START -> "on the warp leg";
            case NO_DRIVE -> "warp coils fitted";
            case COIL_DAMAGED -> "coils intact";
            case COIL_OVERHEATED -> "coil heat";
            case CORE_OFFLINE, CORE_OVERHEATED, COOLING_FAILED -> "reactor";
            case INSUFFICIENT_POWER -> "power";
            case NAVIGATION_LOST -> "navigation";
            case UNSAFE_CONDITION, DESTROYED, MISSION_KILLED -> "ship condition";
            case NO_FUNCTIONAL_COIL -> "a warp coil working";
            case DESTINATION_UNAVAILABLE -> "destination";
            case BLOCKED -> "lane clear";
            case IN_GRAVITY_WELL -> "clear of gravity wells";
            case NOT_IN_SPACE -> "in space";
            case TOO_FAST -> "speed";
            case NOT_CONFIRMED -> "Engineering confirmed";
            case NOT_CHARGED -> "field charged";
            case NOT_LINED_UP -> "bow on her lane";
            case NO_DRIVE_CORE -> "drive core";
            case NEEDS_TRANSWARP -> "Transwarp for this lane";
            default -> check.name().toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
        };
    }

    /**
     * @param ticks server ticks
     * @return {@code m:ss}
     */
    public static String time(long ticks) {
        long seconds = (ticks + 19) / 20;
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }

    private static double clamp(double value) {
        return Math.max(0, Math.min(1, value));
    }
}
