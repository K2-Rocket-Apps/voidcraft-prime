package dev.voidcraft.bootstrap.weapon;

import dev.voidcraft.adapter.fabric.bridge.TacticalFireFeedback;
import dev.voidcraft.adapter.fabric.tactical.FireResultSend;
import dev.voidcraft.bootstrap.engine.EngineShipIds;
import dev.voidcraft.contract.tactical.FireResultProjection;
import dev.voidcraft.domain.firecontrol.FireResultLedger;
import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.firecontrol.FireMount;
import dev.voidcraft.model.firecontrol.FireRefusal;
import dev.voidcraft.model.firecontrol.FireResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.SessionState;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.replication.tactical.FireResultCoordinator;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Composition-root bridge from the server's {@link FireResultLedger} to the real Fabric fire-result
 * channel (ADR-0067), and the console's way into the ledger.
 *
 * <p>Nothing here is a rule: what each result says is the ledger's, and who is owed it and when is
 * {@link FireResultCoordinator}'s. What this class owns is what needs a server: which actor ids are
 * online, and which Valkyrien Skies id a client holds for a ship.
 *
 * <p>Every result a seat is sent is also logged — at {@code DEBUG}, or {@code INFO} with
 * {@code -Dvoidcraft.bridgeDiagnostics=true} — with the server's own ship keys beside it, because
 * the result a player sees deliberately names no server identity, and "why did my shot do nothing"
 * is exactly the question a developer needs those for.
 */
public final class FireResultReplicationHook implements TacticalFireFeedback {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/fire-result");
    private static final String VERBOSE_PROPERTY = "voidcraft.bridgeDiagnostics";

    private final MinecraftServer server;
    private final EngineShipIds ships;
    private final StationProtocol stations;
    private final FireResultLedger ledger;
    private final FireResultCoordinator coordinator = new FireResultCoordinator();
    private final Map<ShipKey, Long> engineIds = new LinkedHashMap<>();
    private Map<Long, ServerPlayer> online = Map.of();
    private dev.voidcraft.bootstrap.computer.SeatProjections lumen;
    private java.util.function.Predicate<SessionKey> lumenSeat = session -> false;
    private DeliveryObserver delivered = DeliveryObserver.NONE;
    private final Set<Long> lumenObservers = new HashSet<>();

    /**
     * @param server the live server, used only to resolve an actor to an online player
     * @param ships the live ship adapter, used only for the engine id a client holds
     * @param stations the authoritative station sessions
     * @param ledger the server's fire results
     */
    public FireResultReplicationHook(
            MinecraftServer server, EngineShipIds ships, StationProtocol stations, FireResultLedger ledger) {
        this.server = Objects.requireNonNull(server, "server");
        this.ships = Objects.requireNonNull(ships, "ships");
        this.stations = Objects.requireNonNull(stations, "stations");
        this.ledger = Objects.requireNonNull(ledger, "ledger");
    }

    /** @return the ledger this hook publishes */
    public FireResultLedger ledger() {
        return ledger;
    }

    @Override
    public void pressRefused(SessionKey session, ShipKey ship, FireMount mount, FireRefusal refusal, TickStamp tick) {
        ledger.pressRefused(session, ship, mount, refusal, tick);
    }

    @Override
    public void submitRejected(
            SessionKey session, long sequence, ShipKey ship, FireMount mount, StationFaultCode code, TickStamp tick) {
        ledger.submitRejected(session, sequence, ship, mount, code, tick);
    }

    @Override
    public void bankFireRejected(SessionKey session, long sequence, ShipKey ship,
            dev.voidcraft.model.firecontrol.BankSelector selector, StationFaultCode code, TickStamp tick) {
        ledger.bankFireRejected(session, sequence, ship, selector, code, tick);
    }

