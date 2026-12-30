package dev.voidcraft.replication.propulsion;

import dev.voidcraft.model.propulsion.ActuatorPlumeSample;
import dev.voidcraft.model.propulsion.ThrusterPlumeCadence;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Decides which ships' exhaust is worth a packet this tick, and is the only thing that asks for a
 * projection at all.
 *
 * <p>The publish-phase delivery state for Issue #157's presentation channel, and the reason it is
 * not a per-tick stream. The caller hands in the tick's active ships and a way to project one;
 * this class applies {@link ThrusterPlumeCadence}'s rules — a minimum interval, a material change,
 * a keep-alive heartbeat, a bounded repeat of a cut — and calls the sink only for the ships that
 * pass. A ship that holds a steady burn therefore costs one packet a second rather than one every
 * tick, and a ship trimming its attitude every tick costs on average at most one every five.
 *
 * <p><b>An engine going out is told on its tick.</b> Inside the interval a ship last told burning is
 * asked {@link PlumeSource#stillBurning}, which is cheap, and the engines still burning go out at
 * once when any went out; the full projection still waits for the interval. The packet is paid for
 * out of the same interval, so the average does not change (see {@code cutInsideTheInterval}).
 *
 * <p><b>Pull, not push.</b> The full projection is fetched through {@link PlumeSource} <i>after</i> the
 * interval gate, not before it. A review measured the first draft projecting every active ship's
 * full solution every tick and discarding four fifths of that work inside this class — about 11%
 * of ADR-0003's whole P10 budget at {@code tier-l-capital}, spent on answers nobody was going to
 * send. The gate that needs no projection now runs first.
 *
 * <p>Delivery state is per ship rather than per observer, which is what keeps this affordable: the
 * payload is identical for everyone entitled to it — the interest radius decides <i>who</i> hears
 * it, and {@link ThrusterPlumeProjector} has already decided <i>what</i> may be heard — so there
 * is one change cursor per ship instead of one per pair.
 *
 * <p><b>A ship missing from one frame does not reset anything.</b> The first draft forgot a ship
 * the moment it fell out of the active set, which a review showed let a ship whose frame
 * membership flickered publish on <i>every</i> tick: each reappearance looked like a first
 * sighting, and a first sighting skips the interval gate. A cursor now survives
 * {@link ThrusterPlumeCadence#CLIENT_STALE_TICKS} of absence — by which point every client has
 * expired the ship on its own clock — so the rate limit holds across a gap and memory is still
 * bounded by the ships actually being simulated.
 *
 * <p>Single-threaded by contract: the server game thread owns an instance and calls it in the
 * publish phase.
 */
public final class ThrusterPlumeCoordinator {

    private final Map<ShipKey, Delivered> delivered = new LinkedHashMap<>();

    /** An engine remapping or lifecycle incarnation must not inherit a previous delivery origin/cursor. */
    public void forget(ShipKey ship) {
        delivered.remove(ship);
    }

    /**
     * Lets one ship go for good, as {@link #forget} does, but first tells whoever was told she burns that she does
     * not: a ship that left the active set or changed incarnation is not published again, and without this her last
     * burn would stay drawn until {@link ThrusterPlumeCadence#CLIENT_STALE_TICKS}.
     *
     * @param ship the ship
     * @param sink where the cut goes
     * @return whether a cut was sent
     */
    public boolean release(ShipKey ship, Sink sink) {
        Objects.requireNonNull(sink, "sink");
        Delivered previous = delivered.remove(ship);
        return previous != null && !previous.plumes().isEmpty() && sink.send(ship, List.of(), previous.plumes());
    }

    /**
     * The plumes of {@code published} that {@code current} still carries, each as {@code current} has it.
     *
     * <p>An engine is matched on its place and family, as the projector's stickiness matches it: the wire form
     * carries no component key.
     *
     * @param published the set last delivered
     * @param current the set now
     * @return the survivors, in the order of {@code published}
     */
    public static List<ActuatorPlumeSample> survivors(
            List<ActuatorPlumeSample> published, List<ActuatorPlumeSample> current) {
        List<ActuatorPlumeSample> survivors = new ArrayList<>(published.size());
        for (ActuatorPlumeSample was : published) {
            for (ActuatorPlumeSample now : current) {
                if (now.position().equals(was.position()) && now.actuatorClass() == was.actuatorClass()) {
                    survivors.add(now);
                    break;
                }
            }
        }
        return survivors;
    }

    /** Where one ship's current plume set comes from, asked only when it may be published. */
    @FunctionalInterface
    public interface PlumeSource {

        /**
         * Projects one ship's exhaust.
         *
         * @param ship the ship
         * @param previouslyPublished the last set delivered for it, so a projector can keep the
         *     set a client is already drawing; empty when there is none
         * @return the ship's current plumes, empty when nothing on it is visibly firing
         */
        List<ActuatorPlumeSample> plumesOf(ShipKey ship, List<ActuatorPlumeSample> previouslyPublished);

        /**
         * Which of the plumes last published for one ship are still visibly firing, asked on every tick inside the
         * interval while that set is not empty.
         *
         * <p>The default projects the ship and keeps what it still draws, which is exact for a source that never caps
         * its set. A capped one overrides it: a plume the cap gave to a brighter engine is not an engine gone out.
         *
         * @param ship the ship
         * @param published the last set delivered for it, never empty
         * @return those of {@code published} still firing, each as it burns now, in the order given
         */
        default List<ActuatorPlumeSample> stillBurning(ShipKey ship, List<ActuatorPlumeSample> published) {
            return survivors(published, plumesOf(ship, published));
        }
    }

    /** Where a due publication goes. */
    public interface Sink {

        /**
         * Sends one ship's current plume set to everyone entitled to see it.
         *
         * @param ship the burning ship
         * @param plumes the set, empty when the ship has just stopped burning
         * @param previous the set delivered before it, empty when there was none: the engines that went out are
         *     in it, and whoever stood near them is owed the news
         * @return true when the send happened; false leaves the coordinator's cursor untouched so
         *     the next tick tries again
         */
        boolean send(ShipKey ship, List<ActuatorPlumeSample> plumes, List<ActuatorPlumeSample> previous);
    }

    /**
     * Publishes one complete frame.
     *
     * @param ships every active ship this tick
     * @param tick the current server tick
     * @param source where a ship's plumes come from, called only for ships past the interval gate
     * @param sink where a due publication goes
     * @return how many ships were published this tick
     */
    public int publish(
            Collection<ShipKey> ships, long tick, PlumeSource source, Sink sink) {
        Objects.requireNonNull(ships, "ships");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(sink, "sink");
        int published = 0;
        for (ShipKey ship : ships) {
            Objects.requireNonNull(ship, "ship");
            Delivered previous = delivered.get(ship);
            if (previous != null) {
                delivered.put(ship, previous.seenAt(tick));
                if (!pastInterval(previous, tick)) {
                    if (!previous.plumes().isEmpty() && cutInsideTheInterval(ship, previous, tick, source, sink)) {
                        published++;
                    }
                    continue;
                }
            }
            List<ActuatorPlumeSample> plumes = List.copyOf(source.plumesOf(
                    ship, previous == null ? List.of() : previous.plumes()));
            if (!due(previous, plumes, tick)) {
                continue;
            }
            if (sink.send(ship, plumes, previous == null ? List.of() : previous.plumes())) {
                delivered.put(ship, new Delivered(tick, tick, paidUntil(previous, tick), tick, plumes,
                        stopsAfter(previous, plumes)));
                published++;
            }
        }
        forgetShipsGoneLongerThanAClientKeepsThem(tick);
        return published;
    }

    /**
     * Sends at once what is left of a burn when one of its engines has gone out, however recently the ship was last
     * published.
     *
     * <p>Only the engines still burning go: one lit since the last publication keeps the interval, so between two
     * ordinary publications the set on the wire only shrinks, and a cut is never larger than the set before it. A cut
     * is paid for as any packet is ({@link #paidUntil}): the next ordinary publication waits until the ship is back to
     * one packet an interval. That is the bound: on average one packet an interval per ship, none larger than a full
     * set, which is the worst case the interval alone allowed. Over any {@code w} ticks a ship sends at most
     * {@code w / MIN_PUBLISH_INTERVAL_TICKS + 2 + n} packets, {@code n} being the per-ship plume cap, because the
     * cuts after an ordinary publication can run ahead of the account by one set, each smaller than the last.
     *
     * <p>A single cut delays nothing: the burn after it goes out on the interval from the last ordinary publication,
     * as before. Only a ship whose engines go out more often than once an interval sees her new burns told later,
     * and those are what she is cutting again.
     */
    private boolean cutInsideTheInterval(
            ShipKey ship, Delivered previous, long tick, PlumeSource source, Sink sink) {
        List<ActuatorPlumeSample> burning = List.copyOf(source.stillBurning(ship, previous.plumes()));
        if (burning.size() >= previous.plumes().size()) {
            return false;
        }
        if (!sink.send(ship, burning, previous.plumes())) {
            return false;
        }
        delivered.put(ship, new Delivered(tick, previous.ordinaryTick(), paidUntil(previous, tick), tick, burning,
                stopsAfter(previous, burning)));
        return true;
    }

    /**
     * How many ships currently hold a delivery cursor, for bounded diagnostics and tests.
     *
     * @return the tracked ship count
     */
    public int trackedShips() {
        return delivered.size();
    }

    private void forgetShipsGoneLongerThanAClientKeepsThem(long tick) {
        for (ShipKey ship : new ArrayList<>(delivered.keySet())) {
            long absent = tick - delivered.get(ship).lastSeenTick();
            if (absent > ThrusterPlumeCadence.CLIENT_STALE_TICKS || absent < 0) {
                delivered.remove(ship);
            }
        }
    }

    /**
     * Whether enough ticks have passed to publish this ship again at all.
     *
     * <p>A tick that went backwards — a restart, a test clock, a runtime that re-based its
     * counter — publishes rather than waits. Waiting would mean a ship that is burning goes
     * unpublished until the clock climbs back past where it was, which on a fresh runtime is
     * never.
     */
    private static boolean pastInterval(Delivered previous, long tick) {
        long since = tick - previous.ordinaryTick();
        if (since < 0 || tick < previous.tick()) {
            return true;
        }
        return since >= ThrusterPlumeCadence.MIN_PUBLISH_INTERVAL_TICKS
                && previous.paidUntil() - tick <= ThrusterPlumeCadence.MIN_PUBLISH_INTERVAL_TICKS;
    }

    /**
     * Where a ship's account stands once one more packet is sent: every packet, a cut too, costs one interval.
     *
     * <p>A cut is never refused, so the account may run ahead of the clock; an ordinary publication then waits
     * until it is back within one interval (see {@link #pastInterval}). That is what keeps a ship to one packet an
     * interval on average, with one packet of burst, however often her engines go out.
     */
    private static long paidUntil(Delivered previous, long tick) {
        long from = previous == null || previous.paidUntil() < tick || tick < previous.tick()
                ? tick : previous.paidUntil();
        return from + ThrusterPlumeCadence.MIN_PUBLISH_INTERVAL_TICKS;
    }

    private static boolean due(
            Delivered previous, List<ActuatorPlumeSample> plumes, long tick) {
        if (previous == null) {
            // A ship nobody has been told about is only worth announcing once it is visibly
            // burning: announcing an empty set would be a packet that says "this ship exists and
            // is dark", which is both pointless and a disclosure this channel does not make.
            return !plumes.isEmpty();
        }
        long since = tick - previous.tick();
        if (since < 0) {
            return true;
        }
        if (ThrusterPlumeCadence.differsMaterially(previous.plumes(), plumes)) {
            return true;
        }
        if (!ThrusterPlumeCadence.dueForHeartbeat(since)) {
            return false;
        }
        // A live burn is kept alive indefinitely. A dark ship repeats its cut a bounded number of
        // times — for the observer who was not in range when it happened — and then goes quiet.
        return !plumes.isEmpty() || previous.stopsSent() < ThrusterPlumeCadence.STOP_REPEATS;
    }

    /**
     * How many <i>repeats</i> of the current dark state have been sent — the cut itself counts as
     * none, so a ship that stops burning is announced once and then repeated
     * {@link ThrusterPlumeCadence#STOP_REPEATS} times.
     */
    private static int stopsAfter(Delivered previous, List<ActuatorPlumeSample> plumes) {
        if (!plumes.isEmpty()) {
            return 0;
        }
        boolean wasAlreadyDark = previous != null && previous.plumes().isEmpty();
        return wasAlreadyDark ? previous.stopsSent() + 1 : 0;
    }

    /**
     * The last set delivered for one ship.
     *
     * @param tick the tick it was delivered on
     * @param ordinaryTick the tick of the last publication that was not a cut inside the interval: the interval is
     *     measured from it
     * @param paidUntil the tick the packets sent so far have paid the interval up to
     * @param lastSeenTick the last tick this ship was in the active frame at all
     * @param plumes what was delivered
     * @param stopsSent how many times the current dark state has been <i>repeated</i>; the cut
     *     itself is not a repeat
     */
    private record Delivered(long tick, long ordinaryTick, long paidUntil, long lastSeenTick,
            List<ActuatorPlumeSample> plumes, int stopsSent) {

        Delivered seenAt(long tick) {
            return new Delivered(this.tick, ordinaryTick, paidUntil, tick, plumes, stopsSent);
        }
    }
}
