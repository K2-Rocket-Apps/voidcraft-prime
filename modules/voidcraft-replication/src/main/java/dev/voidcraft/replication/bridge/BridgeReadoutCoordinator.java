package dev.voidcraft.replication.bridge;

import dev.voidcraft.contract.bridge.BridgeAlertProjection;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.bridge.HelmStationProjection;
import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.contract.helm.ControlAuthorityProjection;
import dev.voidcraft.contract.helm.KinematicsProjection;
import dev.voidcraft.contract.station.ControlLeaseProjection;
import dev.voidcraft.model.bridge.BridgeReadoutCadence;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.LongPredicate;

/**
 * Change-only delivery state for bridge readouts, one cursor per observer and ship.
 *
 * <p>The caller supplies the complete entitlement frame each tick. A pair missing from it is
 * actively cleared, so standing up from a console cannot leave another station's power detail on a
 * client. A new coordinator after restart and a reconnected observer both have no delivered
 * version and receive the current authoritative readout immediately, which is the same contract
 * {@code DecompressionReplicationCoordinator} established.
 *
 * <p><b>Two gates, because change-only alone is not enough here.</b> Issue #110's performance note
 * is that console state changes most ticks: a velocity readout does by definition, and a pair whose
 * readout is re-encoded every tick would cost more than the whole decompression channel.
 *
 * <ol>
 *   <li>The <b>interval gate</b> ({@link BridgeReadoutCadence#MIN_PUBLISH_INTERVAL_TICKS}) runs
 *       first and is consulted <i>before</i> anything is projected, for the reason
 *       {@code ThrusterPlumeCoordinator} records: projecting an answer this class is going to
 *       discard is work spent on a packet nobody will receive. It measures from the last tick a
 *       pair was <i>considered</i>, not the last tick it was sent — see {@link #considered} — and
 *       a seat whose scope changed skips it outright.
 *   <li>The <b>display comparison</b> decides whether the readout a seat is showing has actually
 *       changed. It compares at the precision a console draws — centimetres per second, whole
 *       newtons of residual, whole seconds of lease — rather than at the precision the simulation
 *       carries, so floating-point churn below what anyone can read is not a packet. Pose,
 *       sequence, and tick ride along on the next publication rather than causing one: nothing on
 *       a bridge readout displays them, and a hull's pose already reaches a client through the
 *       engine's own transform replication.
 * </ol>
 *
 * <p>Single-threaded by contract: the server game thread owns an instance and calls it in the
 * publish phase.
 */
public final class BridgeReadoutCoordinator {

    private final BridgeReadoutProjector projector = new BridgeReadoutProjector();

    /**
     * When each pair was last <i>considered</i>, and under what scope.
     *
     * <p>Separate from {@link #delivered} because they answer different questions, and conflating
     * them is a defect an independent review caught in the first draft of this class. "When was
     * this last sent" cannot drive the interval gate: a pair whose readout has not changed is never
     * sent, so a cursor written only on a successful send leaves the gate permanently open and the
     * projector runs every tick for every seat — in exactly the settled state the gate exists for.
     * The same hole swallowed a pair the transport refused, which had no cursor at all and was
     * re-projected every tick until it landed. Every pair past the gate writes here, whatever
     * happens to it afterwards.
     *
     * <p>Every key in {@link #delivered} is also a key here, which is what lets the clear pass
     * iterate this map alone.
     */
    private final Map<ObserverShip, Considered> considered = new LinkedHashMap<>();

    /** What each pair's client is actually holding, and under which transport version. */
    private final Map<ObserverShip, Delivered> delivered = new LinkedHashMap<>();

    /**
     * Publishes one complete entitlement frame.
     *
     * @param sources the committed state a readout is derived from
     * @param entitled every entitled observer, per ship
     * @param tick the publishing tick
     * @param sink the transport boundary
     * @return how many readouts were delivered this tick
     */
    public int publish(
            BridgeReadoutSources sources,
            Map<ShipKey, List<Observer>> entitled,
            TickStamp tick,
            Sink sink) {
        return publish(sources, entitled, tick, sink, observer -> false);
    }

