package dev.voidcraft.model.propulsion;

import java.util.List;
import java.util.Objects;

/**
 * When a ship's exhaust is worth a packet, and how long the client still hears a burn that stopped.
 *
 * <p>Per-actuator state changes far more slowly than the tick rate: a ship holds a burn for
 * seconds and trims it in steps a viewer cannot resolve. So this channel is <b>change-driven,
 * coalesced, and rate limited</b> rather than per-tick-per-actuator, and every number that decides
 * which lives here, in one table, because the server's publisher and the client's store have to
 * agree about them. A client that expired a ship faster than the server republished it would blink
 * the whole bank off and on; a server that republished faster than a viewer can see a difference
 * would spend the tier's bandwidth budget on nothing.
 *
 * <p>Three rules, in the order they are applied:
 *
 * <ol>
 *   <li>Never more often than {@link #MIN_PUBLISH_INTERVAL_TICKS} on average, whatever changed. The one
 *       thing not held back is an engine going out: it is told on its tick, and paid for out of the same
 *       interval.</li>
 *   <li>Publish when the set {@linkplain #differsMaterially differs materially} from the last one
 *       delivered — a plume gained, lost, or moved, or a magnitude that moved by at least
 *       {@link #MAGNITUDE_EPSILON}.</li>
 *   <li>Republish a live set every {@link #HEARTBEAT_TICKS} even when nothing changed, so a
 *       dropped packet heals itself rather than leaving a ship burning on one client forever.</li>
 * </ol>
 */
public final class ThrusterPlumeCadence {

    /**
     * The shortest gap between two publications for one ship, in server ticks.
     *
     * <p>Five ticks is four updates a second: fast enough that a hard burn reads as arriving with
     * the throttle, slow enough that a ship trimming attitude every tick cannot turn its own
     * thruster bank into a packet storm. A cut is sent on the tick it happens even inside the
     * interval, but every packet, a cut too, is paid for out of it, so the average holds: one
     * packet an interval per ship, with a burst of at most one set of cuts. It is also the number
     * the per-observer bandwidth measurement multiplies by, so raising it is a budget change, not a
     * tuning change.
     */
    public static final int MIN_PUBLISH_INTERVAL_TICKS = 5;

    /**
     * How long a live, unchanged set goes before it is republished anyway, in server ticks.
     *
     * <p>One second, which is what a player who arrives mid-burn waits to see a steady burn light
     * up, and what an observer whose interest membership flickers waits to get it back.
     *
     * <p><b>The margin against {@link #CLIENT_STALE_TICKS} is the point of the number.</b> A
     * review measured the first draft's 40-tick heartbeat against a 60-tick stale window and found
     * exactly one packet of slack: missing two consecutive heartbeats expired a ship that was
     * still burning, and the client faded a live hull out and popped it back in. At one second
     * there are three heartbeats inside the stale window, and a steady burn costs one small packet
     * a second.
     */
    public static final int HEARTBEAT_TICKS = 20;

    /**
     * How far a normalised magnitude has to move to be worth a packet.
     *
     * <p>Three percent of rated thrust, about eight wire steps. Below it the change is not
     * distinguishable in a plume's length or brightness, and the client's own frame interpolation
     * covers the difference.
     */
    public static final double MAGNITUDE_EPSILON = 0.03;

    /**
     * How long a client keeps a ship's plumes without hearing about them again, in client ticks.
     *
     * <p>Three seconds: three heartbeats, so ordinary jitter never trips it, and short enough that
     * a ship whose server-side publisher has gone silent — unloaded, unsubscribed, out of interest
     * range — stops burning rather than hanging in the dark. It is also the backstop for the one
     * case a heartbeat cannot cover: a client that was inside the interest radius when a ship was
     * burning, left it before the ship cut thrust, and came back. {@link #STOP_REPEATS} narrows
     * that window; this closes it. A ship that leaves the active set, changes incarnation or is
     * retired is not left to it: the server tells her dark on that tick.
     */
    public static final int CLIENT_STALE_TICKS = 60;

    /**
     * How many times a cut is repeated before the server goes quiet about a dark ship.
     *
     * <p>A burn's end is published once and then suppressed — a dark ship needs no keep-alive, and
     * repeating it forever would cost every observer a packet a second for every ship that has
     * ever burned near them. But an observer who drifted out of the interest radius before the cut
     * and back in after it never heard it, and would hold a lit hull until
     * {@link #CLIENT_STALE_TICKS}. Repeating the empty set on the next two heartbeats narrows that
     * window from three seconds to two, for 2 &times; 9 bytes.
     */
    public static final int STOP_REPEATS = 2;

    /**
     * How long the client's store keeps fading a plume once its actuator stops firing, in client
     * ticks.
     *
     * <p>Six ticks, and only the engine sound reads it: a sound cut dead clicks. Nothing is drawn
     * from the fade. Since 2026-12-29 the picture is the fresh set alone, by the owner's word: the
     * frame after an engine is cut there is no flame, no hot throat, no light and no wake of it.
     */
    public static final int CLIENT_DECAY_TICKS = 6;

    private ThrusterPlumeCadence() {
    }

    /**
     * Whether two consecutive plume sets differ by enough for a viewer to see it.
     *
     * <p>Element-wise and order-sensitive, which is safe because the projector emits its selection
     * in a stable order: the sets it produces on two ticks with the same actuators firing are
     * equal, so an ordering difference is a real membership difference.
     *
     * @param previous the last set delivered, never null
     * @param current the set this tick, never null
     * @return true when the current set is worth a packet
     */
    public static boolean differsMaterially(
            List<ActuatorPlumeSample> previous, List<ActuatorPlumeSample> current) {
        Objects.requireNonNull(previous, "previous");
        Objects.requireNonNull(current, "current");
        if (previous.size() != current.size()) {
            return true;
        }
        for (int index = 0; index < current.size(); index++) {
            ActuatorPlumeSample before = previous.get(index);
            ActuatorPlumeSample after = current.get(index);
            if (!before.position().equals(after.position())
                    || !before.thrustDirection().equals(after.thrustDirection())
                    || before.actuatorClass() != after.actuatorClass()
                    || before.impaired() != after.impaired()) {
                return true;
            }
            if (Math.abs(before.magnitude() - after.magnitude()) >= MAGNITUDE_EPSILON) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a live set is due for its keep-alive republication.
     *
     * @param ticksSinceLastPublish how long since this ship last went on the wire
     * @return true at or past {@link #HEARTBEAT_TICKS}
     */
    public static boolean dueForHeartbeat(long ticksSinceLastPublish) {
        return ticksSinceLastPublish >= HEARTBEAT_TICKS;
    }

    /**
     * How much of a cut plume is left to draw.
     *
     * @param ticksSinceCutoff how long since the actuator stopped appearing in the authoritative
     *     set; a negative value is treated as the moment of the cut
     * @param partialTick the fraction of the current tick already elapsed, {@code [0, 1]}
     * @return {@code 1.0} at the cut, falling linearly to {@code 0.0} at
     *     {@link #CLIENT_DECAY_TICKS} and staying there
     */
    public static double cutoffFade(long ticksSinceCutoff, double partialTick) {
        double partial = Double.isFinite(partialTick)
                ? Math.max(0.0, Math.min(1.0, partialTick)) : 0.0;
        double elapsed = Math.max(0L, ticksSinceCutoff) + partial;
        return Math.max(0.0, Math.min(1.0, 1.0 - elapsed / CLIENT_DECAY_TICKS));
    }
}