    /**
     * Delivers every changed seat's results, after the commit.
     *
     * @param activeShips every ship this tick simulated
     * @return how many deliveries were queued
     */
    public int publish(Iterable<ShipHandle> activeShips) {
        Objects.requireNonNull(activeShips, "activeShips");
        Map<Long, ServerPlayer> players = new LinkedHashMap<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            players.put(ActorKeys.fromUuid(player.getUUID()).value(), player);
        }
        online = Map.copyOf(players);
        Map<ShipKey, List<FireResultCoordinator.Seat>> frame = new LinkedHashMap<>();
        Set<SessionKey> open = new HashSet<>();
        Set<ShipKey> active = new HashSet<>();
        lumenObservers.clear();
        for (ShipHandle handle : activeShips) {
            ShipKey ship = handle.ship();
            active.add(ship);
            ships.engineIdFor(ship).ifPresent(id -> engineIds.put(ship, id));
            List<FireResultCoordinator.Seat> seats = new ArrayList<>(FireResultCoordinator.seatsOf(stations, ship,
                    players::containsKey));
            for (StationSession session : stations.sessionsOf(ship)) {
                if (session.state() == SessionState.OPEN) {
                    open.add(session.key());
                    if (lumen != null && lumenSeat.test(session.key())) {
                        // ADR-0141 D5: the ship computer's own seat is answered too, to her computer's tap only.
                        seats.add(new FireResultCoordinator.Seat(session.actor().value(), session.key()));
                        lumenObservers.add(session.actor().value());
                    }
                }
            }
            frame.put(ship, List.copyOf(seats));
        }
        ledger.retainOnly(open);
        int published = coordinator.publish(frame, ledger::resultsOf, ledger::salvoOf,
                ledger::bankImpactOf, new Sink());
        engineIds.keySet().removeIf(ship -> !active.contains(ship));
        return published;
    }

    /**
     * Connection teardown: the next connect is a full current-state delivery.
     *
     * @param actor the departing actor
     */
    public void disconnect(ActorKey actor) {
        coordinator.disconnect(Objects.requireNonNull(actor, "actor").value());
    }

    private static void log(String message, Object... arguments) {
        if (Boolean.getBoolean(VERBOSE_PROPERTY)) {
            LOGGER.info(message, arguments);
        } else {
            LOGGER.debug(message, arguments);
        }
    }

    /**
     * Hands every projection this hook delivers to the ship computer's tap too (ADR-0136 D5).
     *
     * @param tap the computer's per-seat record
     */
    public void useLumen(dev.voidcraft.bootstrap.computer.SeatProjections tap) {
        this.lumen = java.util.Objects.requireNonNull(tap, "tap");
    }

    /**
     * Answers each ship computer's own seat too (ADR-0141 D5): what its presses came to goes to the computer's tap.
     *
     * @param seats true for a ship computer's seat
     */
    public void useLumenSeats(java.util.function.Predicate<SessionKey> seats) {
        this.lumenSeat = java.util.Objects.requireNonNull(seats, "seats");
    }

    /** Watches every result a player's seat is sent, after it is queued (ADR-0159: the Bug Recorder). */
    @FunctionalInterface
    public interface DeliveryObserver {

        /** Observes nothing. */
        DeliveryObserver NONE = (player, ship, kind, result) -> {
        };

        /**
         * One delivered result.
         *
         * @param player whose seat was sent it
         * @param ship the firing ship
         * @param kind {@code fire} or {@code salvo}
         * @param result the result's own words
         */
        void delivered(ServerPlayer player, ShipKey ship, String kind, String result);
    }

    /** Installs the delivery observer; {@link DeliveryObserver#NONE} removes it. */
    public void useDeliveryObserver(DeliveryObserver observer) {
        this.delivered = java.util.Objects.requireNonNull(observer, "observer");
    }

    private final class Sink implements FireResultCoordinator.Sink {

        @Override
        public boolean send(long observerId, ShipKey ship, FireResultProjection projection) {
            if (lumen != null && lumenObservers.contains(observerId) && !online.containsKey(observerId)) {
                lumen.fireResults(observerId, ship, projection);
                return true;
            }
            ServerPlayer player = online.get(observerId);
            Long engineId = engineIds.get(ship);
            boolean queued = player != null && engineId != null && FireResultSend.results(player, engineId, projection);
            if (queued) {
                if (lumen != null) {
                    lumen.fireResults(observerId, ship, projection);
                }
                FireResult latest = projection.latest().orElse(null);
                if (latest != null) {
                    log("fire result for {} on ship {}: {}", player.getGameProfile().getName(), ship.value(), latest);
                    delivered.delivered(player, ship, "fire", String.valueOf(latest));
                }
                projection.salvo().ifPresent(salvo -> {
                    log("bank fire result for {} on ship {}: {}", player.getGameProfile().getName(), ship.value(),
                            salvo);
                    delivered.delivered(player, ship, "salvo", String.valueOf(salvo));
                });
            }
            return queued;
        }

        @Override
        public boolean clear(long observerId, ShipKey ship) {
            ServerPlayer player = online.get(observerId);
            Long engineId = engineIds.get(ship);
            if (lumen != null) {
                lumen.clear(observerId, dev.voidcraft.bootstrap.computer.SeatProjections.Kind.FIRE_RESULTS);
                if (lumenObservers.contains(observerId) && player == null) {
                    return true;
                }
            }
            return player != null && engineId != null && FireResultSend.clear(player, engineId);
        }
    }
}