    /**
     * Publishes one complete entitlement frame, holding back any observer already sent something
     * large this tick.
     *
     * <p>Issue #162: a Tactical seat is sent a Science report, a bridge readout and an armament
     * report, each bounded on its own, and their sum at the widest can pass ADR-0003's 16 KiB
     * per-observer tick ceiling if all three land together. The composition root publishes Science
     * first and names here every observer it just sent one to; such an observer is treated exactly
     * like one whose interval has not elapsed — entitled, retained, not considered — so its readout
     * goes out on the next tick instead, and no observer's tick carries both.
     *
     * @param sources the committed state a readout is derived from
     * @param entitled every entitled observer, per ship
     * @param tick the publishing tick
     * @param sink the transport boundary
     * @param deferred observers to hold back this tick
     * @return how many readouts were delivered this tick
     */
    public int publish(
            BridgeReadoutSources sources,
            Map<ShipKey, List<Observer>> entitled,
            TickStamp tick,
            Sink sink,
            LongPredicate deferred) {
        Objects.requireNonNull(deferred, "deferred");
        Objects.requireNonNull(sources, "sources");
        Objects.requireNonNull(entitled, "entitled");
        Objects.requireNonNull(tick, "tick");
        Objects.requireNonNull(sink, "sink");
        Set<ObserverShip> retained = new LinkedHashSet<>();
        int published = 0;
        for (Map.Entry<ShipKey, List<Observer>> entry : entitled.entrySet()) {
            ShipKey ship = Objects.requireNonNull(entry.getKey(), "ship");
            for (Observer observer : unique(entry.getValue())) {
                ObserverShip key = new ObserverShip(observer.id(), ship);
                if (deferred.test(observer.id())) {
                    // Held back for one tick, not unentitled: see publish's deferred overload. The
                    // Science channel sends to one observer at most once per publish interval, so
                    // this delays a readout by a tick and never starves one.
                    retained.add(key);
                    continue;
                }
                Considered last = considered.get(key);
                if (last != null
                        && last.scope().equals(observer)
                        && !BridgeReadoutCadence.pastInterval(last.tick(), tick.tick())) {
                    // Entitled but not due. Retained so the clear pass below does not mistake a
                    // rate-limited pair for one that lost its entitlement.
                    retained.add(key);
                    continue;
                }
                // A scope change skips the gate rather than waiting it out. An operator who moves
                // to a seat with fewer grants would otherwise keep drawing the old seat's detail
                // for up to the interval, and "the readout a console shows is the scope the server
                // says it has" is the property this channel exists to establish.
                BridgeReadoutProjection projection = projector.project(sources, ship, observer, tick);
                if (!projection.available()) {
                    continue;
                }
                retained.add(key);
                considered.put(key, new Considered(tick.tick(), observer));
                Delivered previous = delivered.get(key);
                if (previous != null && sameDisplay(previous.projection(), projection)) {
                    continue;
                }
                long version = previous == null ? 1L : Math.incrementExact(previous.version());
                if (sink.send(observer.id(), ship, projection.withStateVersion(version))) {
                    delivered.put(key, new Delivered(version, projection));
                    published++;
                }
            }
        }
        for (ObserverShip stale : new ArrayList<>(considered.keySet())) {
            if (retained.contains(stale)) {
                continue;
            }
            if (!delivered.containsKey(stale)) {
                // Considered but never landed, and now unentitled: there is nothing on a client to
                // erase, so this is a cursor to forget rather than a packet to send.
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

    /** Forget one disconnected observer so reconnect is a full current-state delivery. */
    public void disconnect(long observerId) {
        delivered.keySet().removeIf(key -> key.observerId() == observerId);
        considered.keySet().removeIf(key -> key.observerId() == observerId);
    }

    /** Pairs a client is currently holding a readout for, for bounded diagnostics and tests. */
    public int retainedPairs() {
        return delivered.size();
    }

    /**
     * Pairs holding a cadence cursor, delivered or not, for bounded diagnostics and tests.
     *
     * <p>Worth its own accessor rather than folding into {@link #retainedPairs()}: a pair the
     * transport kept refusing holds a cursor and no delivery, and the difference between "this
     * coordinator is tracking nothing" and "this coordinator is tracking something no client has"
     * is exactly what a leak looks like.
     *
     * @return the tracked pair count
     */
    public int trackedPairs() {
        return considered.size();
    }

    /**
     * One readout per observer per ship, first seat in session order wins.
     *
     * <p>Not a policy choice so much as a statement of what the station protocol already
     * guarantees: a physical console keys its session by the actor ({@code PhysicalStationHost}
     * mints {@code new SessionKey(actor.value(), 1)}), so an actor holds one open session at a
     * time and there is nothing to merge. Where a fixture opens more than one anyway, taking the
     * first is the conservative answer — it can under-disclose to a seat, never over-disclose.
     */
    private static List<Observer> unique(List<Observer> observers) {
        Objects.requireNonNull(observers, "observers");
        Map<Long, Observer> byId = new LinkedHashMap<>();
        for (Observer observer : observers) {
            Objects.requireNonNull(observer, "observer");
            byId.putIfAbsent(observer.id(), observer);
        }
        return List.copyOf(byId.values());
    }

    /**
     * Whether two readouts would look identical on a console.
     *
     * <p>Package-visible so the cadence rule can be exercised directly rather than only through a
     * frame: "did this change" is the whole bandwidth argument, and a rule only reachable through
     * a publish loop is a rule nothing tests.
     *
     * @param previous what was last delivered
     * @param next what this tick derived
     * @return true when nothing a seat displays has changed
     */
    static boolean sameDisplay(BridgeReadoutProjection previous, BridgeReadoutProjection next) {
        return sameAlerts(previous.alerts(), next.alerts())
                && sameHelm(previous.helm(), next.helm())
                && previous.engineering().equals(next.engineering())
                && previous.crew().equals(next.crew())
                && previous.omittedCrewCount() == next.omittedCrewCount()
                && sameControl(previous.control(), next.control())
                && previous.tactical().equals(next.tactical())
                && previous.science().equals(next.science())
                && previous.damageControl().equals(next.damageControl());
    }

    private static boolean sameAlerts(BridgeAlertProjection previous, BridgeAlertProjection next) {
        return previous.available() == next.available()
                && previous.shipLevel() == next.shipLevel()
                && previous.entries().equals(next.entries());
    }

    private static boolean sameHelm(HelmStationProjection previous, HelmStationProjection next) {
        return previous.present() == next.present()
                && previous.degradedActuators().equals(next.degradedActuators())
                && previous.navTarget().equals(next.navTarget())
                && previous.tow() == next.tow()
                && sameKinematics(previous.kinematics(), next.kinematics())
                && sameAuthority(previous.authority(), next.authority());
    }

    private static boolean sameKinematics(
            Optional<KinematicsProjection> previous, Optional<KinematicsProjection> next) {
        if (previous.isPresent() != next.isPresent()) {
            return false;
        }
        if (previous.isEmpty()) {
            return true;
        }
        KinematicsProjection before = previous.orElseThrow();
        KinematicsProjection after = next.orElseThrow();
        return sameLinear(before.linearVelocityMetresPerSecond(), after.linearVelocityMetresPerSecond())
                && sameAngular(
                        before.angularVelocityRadiansPerSecond(),
                        after.angularVelocityRadiansPerSecond());
    }

    private static boolean sameLinear(WorldVector previous, WorldVector next) {
        return BridgeReadoutCadence.linearQuantum(previous.x())
                        == BridgeReadoutCadence.linearQuantum(next.x())
                && BridgeReadoutCadence.linearQuantum(previous.y())
                        == BridgeReadoutCadence.linearQuantum(next.y())
                && BridgeReadoutCadence.linearQuantum(previous.z())
                        == BridgeReadoutCadence.linearQuantum(next.z());
    }

    private static boolean sameAngular(WorldVector previous, WorldVector next) {
        return BridgeReadoutCadence.angularQuantum(previous.x())
                        == BridgeReadoutCadence.angularQuantum(next.x())
                && BridgeReadoutCadence.angularQuantum(previous.y())
                        == BridgeReadoutCadence.angularQuantum(next.y())
                && BridgeReadoutCadence.angularQuantum(previous.z())
                        == BridgeReadoutCadence.angularQuantum(next.z());
    }

    private static boolean sameAuthority(
            ControlAuthorityProjection previous, ControlAuthorityProjection next) {
        return previous.present() == next.present()
                && previous.status() == next.status()
                && previous.outcome().equals(next.outcome())
                && previous.saturated() == next.saturated()
                && previous.feasibleCount() == next.feasibleCount()
                && previous.excludedCount() == next.excludedCount()
                && previous.assists().equals(next.assists())
                && previous.tokenHeld() == next.tokenHeld()
                && sameWrench(previous.residual(), next.residual());
    }

    private static boolean sameWrench(Wrench previous, Wrench next) {
        return BridgeReadoutCadence.wrenchQuantum(previous.forceNewtons().x())
                        == BridgeReadoutCadence.wrenchQuantum(next.forceNewtons().x())
                && BridgeReadoutCadence.wrenchQuantum(previous.forceNewtons().y())
                        == BridgeReadoutCadence.wrenchQuantum(next.forceNewtons().y())
                && BridgeReadoutCadence.wrenchQuantum(previous.forceNewtons().z())
                        == BridgeReadoutCadence.wrenchQuantum(next.forceNewtons().z())
                && BridgeReadoutCadence.wrenchQuantum(previous.torqueNewtonMetres().x())
                        == BridgeReadoutCadence.wrenchQuantum(next.torqueNewtonMetres().x())
                && BridgeReadoutCadence.wrenchQuantum(previous.torqueNewtonMetres().y())
                        == BridgeReadoutCadence.wrenchQuantum(next.torqueNewtonMetres().y())
                && BridgeReadoutCadence.wrenchQuantum(previous.torqueNewtonMetres().z())
                        == BridgeReadoutCadence.wrenchQuantum(next.torqueNewtonMetres().z());
    }

    private static boolean sameControl(
            ControlLeaseProjection previous, ControlLeaseProjection next) {
        return previous.present() == next.present()
                && previous.role().equals(next.role())
                && previous.sharing().equals(next.sharing())
                && previous.held() == next.held()
                && previous.holderName().equals(next.holderName())
                && previous.remainingTicks().map(BridgeReadoutCadence::leaseQuantum)
                        .equals(next.remainingTicks().map(BridgeReadoutCadence::leaseQuantum));
    }

    /**
     * One authenticated online observer and the role scope derived for this ship.
     *
     * @param id the observer's actor id, positive
     * @param station the station this observer is seated at, whose control state they are shown
     * @param relation the observer's relationship to the ship
     * @param flightPermitted whether the seated role is granted the FLIGHT domain
     * @param powerPermitted whether the seated role is granted the POWER domain
     * @param damageControlPermitted whether the seated role is granted the DAMAGE_CONTROL domain
     * @param shieldsPermitted whether the seated role is granted the SHIELDS domain
     * @param weaponsPermitted whether the seated role is granted the WEAPONS domain
     * @param sensorsPermitted whether the seated role is granted the SENSORS domain
     * @param commandPermitted whether the seated role is granted the COMMAND domain, which is what
     *     entitles a seat to the whole-ship systems display (ADR-0061)
     * @param tractorPermitted whether the seated role is granted the TRACTOR domain (ADR-0119), which entitles
     *     a seat to its ship's tractor rows, and to nothing else of the Tactical readiness report
     * @param transporterPermitted whether the seated role is granted the TRANSPORTER domain, which entitles a seat to
     *     its own ship's systems display for the transporter hologram's damage and system markers (ADR-0152
     *     Amendment 18, plan section 6.5)
     */
    public record Observer(
            long id,
            StationId station,
            ObserverRelation relation,
            boolean flightPermitted,
            boolean powerPermitted,
            boolean damageControlPermitted,
            boolean shieldsPermitted,
            boolean weaponsPermitted,
            boolean sensorsPermitted,
            boolean commandPermitted,
            boolean tractorPermitted,
            boolean transporterPermitted) {

        /**
         * A scope from before the TRANSPORTER grant was read: a seat that is not a transporter's.
         *
         * @param id the observer's actor id, positive
         * @param station the station this observer is seated at
         * @param relation the observer's relationship to the ship
         * @param flightPermitted FLIGHT
         * @param powerPermitted POWER
         * @param damageControlPermitted DAMAGE_CONTROL
         * @param shieldsPermitted SHIELDS
         * @param weaponsPermitted WEAPONS
         * @param sensorsPermitted SENSORS
         * @param commandPermitted COMMAND
         * @param tractorPermitted TRACTOR
         */
        public Observer(long id, StationId station, ObserverRelation relation, boolean flightPermitted,
                boolean powerPermitted, boolean damageControlPermitted, boolean shieldsPermitted,
                boolean weaponsPermitted, boolean sensorsPermitted, boolean commandPermitted,
                boolean tractorPermitted) {
            this(id, station, relation, flightPermitted, powerPermitted, damageControlPermitted, shieldsPermitted,
                    weaponsPermitted, sensorsPermitted, commandPermitted, tractorPermitted, false);
        }

        /**
         * A scope from before the TRACTOR domain (ADR-0119): a seat that held WEAPONS worked the beams.
         *
         * @param id the observer's actor id, positive
         * @param station the station this observer is seated at
         * @param relation the observer's relationship to the ship
         * @param flightPermitted FLIGHT
         * @param powerPermitted POWER
         * @param damageControlPermitted DAMAGE_CONTROL
         * @param shieldsPermitted SHIELDS
         * @param weaponsPermitted WEAPONS, and so TRACTOR
         * @param sensorsPermitted SENSORS
         * @param commandPermitted COMMAND
         */
        public Observer(long id, StationId station, ObserverRelation relation, boolean flightPermitted,
                boolean powerPermitted, boolean damageControlPermitted, boolean shieldsPermitted,
                boolean weaponsPermitted, boolean sensorsPermitted, boolean commandPermitted) {
            this(id, station, relation, flightPermitted, powerPermitted, damageControlPermitted, shieldsPermitted,
                    weaponsPermitted, sensorsPermitted, commandPermitted, weaponsPermitted, false);
        }

        public Observer {
            Objects.requireNonNull(station, "station");
            Objects.requireNonNull(relation, "relation");
            if (id <= 0L) {
                throw new IllegalArgumentException("observer id must be positive");
            }
        }
    }

    /** Transport boundary; false means the channel could not queue this delivery. */
    public interface Sink {

        boolean send(long observerId, ShipKey ship, BridgeReadoutProjection projection);

        boolean clear(long observerId, ShipKey ship);
    }

    private record ObserverShip(long observerId, ShipKey ship) {
    }

    /**
     * The last tick a pair was projected on, and the scope it was projected under.
     *
     * @param tick the tick the interval gate measures from
     * @param scope the observer's seat and grants, so a seat change is not rate-limited
     */
    private record Considered(long tick, Observer scope) {
    }

    /** What a pair's client holds: the transport version and the readout it carries. */
    private record Delivered(long version, BridgeReadoutProjection projection) {
    }
}
