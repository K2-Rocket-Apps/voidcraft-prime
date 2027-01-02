package dev.voidcraft.bootstrap.bridge;

import dev.voidcraft.adapter.fabric.bridge.BridgeReadoutSend;
import dev.voidcraft.adapter.fabric.systems.ShipSystemsSend;
import dev.voidcraft.adapter.fabric.tactical.TacticalReadinessSend;
import dev.voidcraft.bootstrap.engine.EngineShipIds;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.bridge.TowState;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.domain.atmosphere.DecompressionSystem;
import dev.voidcraft.domain.bridge.BridgeAlertSystem;
import dev.voidcraft.domain.condition.ShipConditionSystem;
import dev.voidcraft.domain.firecontrol.SeatAim;
import dev.voidcraft.domain.firecontrol.SeatContacts;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.hazard.HazardSystem;
import dev.voidcraft.domain.helm.HelmSystem;
import dev.voidcraft.domain.navigation.NavigableContacts;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.domain.repair.RepairSystem;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.domain.station.StationRegistry;
import dev.voidcraft.domain.tractor.TractorSystem;
import dev.voidcraft.domain.tractor.TractorViews;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.SessionState;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.tractor.TractorAutoLevel;
import dev.voidcraft.model.tractor.TractorEmitterSample;
import dev.voidcraft.model.tractor.TractorOrderRefusal;
import dev.voidcraft.replication.bridge.BridgeReadoutCoordinator;
import dev.voidcraft.replication.bridge.BridgeReadoutEntitlements;
import dev.voidcraft.replication.bridge.BridgeReadoutSources;
import dev.voidcraft.replication.systems.ShipSystemsCoordinator;
import dev.voidcraft.replication.systems.ShipSystemsSources;
import dev.voidcraft.replication.tactical.TacticalReadinessCoordinator;
import dev.voidcraft.replication.tactical.TractorReadinessRows;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Composition-root bridge from seated station entitlements to the real Fabric bridge-readout
 * channel.
 *
 * <p>Issue #110's finding was that {@code BridgeAlertProjector} had no production caller anywhere
 * in the repository, and that the two station projectors and the crew-roster projector were in the
 * same position: four role-scoping rules that looked implemented and never ran. This is the caller.
 * It mirrors {@code DecompressionReplicationHook}'s shape — build the complete entitlement frame
 * from authoritative station sessions, hand it to a change-only coordinator, and let the
 * coordinator decide what actually goes on a wire — because that shape is what ADR-0002 leaves the
 * composition root: it may see both the domain systems that hold the state and the transport that
 * needs it encoded, and it may decide neither.
 *
 * <p>Nothing here is a rule. The entitlement rule is {@link BridgeReadoutEntitlements}, the role
 * scoping is the four projectors', and the bandwidth discipline is the coordinator's; all three
 * are unit-testable without a running server, which is the reason none of them lives in this class.
 * What this class owns is the two things that genuinely need a server: which actor ids are online,
 * and which Valkyrien Skies id a client holds for a ship.
 *
 * <p>Issue #162 publishes the tactical readiness channel from the same frame. A weapons-permitted
 * seat's armament report and its bridge readout are owed to exactly the same seated, online crew,
 * keyed by the same engine id and cleared on the same entitlement change; building that frame twice
 * would let the two channels disagree about who is seated, which is the one thing a Tactical console
 * reading both must never see. The report's own rule is {@link TacticalReadinessCoordinator}'s and
 * its projector's, unit-tested there.
 *
 * <p>ADR-0071 tells each Tactical seat which of its mounts bear on <em>its own</em> target: the
 * target is {@link SeatAim}'s answer for that seat's session — the designation it stored, solved from
 * its own knowledge — the same answer a bank fire from that seat is planned against.
 *
 * <p>ADR-0061 publishes the Captain's whole-ship systems display from the same frame, for the same
 * reason: it is owed to the seated, online crew whose role holds {@code COMMAND}, keyed by the same
 * engine id and cleared on the same entitlement change. Its rule is {@link ShipSystemsCoordinator}'s
 * and its projector's.
 */
public final class BridgeReadoutReplicationHook {

