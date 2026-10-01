package dev.voidcraft.domain.sensor;

import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.SharePolicy;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.station.SessionState;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Keeps the set of knowledge observers equal to the set of crew actually sitting at stations.
 *
 * <p>ADR-0031 defines an observer as an actor, on a ship, in a role — which is exactly what an open
 * station session is. This reconciles the two each tick rather than subscribing to session events,
 * and the choice is deliberate: a missed event leaves a phantom observer accumulating another
 * crew's intelligence forever, whereas a reconciliation that runs every tick is self-correcting by
 * construction. The cost is bounded by the number of open sessions, which the station policy
 * already caps.
 *
 * <p>An observer's identity is its session's, so knowledge belongs to the seat rather than to the
 * player. Standing up ends the session and retires the observer; sitting down at another console
 * opens a new session and starts a new, empty contact set. That is ADR-0031 Decision D13's
 * reseat rule falling out of the identity rather than being enforced on top of it — there is no
 * route by which a Science officer's analysis follows them to the Helm chair, because the thing
 * that held it no longer exists.
 *
 * <p>A server seat ({@link dev.voidcraft.model.station.StationAccessMode#SERVER}) is an observer like any
 * other: the automation or scripted crew sitting in it decides from what its own sensors told it. It has no
 * body and so no screen, and {@link #serverSeat} says so, so that nothing it knows is delivered to a player
 * who happens to share its actor. ENGAGE ALL acts in the name of the crew member who ordered it, and its
 * seats' reports reaching that player's console alongside their own made every line on it flicker
 * between the two pictures.
 *
 * <p>Retiring an observer clears every store keyed by it, not just the ledger. A subsystem mapping
 * or a standing designation that outlived its observer would be a server-side store a player can
 * grow without bound by repeatedly sitting down and standing up.
 */
public final class SensorObserverSync {

    private final KnowledgeLedger ledger;
    private final StationProtocol protocol;
    private final ShipDirectory directory;
    private final SharePolicy share;
    private final List<ObserverRetiredHook> retirementHooks = new ArrayList<>();
    private final Map<ObserverId, SeatFingerprint> seated = new LinkedHashMap<>();

    /**
     * @param ledger the authoritative knowledge ledger
     * @param protocol the station protocol that owns sessions
     * @param directory which ships are currently addressable
     * @param share how far a new observer's acquisitions may travel
     */
    public SensorObserverSync(
            KnowledgeLedger ledger,
            StationProtocol protocol,
            ShipDirectory directory,
            SharePolicy share) {
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.protocol = Objects.requireNonNull(protocol, "protocol");
        this.directory = Objects.requireNonNull(directory, "directory");
        this.share = Objects.requireNonNull(share, "share");
    }

    /**
     * Adds something to clear when an observer retires.
     *
     * @param hook the store to clear
     */
    public void addRetirementHook(ObserverRetiredHook hook) {
        retirementHooks.add(Objects.requireNonNull(hook, "hook"));
    }

    /**
     * Brings the observer set into line with the seated crew.
     *
     * @param now the current tick
     * @return how many observers were registered or retired
     */
    public int sync(TickStamp now) {
        Objects.requireNonNull(now, "now");
        Map<ObserverId, SeatFingerprint> open = openSeats();
        int changed = 0;
        for (Map.Entry<ObserverId, SeatFingerprint> entry : open.entrySet()) {
            SeatFingerprint held = seated.get(entry.getKey());
            if (entry.getValue().equals(held)) {
                continue;
            }
            if (held != null) {
                retire(entry.getKey());
            }
            ledger.register(entry.getValue().toContext(
                    entry.getKey(), protocol.permissions(), share));
            seated.put(entry.getKey(), entry.getValue());
            changed++;
        }
        for (ObserverId observer : new LinkedHashSet<>(seated.keySet())) {
            if (!open.containsKey(observer)) {
                retire(observer);
                changed++;
            }
        }
        return changed;
    }

    /**
     * Whether an observer is a server seat: held by the server itself, with no body standing anywhere and
     * no screen to show its picture on.
     *
     * @param observer the observer
     * @return true for a seated observer whose session's access is {@code SERVER}
     */
    public boolean serverSeat(ObserverId observer) {
        SeatFingerprint seat = seated.get(Objects.requireNonNull(observer, "observer"));
        return seat != null && seat.access() == dev.voidcraft.model.station.StationAccessMode.SERVER;
    }

    /** @return how many observers this sync currently believes are seated */
    public int size() {
        return seated.size();
    }

    private void retire(ObserverId observer) {
        ledger.unregister(observer);
        seated.remove(observer);
        for (ObserverRetiredHook hook : retirementHooks) {
            hook.retired(observer);
        }
    }

    private Map<ObserverId, SeatFingerprint> openSeats() {
        Map<ObserverId, SeatFingerprint> open = new LinkedHashMap<>();
        Set<ShipHandle> ships = directory.activeShips();
        for (ShipHandle handle : ships) {
            for (StationSession session : protocol.sessionsOf(handle.ship())) {
                if (session.state() != SessionState.OPEN) {
                    continue;
                }
                open.put(new ObserverId(session.key().session()), SeatFingerprint.of(session));
            }
        }
        return open;
    }

    /**
     * The part of a session that decides what an observer may know.
     *
     * <p>Compared rather than assumed stable: if a session ever changed ship or role in place, that
     * is a permission change or a transfer, and both must empty the contact set rather than quietly
     * re-labelling it.
     */
    private record SeatFingerprint(
            dev.voidcraft.model.actor.ActorKey actor,
            dev.voidcraft.model.ship.ShipKey ship,
            dev.voidcraft.model.station.StationRole role,
            dev.voidcraft.model.station.StationAccessMode access) {

        static SeatFingerprint of(StationSession session) {
            return new SeatFingerprint(session.actor(), session.ship(), session.role(), session.access());
        }

        /**
         * The alliance is zero because Voidcraft has no faction or alliance system yet, and
         * ADR-0031 Decision D8 makes zero mean "no alliance" that never matches — including
         * itself. So until factions arrive, alliance sharing is inert rather than accidentally
         * universal, which is the safe direction for a confidentiality boundary.
         */
        ObserverContext toContext(
                ObserverId id,
                dev.voidcraft.model.station.StationPermissions permissions,
                SharePolicy share) {
            return ObserverContext.seated(id, actor, ship, role, 0L, permissions, share);
        }
    }
}
