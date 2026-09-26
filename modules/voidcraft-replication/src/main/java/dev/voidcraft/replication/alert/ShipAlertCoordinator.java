package dev.voidcraft.replication.alert;

import dev.voidcraft.contract.alert.ShipAlertEntry;
import dev.voidcraft.contract.alert.ShipAlertProjection;
import dev.voidcraft.model.alert.ShipAlertView;
import dev.voidcraft.model.bridge.BridgeReadoutCadence;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * Change-only delivery of Issue #161 alert projections, one cursor per observer and ship.
 *
 * <p>The shape is {@code BridgeReadoutCoordinator}'s, for the same reasons: the caller hands in the
 * complete entitlement frame every tick; a pair missing from it is actively cleared, so standing
 * up from a console or stepping off the hull cannot leave a stale alert on a client; a restart or a
 * reconnect has no cursor and receives the current picture at once.
 *
 * <ul>
 *   <li>The <b>interval gate</b> ({@link BridgeReadoutCadence#MIN_PUBLISH_INTERVAL_TICKS}) runs
 *       before anything is projected, measured from the last tick a pair was <i>considered</i>. A
 *       sustained burst therefore costs at most five deliveries a second per observer, however many
 *       events it raises.
 *   <li>The <b>display comparison</b> ignores the remaining lifetime of an event-raised alert,
 *       which falls every tick: the client counts it down from the value it was last sent, so a
 *       countdown alone is never a packet. A changed count, level, subject, membership or ship level
 *       is.
 *   <li>A pair whose <b>scope changed</b> — sat down, stood up, moved seat — skips the gate, so a
 *       seat never keeps drawing detail its new scope does not grant.
 * </ul>
 *
 * <p>Single-threaded by contract: the server game thread owns an instance.
 */
public final class ShipAlertCoordinator {

    private final ShipAlertProjector projector = new ShipAlertProjector();
    private final Map<ObserverShip, Considered> considered = new LinkedHashMap<>();
    private final Map<ObserverShip, Delivered> delivered = new LinkedHashMap<>();

    /**
     * Publishes one complete entitlement frame.
     *
     * @param views each ship's live alerts, read lazily and at most once per ship per call
     * @param entitled every entitled observer, per ship
     * @param tick the publishing tick
     * @param sink the transport boundary
     * @return how many projections were delivered
     */
    public int publish(
            Function<ShipKey, ShipAlertView> views,
            Map<ShipKey, List<ShipAlertProjector.Observer>> entitled,
            long tick,
            Sink sink) {
        Objects.requireNonNull(views, "views");
        Objects.requireNonNull(entitled, "entitled");
        Objects.requireNonNull(sink, "sink");
        Set<ObserverShip> retained = new LinkedHashSet<>();
        Map<ShipKey, ShipAlertView> read = new LinkedHashMap<>();
        int published = 0;
        for (Map.Entry<ShipKey, List<ShipAlertProjector.Observer>> entry : entitled.entrySet()) {
            ShipKey ship = Objects.requireNonNull(entry.getKey(), "ship");
            for (ShipAlertProjector.Observer observer : unique(entry.getValue())) {
                ObserverShip key = new ObserverShip(observer.id(), ship);
                retained.add(key);
                Considered last = considered.get(key);
                if (last != null
                        && last.scope().equals(observer)
                        && !BridgeReadoutCadence.pastInterval(last.tick(), tick)) {
                    continue;
                }
                considered.put(key, new Considered(tick, observer));
                ShipAlertView view = read.computeIfAbsent(ship, views);
                ShipAlertProjection projection = projector.project(view, observer, tick);
                Delivered previous = delivered.get(key);
                if (previous != null && sameDisplay(previous.projection(), previous.tick(), projection, tick)) {
                    continue;
                }
                long version = previous == null ? 1L : Math.incrementExact(previous.version());
                if (sink.send(observer.id(), ship, projection.withStateVersion(version))) {
                    delivered.put(key, new Delivered(version, projection, tick));
                    published++;
                }
            }
        }
        for (ObserverShip stale : new ArrayList<>(considered.keySet())) {
            if (retained.contains(stale)) {
                continue;
            }
            if (!delivered.containsKey(stale)) {
                considered.remove(stale);
                continue;
            }
            if (sink.clear(stale.observerId(), stale.ship())) {
                delivered.remove(stale);
                considered.remove(stale);
            }
        }
        return published;
    }

    /** Forgets one disconnected observer so a reconnect is a full current-state delivery. */
    public void disconnect(long observerId) {
        delivered.keySet().removeIf(key -> key.observerId() == observerId);
        considered.keySet().removeIf(key -> key.observerId() == observerId);
    }

    /**
     * Whether any client is still holding a projection for a ship, so the caller keeps whatever it
     * needs to address a clear to it — a ship that just left the active set is cleared from its
     * observers' clients, and one refused clear must not strand the rest.
     *
     * @param ship the ship
     * @return true while any pair for it is delivered
     */
    public boolean holds(ShipKey ship) {
        for (ObserverShip key : delivered.keySet()) {
            if (key.ship().equals(ship)) {
                return true;
            }
        }
        return false;
    }

    /** @return pairs a client currently holds a projection for */
    public int retainedPairs() {
        return delivered.size();
    }

    /** @return pairs holding a cadence cursor, delivered or not */
    public int trackedPairs() {
        return considered.size();
    }

    /**
     * Whether a client holding {@code previous} would show exactly what {@code next} describes, now
     * and until each alert expires.
     *
     * <p>An event alert's remaining lifetime is compared as the <i>absolute</i> tick it expires on —
     * the tick it was delivered plus what it had left — not as the number itself, which falls every
     * tick. So a countdown alone is never a packet, but an alert re-armed by a fresh occurrence is,
     * even when its count happens to land on the value already delivered: a re-raise just after
     * expiry restarts the count at one, and a saturated count stops moving. An independent review
     * of the first draft caught exactly that, which left a client dropping an alert the server still
     * held.
     *
     * @param previous what was last delivered
     * @param previousTick the tick it was delivered on
     * @param next what this tick derived
     * @param nextTick this tick
     * @return true when nothing displayed changed
     */
    static boolean sameDisplay(
            ShipAlertProjection previous, long previousTick, ShipAlertProjection next, long nextTick) {
        if (previous.scope() != next.scope()
                || previous.shipLevel() != next.shipLevel()
                || previous.rolledUp() != next.rolledUp()
                || previous.entries().size() != next.entries().size()) {
            return false;
        }
        for (int index = 0; index < previous.entries().size(); index++) {
            ShipAlertEntry before = previous.entries().get(index);
            ShipAlertEntry after = next.entries().get(index);
            if (before.kind() != after.kind()
                    || before.level() != after.level()
                    || !before.subject().equals(after.subject())
                    || before.count() != after.count()
                    || before.held() != after.held()
                    || (!after.held()
                            && previousTick + before.remainingTicks() != nextTick + after.remainingTicks())) {
                return false;
            }
        }
        return true;
    }

    private static List<ShipAlertProjector.Observer> unique(List<ShipAlertProjector.Observer> observers) {
        Objects.requireNonNull(observers, "observers");
        Map<Long, ShipAlertProjector.Observer> byId = new LinkedHashMap<>();
        for (ShipAlertProjector.Observer observer : observers) {
            Objects.requireNonNull(observer, "observer");
            byId.putIfAbsent(observer.id(), observer);
        }
        return List.copyOf(byId.values());
    }

    /** Transport boundary; false means the channel could not queue this delivery. */
    public interface Sink {

        boolean send(long observerId, ShipKey ship, ShipAlertProjection projection);

        boolean clear(long observerId, ShipKey ship);
    }

    private record ObserverShip(long observerId, ShipKey ship) {
    }

    private record Considered(long tick, ShipAlertProjector.Observer scope) {
    }

    private record Delivered(long version, ShipAlertProjection projection, long tick) {
    }
}