    private final MinecraftServer server;
    private final EngineShipIds ships;
    private final StationProtocol stations;
    private final BridgeReadoutSources sources;
    private final BridgeReadoutCoordinator coordinator = new BridgeReadoutCoordinator();
    private final TacticalReadinessCoordinator readiness = new TacticalReadinessCoordinator();
    private final ShipSystemsCoordinator systems = new ShipSystemsCoordinator();
    private final ShipSystemsSources systemsSources;
    private final ComponentRegistry components;
    private final PowerAllocationSystem allocation;
    private final SeatAim seatAim;
    private TractorSystem tractors;
    private SeatContacts seatContacts = SeatContacts.NONE;
    private TractorSeatRows.AimChoice tractorAim = TractorSeatRows.AimChoice.BORESIGHT;
    private final Map<ShipKey, Long> engineIds = new LinkedHashMap<>();
    private final Map<ShipKey, ShipHandle> handles = new LinkedHashMap<>();
    private Map<Long, ServerPlayer> online = Map.of();
    private dev.voidcraft.bootstrap.computer.SeatProjections lumen;
    private java.util.function.Predicate<dev.voidcraft.model.station.StationSession> lumenSeat = session -> false;
    private java.util.function.BiFunction<dev.voidcraft.model.station.SessionKey, ShipKey,
            java.util.Set<dev.voidcraft.model.station.CommandDomain>> lumenClaims =
                    (session, ship) -> java.util.Set.of();
    private java.util.function.LongPredicate lumenObserver = observer -> false;

    /**
     * @param server the live server, used only to resolve an actor to an online player
     * @param ships the live ship adapter, used only for the engine id a client holds
     * @param stations the authoritative station session and lease state
     * @param alerts the alert derivation system
     * @param helm the authoritative Helm session
     * @param components the component registry
     * @param reactors the authoritative reactor/thermal system
     * @param registry the physical station index
     * @param shields the authoritative shield system
     * @param hazards the authoritative hazard system
     * @param repairs the authoritative repair system
     * @param shieldPower the authoritative shield power system
     * @param allocation the authoritative power allocation
     * @param systemsSources the Captain's systems display sources
     * @param decompression the decompression system
     * @param breaches each hull's durable breach cells
     * @param condition the one ship condition system
     * @param navigation each Helm seat's navigation target (Issue #283)
     * @param seatAim each seat's own designated target, solved on the server
     */
    public BridgeReadoutReplicationHook(
            MinecraftServer server,
            EngineShipIds ships,
            StationProtocol stations,
            BridgeAlertSystem alerts,
            HelmSystem helm,
            ComponentRegistry components,
            ReactorThermalSystem reactors,
            StationRegistry registry,
            ShieldSystem shields,
            HazardSystem hazards,
            RepairSystem repairs,
            ShieldPowerSystem shieldPower,
            PowerAllocationSystem allocation,
            ShipSystemsSources systemsSources,
            Optional<DecompressionSystem> decompression,
            ShipConditionSystem.BreachCells breaches,
            Optional<ShipConditionSystem> condition,
            Optional<NavigableContacts> navigation,
            SeatAim seatAim) {
        this.server = Objects.requireNonNull(server, "server");
        this.seatAim = Objects.requireNonNull(seatAim, "seatAim");
        this.ships = Objects.requireNonNull(ships, "ships");
        this.stations = Objects.requireNonNull(stations, "stations");
        this.sources = new BridgeReadoutSources(
                alerts, helm, components, reactors, stations, registry, this::nameOf,
                shields, hazards, repairs, Objects.requireNonNull(shieldPower, "shieldPower")::last,
                decompression, breaches, condition, navigation, this::towOf, this::impactOf,
                this::warningOf, this::dampersOf);
        this.components = Objects.requireNonNull(components, "components");
        this.allocation = Objects.requireNonNull(allocation, "allocation");
        this.systemsSources = Objects.requireNonNull(systemsSources, "systemsSources");
    }

    /**
     * Builds the complete current role frame and delivers change-only readouts after the commit.
     *
     * @param activeShips every ship this tick simulated
     * @param tick the publishing tick
     * @return how many readouts, readiness reports and systems displays were delivered
     */
    public int publish(Iterable<ShipHandle> activeShips, TickStamp tick) {
        return publish(activeShips, tick, Set.of());
    }

    /**
     * Builds the complete current role frame and delivers change-only readouts after the commit,
     * holding back for one tick every observer the Science channel has just sent a report to, so no
     * observer's tick carries both (Issue #162's per-tick ceiling measurement).
     *
     * @param activeShips every ship this tick simulated
     * @param tick the publishing tick
     * @param sentScience the actor ids that were sent a Science report this tick
     * @return how many readouts, readiness reports and systems displays were delivered
     */
    public int publish(Iterable<ShipHandle> activeShips, TickStamp tick, Set<Long> sentScience) {
        Objects.requireNonNull(sentScience, "sentScience");
        Objects.requireNonNull(activeShips, "activeShips");
        Objects.requireNonNull(tick, "tick");
        Map<Long, ServerPlayer> players = new LinkedHashMap<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            players.put(ActorKeys.fromUuid(player.getUUID()).value(), player);
        }
        online = Map.copyOf(players);
        Map<ShipKey, List<BridgeReadoutCoordinator.Observer>> frame = new LinkedHashMap<>();
        Set<ShipKey> active = new LinkedHashSet<>();
        for (ShipHandle handle : activeShips) {
            ShipKey ship = handle.ship();
            active.add(ship);
            ships.engineIdFor(ship).ifPresent(id -> engineIds.put(ship, id));
            handles.put(ship, handle);
            frame.put(ship, BridgeReadoutEntitlements.observersOf(
                    stations, ship, players::containsKey, lumenSeat, lumenClaims));
        }
        Set<Long> sentReadout = new HashSet<>();
        int published = coordinator.publish(sources, frame, tick, new FabricSink(sentReadout), sentScience::contains);
        // The tractor rows read each ship's emitters and open seats once for this whole publish.
        TractorSeatRows tractorRows = tractors == null ? null
                : new TractorSeatRows(tractors::emittersOf, stations::sessionsOf, seatContacts, tractorAim,
                        cyclesOf(tractors, handles, tick));
        published += readiness.publish(components, allocation::last, frame, tick, new ReadinessSink(),
                sentScience::contains, (ship, observer) -> targetOf(ship, observer, tick),
                (ship, observer) -> tractorRows == null
                        ? TractorReadinessRows.NONE
                        : tractorRows.rowsOf(ship, observer));
        // The systems display is the largest of the three, so it also waits out any tick its seat was
        // just sent a readout on: it never shares a tick with a Science report or a readout.
        published += systems.publish(systemsSources, frame, tick, new SystemsSink(),
                observer -> sentScience.contains(observer) || sentReadout.contains(observer));
        engineIds.keySet().removeIf(ship -> !active.contains(ship));
        handles.keySet().removeIf(ship -> !active.contains(ship));
        return published;
    }

    /**
     * Hands every readout, readiness report and systems display this hook delivers to the ship computer's tap too
     * (ADR-0136 D5), so Lumen answers from exactly what each seat was told.
     *
     * @param tap the computer's per-seat record
     */
    public void useLumen(dev.voidcraft.bootstrap.computer.SeatProjections tap) {
        this.lumen = Objects.requireNonNull(tap, "tap");
    }

    /**
     * Builds readouts for each ship computer's own seat too (ADR-0141 D5): no screen is sent them, and what they would
     * show goes to the computer's tap, which is what her computer reads.
     *
     * @param seats true for a ship computer's seat
     * @param claims the domains a session holds on a ship by console claim
     * @param observers true for a ship computer's observer id (its actor's)
     */
    public void useLumenSeats(java.util.function.Predicate<dev.voidcraft.model.station.StationSession> seats,
            java.util.function.BiFunction<dev.voidcraft.model.station.SessionKey, ShipKey,
                    java.util.Set<dev.voidcraft.model.station.CommandDomain>> claims,
            java.util.function.LongPredicate observers) {
        this.lumenSeat = Objects.requireNonNull(seats, "seats");
        this.lumenClaims = Objects.requireNonNull(claims, "claims");
        this.lumenObserver = Objects.requireNonNull(observers, "observers");
    }

    /** A ship computer's seat: there is no player to send to, and the tap is the whole delivery. */
    private boolean computerSeat(long observerId) {
        return lumen != null && !online.containsKey(observerId) && lumenObserver.test(observerId);
    }

    /**
     * Gives the Tactical readiness report its tractor rows (Issue #276, tractor T4): the emitters come from
     * the tractor system, and a held hull is named only by the seat's own contact token.
     *
     * @param tractors the authoritative tractor system
     * @param contacts each seat's own contact identity for a ship
     * @param designated the ship a seat's designation names, the one question a tractor key's press asks
     *     to choose its aim: the rows carry the same answer, so the page says what the press will do
     */
    public void useTractors(TractorSystem tractors, SeatContacts contacts, DesignatedShip designated) {
        this.tractors = Objects.requireNonNull(tractors, "tractors");
        this.seatContacts = Objects.requireNonNull(contacts, "contacts");
        Objects.requireNonNull(designated, "designated");
        this.tractorAim = (session, ship, role) -> designated.of(session, ship, role).isPresent();
    }

    /** The ship behind a seat's designation, as {@code BridgeStatusSource#designatedTarget} answers it. */
    @FunctionalInterface
    public interface DesignatedShip {

        /**
         * @param session the seat
         * @param ship the seat's ship
         * @param role the seat's role
         * @return the designated ship, empty when the seat has none it can still see
         */
        Optional<ShipKey> of(dev.voidcraft.model.station.SessionKey session, ShipKey ship,
                dev.voidcraft.model.station.StationRole role);
    }

    private volatile java.util.function.Function<ShipKey,
            Optional<dev.voidcraft.contract.bridge.HelmImpactProjection>> impacts = ship -> Optional.empty();

    /**
     * Gives each Helm its hull's last collision (Issue #685, E3): the source answers only while it is recent.
     *
     * @param source each hull's last collision, empty when none is recent
     */
    public void useImpacts(java.util.function.Function<ShipKey,
            Optional<dev.voidcraft.contract.bridge.HelmImpactProjection>> source) {
        this.impacts = Objects.requireNonNull(source, "source");
    }

    private Optional<dev.voidcraft.contract.bridge.HelmImpactProjection> impactOf(ShipKey ship) {
        return impacts.apply(ship);
    }

    private volatile java.util.function.Function<ShipKey,
            Optional<dev.voidcraft.contract.bridge.HelmWarningProjection>> warnings = ship -> Optional.empty();

    /**
     * Gives each Helm its collision warning (Issue #685, E3), computed only for ships whose Helm is being answered.
     *
     * @param source each hull's warning, empty when none is computed
     */
    public void useWarnings(java.util.function.Function<ShipKey,
            Optional<dev.voidcraft.contract.bridge.HelmWarningProjection>> source) {
        this.warnings = Objects.requireNonNull(source, "source");
    }

    private Optional<dev.voidcraft.contract.bridge.HelmWarningProjection> warningOf(ShipKey ship) {
        return warnings.apply(ship);
    }

    private volatile java.util.function.Function<ShipKey,
            List<dev.voidcraft.contract.bridge.DamperRowProjection>> dampers = ship -> List.of();

    /**
     * Gives Engineering each hull's inertial dampers (Issue #682, D6).
     *
     * @param source each hull's damper rows, empty where she has none
     */
    public void useDampers(java.util.function.Function<ShipKey,
            List<dev.voidcraft.contract.bridge.DamperRowProjection>> source) {
        this.dampers = Objects.requireNonNull(source, "source");
    }

    private List<dev.voidcraft.contract.bridge.DamperRowProjection> dampersOf(ShipKey ship) {
        return dampers.apply(ship);
    }

    /**
     * Whether a hull is towing or held, for its Helm's tow row (Issue #276): a live link from one of its
     * own emitters, or one holding it. Neither read names the other hull.
     */
    private TowState towOf(ShipKey ship) {
        if (tractors == null) {
            return TowState.NONE;
        }
        return TowState.of(tractors.towing(ship), tractors.heldStrain(ship).isPresent());
    }

    /**
     * One seat's own target: the open session this observer holds at this station on this ship, and
     * {@link SeatAim}'s answer for it. Called only for a pair the readiness interval gate admitted.
     */
    private static TractorSeatRows.ShipCycles cyclesOf(TractorSystem tractors, Map<ShipKey, ShipHandle> handles,
            TickStamp tick) {
        return new TractorSeatRows.ShipCycles() {
            @Override
            public List<TractorEmitterSample> samplesOf(ShipKey ship) {
                return tractors.emitterSamples(ship, tick);
            }

            @Override
            public TractorAutoLevel levelOf(ShipKey ship) {
                return tractors.autoLevelOf(ship);
            }

            @Override
            public List<TractorViews.Catch> catchesOf(ShipKey ship) {
                return tractors.catchesOf(ship);
            }

            @Override
            public List<TractorViews.Group> groupsOf(ShipKey ship) {
                return tractors.groupsOf(ship, tick);
            }

            @Override
            public Optional<TractorOrderRefusal> refusalOf(ShipKey ship, SessionKey seat) {
                ShipHandle handle = handles.get(ship);
                return handle == null ? Optional.empty()
                        : tractors.orderRefusalOf(new ObserverId(seat.session()), handle, tick);
            }
        };
    }

    private Optional<ModelPoint> targetOf(ShipKey ship, BridgeReadoutCoordinator.Observer observer, TickStamp tick) {
        ShipHandle handle = handles.get(ship);
        if (handle == null) {
            return Optional.empty();
        }
        for (StationSession session : stations.sessionsOf(ship)) {
            if (session.state() == SessionState.OPEN && !session.serverSeat()
                    && session.actor().value() == observer.id()
                    && session.station().equals(observer.station())) {
                return seatAim.designated(session, handle, tick).map(SeatAim.Target::believedModel);
            }
        }
        return Optional.empty();
    }

    /** Connection teardown invalidates the delivery cursor; the client clears on disconnect too. */
    public void disconnect(ActorKey actor) {
        coordinator.disconnect(Objects.requireNonNull(actor, "actor").value());
        readiness.disconnect(actor.value());
        systems.disconnect(actor.value());
    }

    /**
     * A crew label for one actor, which on a Fabric server is the connected player's profile name.
     *
     * <p>Only an actor currently online has one. That is not a gap: the roster is built from open
     * station sessions, and this hook's own entitlement frame has already excluded every session
     * whose actor is offline, so the seats a readout carries are exactly the seats this can name.
     * An unnamed actor — automation, an NPC crew member — projects as an empty label, which is
     * what {@code CrewNames} says it should.
     */
    private Optional<String> nameOf(ActorKey actor) {
        ServerPlayer player = online.get(actor.value());
        return player == null ? Optional.empty() : Optional.of(player.getGameProfile().getName());
    }

    private final class FabricSink implements BridgeReadoutCoordinator.Sink {

        private final Set<Long> sent;

        FabricSink(Set<Long> sent) {
            this.sent = sent;
        }

        @Override
        public boolean send(long observerId, ShipKey ship, BridgeReadoutProjection readout) {
            if (computerSeat(observerId)) {
                lumen.readout(observerId, ship, readout);
                return true;
            }
            ServerPlayer player = online.get(observerId);
            Long engineId = engineIds.get(ship);
            boolean queued = player != null && engineId != null
                    && BridgeReadoutSend.readout(player, engineId, readout);
            if (queued) {
                sent.add(observerId);
                if (lumen != null) {
                    lumen.readout(observerId, ship, readout);
                }
            }
            return queued;
        }

        @Override
        public boolean clear(long observerId, ShipKey ship) {
            ServerPlayer player = online.get(observerId);
            Long engineId = engineIds.get(ship);
            if (lumen != null) {
                lumen.clear(observerId, dev.voidcraft.bootstrap.computer.SeatProjections.Kind.READOUT);
            }
            return player != null && engineId != null
                    && BridgeReadoutSend.clear(player, engineId);
        }
    }

    private final class ReadinessSink implements TacticalReadinessCoordinator.Sink {

        @Override
        public boolean send(long observerId, ShipKey ship, TacticalReadinessProjection report) {
            if (computerSeat(observerId)) {
                lumen.readiness(observerId, ship, report);
                return true;
            }
            ServerPlayer player = online.get(observerId);
            Long engineId = engineIds.get(ship);
            boolean queued = player != null && engineId != null
                    && TacticalReadinessSend.report(player, engineId, report);
            if (queued && lumen != null) {
                lumen.readiness(observerId, ship, report);
            }
            return queued;
        }

        @Override
        public boolean clear(long observerId, ShipKey ship) {
            ServerPlayer player = online.get(observerId);
            Long engineId = engineIds.get(ship);
            if (lumen != null) {
                lumen.clear(observerId, dev.voidcraft.bootstrap.computer.SeatProjections.Kind.READINESS);
            }
            return player != null && engineId != null
                    && TacticalReadinessSend.clear(player, engineId);
        }
    }

    private final class SystemsSink implements ShipSystemsCoordinator.Sink {

        @Override
        public boolean send(long observerId, ShipKey ship, ShipSystemsProjection projection) {
            if (computerSeat(observerId)) {
                lumen.systems(observerId, ship, projection);
                return true;
            }
            ServerPlayer player = online.get(observerId);
            Long engineId = engineIds.get(ship);
            boolean queued = player != null && engineId != null
                    && ShipSystemsSend.projection(player, engineId, projection);
            if (queued && lumen != null) {
                lumen.systems(observerId, ship, projection);
            }
            return queued;
        }

        @Override
        public boolean clear(long observerId, ShipKey ship) {
            ServerPlayer player = online.get(observerId);
            Long engineId = engineIds.get(ship);
            if (lumen != null) {
                lumen.clear(observerId, dev.voidcraft.bootstrap.computer.SeatProjections.Kind.SYSTEMS);
            }
            return player != null && engineId != null
                    && ShipSystemsSend.clear(player, engineId);
        }
    }
}
