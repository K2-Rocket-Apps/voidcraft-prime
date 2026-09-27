package dev.voidcraft.bootstrap.cascade;

import dev.voidcraft.adapter.fabric.atmosphere.DecompressionStatePacket;
import dev.voidcraft.adapter.fabric.bridge.BridgeReadoutPacket;
import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.client.atmosphere.DecompressionClientState;
import dev.voidcraft.adapter.fabric.client.bridge.BridgeReadoutClientState;
import dev.voidcraft.adapter.fabric.cascade.CascadeWire;
import dev.voidcraft.adapter.fabric.shield.ShieldImpactBroadcast;
import dev.voidcraft.adapter.fabric.shield.ShieldImpactPacket;
import dev.voidcraft.bootstrap.bridge.BridgeStatusSourceImpl;
import dev.voidcraft.bootstrap.shield.ShieldImpactBroadcastHook;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.shield.ShieldImpactAnchors;
import dev.voidcraft.client.shield.ShieldImpactEffects;
import dev.voidcraft.contract.atmosphere.DecompressionShipProjection;
import dev.voidcraft.contract.bridge.BridgeAlertProjection;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.bridge.EngineeringStationProjection;
import dev.voidcraft.contract.bridge.HelmStationProjection;
import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.domain.hazard.HazardSystem;
import dev.voidcraft.domain.repair.RepairInventoryPort;
import dev.voidcraft.domain.repair.RepairSystem;
import dev.voidcraft.domain.repair.RepairTuning;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.ship.ProximityVerdict;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipProximityPort;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.domain.shield.ShieldFailureEffectHook;
import dev.voidcraft.domain.shield.ShieldFailureEvent;
import dev.voidcraft.domain.shield.ShieldImpactEvent;
import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.domain.station.StationRegistry;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.CommittedPlan;
import dev.voidcraft.model.bridge.AlertSource;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.hazard.HazardTuning;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairKind;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.repair.RepairReservation;
import dev.voidcraft.model.repair.RepairTarget;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.sensor.SensorExtension;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.shield.ShieldImpactSeverity;
import dev.voidcraft.model.shield.ShieldSurfaceAnchor;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationPolicy;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.replication.atmosphere.DecompressionEntitlements;
import dev.voidcraft.replication.atmosphere.DecompressionReplicationCoordinator;
import dev.voidcraft.replication.bridge.BridgeReadoutCoordinator;
import dev.voidcraft.replication.bridge.BridgeReadoutEntitlements;
import dev.voidcraft.replication.bridge.BridgeReadoutSources;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/**
 * The client-facing half of Issue #31's slice: six connected clients, the real station sessions
 * that scope what each of them may be told, the real P9 coordinator, the real packet codecs, and
 * the real client-side stores that turn arriving bytes into feedback.
 *
 * <p>Attach one to a run through {@code CascadeRun.armed(cell, clients)}. It seats its crew before
 * the shot, then rides two production hooks for the rest of the run:
 *
 * <ul>
 *   <li><b>P8</b>, {@link ShieldFailureEffectHook} — the interface
 *       {@code ShieldImpactBroadcastHook} implements. That class itself needs a running
 *       {@code MinecraftServer} and does not run here; what does run is its disclosure rule
 *       ({@link ShieldImpactBroadcastHook#broadcasts}), its wire mapping
 *       ({@link ShieldImpactBroadcastHook#payloadFor}), the shipped codec, and the shipped
 *       interest rule ({@link ShieldImpactBroadcast#withinInterest}) — a 192 m sphere in the
 *       struck ship's own dimension, which is what decides the audience for an exterior flash.
 *   <li><b>P9</b>, {@link DecompressionReplicationCoordinator} — the same change-only coordinator
 *       the dedicated server publishes through, fed the same entitlement frame by the same
 *       {@link DecompressionEntitlements} rule, encoded with the same
 *       {@link DecompressionStatePacket}.
 * </ul>
 *
 * <p><b>What is substituted, and there are four of them.</b> Counting them honestly matters more
 * than the count being small:
 *
 * <ol>
 *   <li><b>The engine id.</b> The Valkyrien Skies id a client holds for a ship is minted by
 *       {@code VsShipAdapter}, which this fake-backed harness has no engine to ask. The ship's own
 *       {@code ShipKey} value stands in. It decides nothing — it is carried opaquely from encoder
 *       to decoder and every assertion is about the fields beside it.
 *   <li><b>The proximity port.</b> {@code everyoneIsInReach} answers {@code WITHIN} for every
 *       station query, so no seat is refused for being out of arm's reach of its console. Seat
 *       reach is Issue #18's contract and has its own tests; it is not what this run is about.
 *   <li><b>The P9 sink.</b> {@code RecordingSink} stands where
 *       {@code DecompressionReplicationHook.FabricSink} and {@code DecompressionStateSend} would
 *       be. It encodes with the shipped codec and records; it makes no delivery decision.
 *   <li><b>The P8 delivery loop.</b> {@code ImpactBroadcast} stands where
 *       {@code ShieldImpactBroadcast.broadcast}'s player loop would be. It applies that class's
 *       own dimension test and {@link ShieldImpactBroadcast#withinInterest} sphere; what it cannot
 *       apply is Fabric's {@code canSend} check, which needs a real connection.
 * </ol>
 *
 * <p><b>The bridge surfaces, which Issue #110 gave a wire.</b> Two paths now carry them and both
 * run here. The <em>console arrays</em> still reach a real client through vanilla
 * {@code ContainerData}, so they are captured from {@code BridgeStatusSourceImpl} — the shipped
 * encoder that fills them — and carry no role scoping, because in production the console block is
 * the scoping. The <em>role-scoped readout</em> — the alert list, Helm's and Engineering's station
 * detail, and the crew roster — now travels on {@code voidcraft:bridge_readout} through the same
 * {@link BridgeReadoutCoordinator} the dedicated server publishes through, fed by the same
 * {@link BridgeReadoutEntitlements} rule and encoded with the same {@link BridgeReadoutPacket}.
 * Every assertion about what a seat may see is therefore read off decoded bytes rather than off a
 * projector's return value. Two strengths of that, kept apart: {@link Client#helmReadout} and its
 * neighbours read what this client decoded as it arrived, which is the arrival-time reading an
 * alert needs because an alert is a condition and a condition ends; {@link Client#bridgeStoreState}
 * replays the same stream through the shipped {@link BridgeReadoutClientState} and its version
 * gate, which is what a real screen would draw from.
 */
final class CascadeClients implements Consumer<CascadeHarness> {

    /** The seated pilot. Role {@code HELM}: granted FLIGHT and NAVIGATION, not DAMAGE_CONTROL. */
    static final long HELM_ACTOR = 101L;

    /** The seated engineer. Role {@code ENGINEERING}: granted POWER, and nothing about compartments. */
    static final long ENGINEERING_ACTOR = 102L;

    /** The seated damage-control chief, the one role the interior is disclosed to. */
    static final long DAMAGE_CONTROL_ACTOR = 103L;

    /** Connected and inside the impact's interest sphere, seated nowhere, entitled to nothing more. */
    static final long OBSERVER_ACTOR = 104L;

    /**
     * A second damage-control seat that stays connected for the whole run.
     *
     * <p>The control group. "The reconnected client ends up correct" is only worth asserting
     * against a client that never left, because otherwise "correct" is whatever the reconnected one
     * happens to hold.
     */
    static final long RELIEF_ACTOR = 105L;

    /** A damage-control seat whose player is not online until partway through the run. */
    static final long LATE_ACTOR = 106L;

    /**
     * The seated tactical officer. Role {@code TACTICAL}: granted SHIELDS and WEAPONS, so this is
     * the seat Issue #135's {@code TacticalStationProjection} travels to.
     */
    static final long TACTICAL_ACTOR = 107L;

    /**
     * The seated science officer. Role {@code SCIENCE}: granted SENSORS, so this is the seat
     * Issue #135's {@code ScienceStationProjection} travels to.
     */
    static final long SCIENCE_ACTOR = 108L;

    /**
     * The seated captain. Role {@code CAPTAIN}: granted only COMMAND, none of FLIGHT, POWER,
     * SHIELDS, SENSORS, or DAMAGE_CONTROL — so this seat's readout carries the ambient alert level,
     * the crew roster, and its own control lease, with every subsystem member omitted. That is a
     * legitimate readout in its own right, not a fixture gap: it is what a role with no permitted
     * subsystem surface receives, exactly as {@link dev.voidcraft.contract.bridge.BridgeReadoutProjection}
     * documents.
     */
    static final long CAPTAIN_ACTOR = 109L;

    /** Deck 1 is the deck the breach never reaches, so a seat there survives the whole run. */
    private static final BlockCell HELM_SEAT = new BlockCell(4, 1, 5);

    private static final BlockCell ENGINEERING_SEAT = new BlockCell(5, 1, 5);

    private static final BlockCell DAMAGE_CONTROL_SEAT = new BlockCell(6, 1, 5);

    private static final BlockCell RELIEF_SEAT = new BlockCell(7, 1, 5);

    private static final BlockCell LATE_SEAT = new BlockCell(8, 1, 5);

    private static final BlockCell TACTICAL_SEAT = new BlockCell(9, 1, 5);

    private static final BlockCell SCIENCE_SEAT = new BlockCell(10, 1, 5);

    private static final BlockCell CAPTAIN_SEAT = new BlockCell(11, 1, 5);

    /**
     * Where this rig mounts the one sensor array that gives Science's console a real row to show,
     * rather than the empty (but still present) list a seat with nothing installed would carry.
     */
    private static final BlockCell SCIENCE_ARRAY_CELL = new BlockCell(9, 1, 7);

    /**
     * A standing repair work order this rig reports so Damage Control's console shows a real row
     * too. Reported once, directly, the same way {@code RepairSystem.report} is meant to be called
     * by server-side damage code rather than by a player request.
     */
    private static final BlockCell DAMAGE_CONTROL_TASK_CELL = new BlockCell(9, 1, 6);

    private final StationRegistry registry = new StationRegistry();
    private final DecompressionReplicationCoordinator coordinator =
            new DecompressionReplicationCoordinator();
    private final BridgeReadoutCoordinator bridgeCoordinator = new BridgeReadoutCoordinator();
    private final Map<Long, Client> clients = new LinkedHashMap<>();

    private final List<ScheduledAction> scheduled = new ArrayList<>();
    private final Map<Long, WorldPoint> placements = new LinkedHashMap<>();

    private CascadeHarness harness;
    private BridgeStatusSourceImpl consoles;
    private final Set<Integer> tacticalConsoleAlertSeen = new LinkedHashSet<>();
    private final Set<Integer> tacticalConsolePresentSeen = new LinkedHashSet<>();
    private boolean tacticalConsoleDisagreedWithHelm;
    private StationProtocol protocol;
    private BridgeReadoutSources bridgeSources;
    private long renderId;
    private long nextSession = 1L;
    private int publishedTicks;
    private int currentPublishedTick = -1;
    private int breachTick = -1;

    /**
     * Stands one client at a world point before the run starts.
     *
     * <p>Only the impact channel consults it: the shipped interest rule is a 192 m sphere in the
     * struck ship's dimension, so where a client is standing decides whether it is told about an
     * exterior flash at all. Clients not placed here default to the ship's own world position.
     *
     * @param actor the client
     * @param at where its player is standing
     */
    void placeClient(long actor, WorldPoint at) {
        placements.put(actor, at);
    }

    @Override
    public void accept(CascadeHarness attachTo) {
        this.harness = attachTo;
        this.renderId = attachTo.ship.value();
        this.consoles = new BridgeStatusSourceImpl(
                attachTo.reactors, attachTo.helm, attachTo.registry, attachTo.alerts,
                attachTo.knowledge, attachTo.targetDesignations);
        this.protocol = new StationProtocol(
                registry,
                StationPolicy.standard(),
                StationPermissions.standard(),
                everyoneIsInReach());
        protocol.observe(attachTo.handle());
        // Issue #110's production readout path, composed from exactly the systems the composition
        // root hands its own hook. Crew labels come from this rig's own client names, which is
        // what a dedicated server's player list supplies.
        //
        // Issue #135's three new sources. The harness already wires a real ShieldSystem
        // (attachTo.shields) for its own shield scenarios, so that one is reused as-is, and it
        // already carries a real bank for this rig's ship: installMounts() mounts the starboard shield
        // emitter before this method ever runs, so ShieldSystem.snapshot(ship) is never empty and
        // TacticalStationProjector needs nothing further to answer a seated tactical officer with
        // every region's real state. Hazard and repair work are not reported anywhere else in this
        // rig's scenarios, so a HazardSystem and RepairSystem are otherwise minimal — but each is
        // given exactly one piece of real state below, so Science's and Damage Control's own
        // sections show a real row rather than an empty (if still present) list.
        HazardSystem hazards = new HazardSystem(HazardTuning.defaults());
        RepairSystem repairs = new RepairSystem(
                RepairTuning.defaults(),
                new NoOpRepairBlocks(),
                attachTo.registry,
                (action, task) -> Optional.empty(),
                new NoOpRepairInventory(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                () -> 1L);
        this.bridgeSources = new BridgeReadoutSources(
                attachTo.alerts, attachTo.helm, attachTo.registry, attachTo.reactors,
                protocol, registry, this::nameOf,
                attachTo.shields, hazards, repairs, attachTo.shieldPower::last);
        // One real sensor array, registered directly the same way installMounts() seeds the port
        // shield emitter no discovery rule authors: this hull carries no sensor block yet, so the
        // component is placed straight into the registry ScienceStationProjector already reads.
        // It draws SensorTypes.SEARCH_TUNING's power continuously once installed, which this
        // hull's plant — sized to run four maneuvering thrusters — carries without contention.
        attachTo.register(
                SensorTypes.SEARCH_ARRAY,
                SCIENCE_ARRAY_CELL,
                new ModelVector(0, 1, 0),
                Optional.of(new SensorExtension(SensorTypes.SEARCH_ARRAY, SensorMode.FOCUSED)));
        // One real repair work order, reported the same way server-side damage code would report
        // one — RepairSystem.report is bounded, in-memory bookkeeping and touches neither the
        // block port nor the inventory port this rig's repair ports refuse everything else on.
        repairs.report(
                attachTo.handle(),
                RepairKind.HULL_SEAL,
                new RepairTarget.Block(DAMAGE_CONTROL_TASK_CELL),
                "cascade-fixture:issue-135",
                attachTo.tick());

        seat(HELM_ACTOR, "helm", StationRoles.HELM, HELM_SEAT, AccessibilityConfig.defaults(), true);
        seat(ENGINEERING_ACTOR, "engineering", StationRoles.ENGINEERING, ENGINEERING_SEAT,
                AccessibilityConfig.defaults(), true);
        // The chief runs with flash reduced, so the accessibility damping the shipped presentation
        // applies is exercised by a real viewer rather than only by its own unit test.
        seat(DAMAGE_CONTROL_ACTOR, "damage-control", StationRoles.DAMAGE_CONTROL, DAMAGE_CONTROL_SEAT,
                new AccessibilityConfig(false, true, false, 1.0, false, true), true);
        seat(RELIEF_ACTOR, "relief", StationRoles.DAMAGE_CONTROL, RELIEF_SEAT,
                AccessibilityConfig.defaults(), true);
        seat(LATE_ACTOR, "late-joiner", StationRoles.DAMAGE_CONTROL, LATE_SEAT,
                AccessibilityConfig.defaults(), false);
        // Issue #135's three new seats: Tactical (SHIELDS, WEAPONS), Science (SENSORS), and
        // Captain (COMMAND only). Together with the five seats above and the unseated observer,
        // this rig now crews all six bridge roles at once, which is Issue #135's own performance
        // note's premise for a bandwidth measurement.
        seat(TACTICAL_ACTOR, "tactical", StationRoles.TACTICAL, TACTICAL_SEAT,
                AccessibilityConfig.defaults(), true);
        seat(SCIENCE_ACTOR, "science", StationRoles.SCIENCE, SCIENCE_SEAT,
                AccessibilityConfig.defaults(), true);
        seat(CAPTAIN_ACTOR, "captain", StationRoles.CAPTAIN, CAPTAIN_SEAT,
                AccessibilityConfig.defaults(), true);
        connectUnseated(OBSERVER_ACTOR, "observer");

        attachTo.addShieldEffectHook(new ImpactBroadcast());
        attachTo.addReplicationHook(this::publish);
    }

    /** Every connected client, in connection order: eight seats plus the unseated observer. */
    List<Client> all() {
        return List.copyOf(clients.values());
    }

    Client helm() {
        return client(HELM_ACTOR);
    }

    Client engineering() {
        return client(ENGINEERING_ACTOR);
    }

    Client damageControl() {
        return client(DAMAGE_CONTROL_ACTOR);
    }

    Client tactical() {
        return client(TACTICAL_ACTOR);
    }

    Client science() {
        return client(SCIENCE_ACTOR);
    }

    Client captain() {
        return client(CAPTAIN_ACTOR);
    }

    Client observer() {
        return client(OBSERVER_ACTOR);
    }

    Client client(long actor) {
        Client found = clients.get(actor);
        if (found == null) {
            throw new IllegalArgumentException("no client for actor " + actor);
        }
        return found;
    }

    /** How many ticks this rig has published a P9 frame for. */
    int publishedTicks() {
        return publishedTicks;
    }

    /**
     * Runs an action a fixed number of ticks after the breach first reaches an entitled client.
     *
     * <p>Issue #31 asks for a reconnect "during staged convergence", which is a window a test
     * cannot name in advance: the tick the round arrives on is an outcome of the run. Anchoring on
     * the first delivered vacuum aperture puts the action inside that window by construction, and
     * moves with the scenario if its timing ever changes.
     *
     * @param ticksAfterBreach zero fires on the tick the breach is first delivered
     * @param action what to do to the rig
     */
    void afterBreach(int ticksAfterBreach, Consumer<CascadeClients> action) {
        if (ticksAfterBreach < 0) {
            throw new IllegalArgumentException("offset must not be negative");
        }
        scheduled.add(new ScheduledAction(ticksAfterBreach, action));
    }

    /** The published tick on which the breach first reached an entitled client, or -1. */
    int breachTick() {
        return breachTick;
    }

    /**
     * Drops one client's connection, exactly as a dedicated server does.
     *
     * <p>Three things happen, and all three are the production path: the station sessions close, the
     * coordinator forgets what it had delivered so a reconnect is a full snapshot rather than a
     * delta against state the client no longer has, and the client's own stores are cleared — which
     * is what {@code ClientPlayConnectionEvents.DISCONNECT} does on the other end of the wire.
     *
     * @param actor the departing client
     */
    void disconnect(long actor) {
        Client client = client(actor);
        protocol.disconnect(new ActorKey(actor), harness.tick());
        coordinator.disconnect(actor);
        bridgeCoordinator.disconnect(actor);
        client.online = false;
        client.endConnection();
    }

    /**
     * Reconnects a client to the seat it left, on a fresh session incarnation.
     *
     * @param actor the returning client
     */
    void reconnect(long actor) {
        Client client = client(actor);
        if (client.station == null) {
            client.beginConnection();
            return;
        }
        openSession(client);
    }

    // ------------------------------------------------------------------ wiring

    private void seat(
            long actor,
            String name,
            StationRole role,
            BlockCell cell,
            AccessibilityConfig config,
            boolean connectNow) {
        StationDescriptor descriptor =
                registry.bind(harness.ship, role, cell, ControlSharing.EXCLUSIVE, harness.tick());
        Client client = new Client(actor, name, config, renderId);
        place(client);
        client.station = descriptor;
        client.flightPermitted =
                protocol.permissions().allows(role, CommandDomain.FLIGHT);
        client.powerPermitted =
                protocol.permissions().allows(role, CommandDomain.POWER);
        client.damageControlPermitted =
                protocol.permissions().allows(role, CommandDomain.DAMAGE_CONTROL);
        clients.put(actor, client);
        if (connectNow) {
            openSession(client);
        }
    }

    private void connectUnseated(long actor, String name) {
        Client client = new Client(actor, name, AccessibilityConfig.defaults(), renderId);
        place(client);
        client.beginConnection();
        clients.put(actor, client);
    }

    /**
     * Stands a client where the impact interest rule will find it.
     *
     * <p>The default is the ship's own world position, which is where a crew member aboard it
     * stands. A test that wants to prove the 192 m sphere refuses someone overrides it through
     * {@link #placeClient}.
     */
    private void place(Client client) {
        ShipFrame frame = harness.world.frameOf(harness.ship);
        client.dimension = frame.dimension();
        client.at = placements.getOrDefault(client.actor, frame.worldAnchor());
    }

    private void openSession(Client client) {
        if (client.sessionId == 0L) {
            client.sessionId = nextSession++;
        }
        client.incarnation++;
        protocol.openSession(
                new SessionKey(client.sessionId, client.incarnation),
                new ActorKey(client.actor),
                harness.handle(),
                client.station.id(),
                StationAccessMode.PHYSICAL,
                harness.tick()).orElseThrow();
        client.beginConnection();
    }

    /**
     * One P9 frame: the same call sequence {@code DecompressionReplicationHook.publish} makes.
     *
     * @param tick the committing tick
     */
    private void publish(TickStamp tick) {
        currentPublishedTick = publishedTicks;
        publishedTicks++;
        protocol.observe(harness.handle());
        clients.values().forEach(client -> client.beginTick(tick.tick(), currentPublishedTick));

        Map<ShipKey, List<DecompressionReplicationCoordinator.Observer>> frame = Map.of(
                harness.ship,
                DecompressionEntitlements.observersOf(protocol, harness.ship, this::isOnline));
        coordinator.publish(harness.decompression, frame, new RecordingSink());
        // Issue #110's frame: the same call sequence BridgeReadoutReplicationHook.publish makes,
        // in the same publish phase and against the same station sessions.
        bridgeCoordinator.publish(
                bridgeSources,
                Map.of(harness.ship, BridgeReadoutEntitlements.observersOf(
                        protocol, harness.ship, this::isOnline)),
                tick,
                new BridgeSink());

        captureStationReadouts();
        fireScheduled();
    }

    /**
     * Runs any scheduled session change, after this tick's frame has been delivered.
     *
     * <p>After rather than during: a disconnect that lands in the middle of the coordinator's own
     * iteration would be testing this rig's reentrancy rather than the server's reconnect contract.
     */
    private void fireScheduled() {
        if (breachTick < 0) {
            return;
        }
        for (ScheduledAction action : List.copyOf(scheduled)) {
            if (breachTick + action.ticksAfterBreach() == currentPublishedTick) {
                action.action().accept(this);
            }
        }
    }

    private boolean isOnline(long actor) {
        Client client = clients.get(actor);
        return client != null && client.online;
    }

    /**
     * Records what each client's physical console would be showing this tick.
     *
     * <p>These <b>console arrays</b> come from {@link BridgeStatusSourceImpl}, which is the shipped
     * encoder: a real Helm console's screen reads exactly these integers out of vanilla
     * {@code ContainerData}. They carry no role scoping, because in production the console block
     * itself is the scoping — you have to be standing at it.
     *
     * <p>The role-scoped half is no longer captured here at all. It arrives as bytes on
     * {@code voidcraft:bridge_readout} and is decoded in {@link Client#receiveBridgeReadout}, which
     * is what {@link StationPermissions#standard()}'s answer now has to survive to be believed.
     */
    /** Distinct ship alert levels the hull's Tactical console showed across the cascade. */
    Set<Integer> tacticalConsoleAlertSeen() {
        return Set.copyOf(tacticalConsoleAlertSeen);
    }

    /** Distinct values of the Tactical console's own "has a ship to read" flag. */
    Set<Integer> tacticalConsolePresentSeen() {
        return Set.copyOf(tacticalConsolePresentSeen);
    }

    /** Whether the Tactical and Helm consoles ever reported different ship alert levels. */
    boolean tacticalConsoleDisagreedWithHelm() {
        return tacticalConsoleDisagreedWithHelm;
    }

    /**
     * The Issue #163 Tactical console's own status array, read from the same shipped encoder the
     * other two consoles are read from.
     *
     * <p>It is captured per hull rather than per client because that is what it is: the array
     * carries whether the console has a ship and that ship's alert level, and nothing per seat —
     * a Tactical seat's real content (its locks) travels per observer on another channel
     * entirely. The one invariant worth holding it to is that two consoles on one hull cannot
     * disagree about the ship's condition, which is asserted rather than assumed.
     */
    private void captureTacticalConsole(int[] helmConsole) {
        int[] tacticalConsole = consoles.tacticalStatus(harness.ship).orElse(null);
        if (tacticalConsole == null) {
            return;
        }
        tacticalConsolePresentSeen.add(tacticalConsole[BridgeStationBlockEntity.IDX_PRESENT]);
        int tacticalAlert = tacticalConsole[BridgeStationBlockEntity.TAC_IDX_SHIP_ALERT];
        tacticalConsoleAlertSeen.add(tacticalAlert);
        if (helmConsole != null && helmConsole[BridgeStationBlockEntity.HELM_IDX_SHIP_ALERT] != tacticalAlert) {
            tacticalConsoleDisagreedWithHelm = true;
        }
    }

    private void captureStationReadouts() {
        int[] helmConsole = consoles.helmStatus(harness.ship).orElse(null);
        int[] engineeringConsole = consoles.engineeringStatus(harness.ship).orElse(null);
        captureTacticalConsole(helmConsole);
        for (Client client : clients.values()) {
            if (!client.online) {
                continue;
            }
            if (helmConsole != null && client.isSeatedAt(StationRoles.HELM)) {
                client.helmConsole = helmConsole.clone();
                client.helmConsoleFeasibleSeen.add(
                        helmConsole[BridgeStationBlockEntity.HELM_IDX_FEASIBLE]);
                client.helmConsoleExcludedSeen.add(
                        helmConsole[BridgeStationBlockEntity.HELM_IDX_EXCLUDED]);
                client.helmConsoleAlertSeen.add(
                        helmConsole[BridgeStationBlockEntity.HELM_IDX_SHIP_ALERT]);
            }
            if (engineeringConsole != null && client.isSeatedAt(StationRoles.ENGINEERING)) {
                client.engineeringConsole = engineeringConsole.clone();
            }
        }
    }

    /** A crew label for one actor, which on a dedicated server is the connected player's name. */
    private Optional<String> nameOf(ActorKey actor) {
        Client client = clients.get(actor.value());
        return client == null ? Optional.empty() : Optional.of(client.name());
    }

    private static ShipProximityPort everyoneIsInReach() {
        // The seats are three blocks apart on the same deck and nobody walks during the run, so a
        // proximity port that answers WITHIN is not hiding a refusal this rig would otherwise get.
        return query -> ShipResult.of(ProximityVerdict.WITHIN);
    }

    /** Encodes each bridge readout with the shipped codec and queues it to the addressed client. */
    private final class BridgeSink implements BridgeReadoutCoordinator.Sink {

        @Override
        public boolean send(long observerId, ShipKey ship, BridgeReadoutProjection readout) {
            Client client = clients.get(observerId);
            if (client == null || !client.online) {
                return false;
            }
            client.receiveBridgeReadout(
                    currentPublishedTick, CascadeWire.encodeBridgeReadout(renderId, readout));
            return true;
        }

        @Override
        public boolean clear(long observerId, ShipKey ship) {
            Client client = clients.get(observerId);
            if (client == null || !client.online) {
                return false;
            }
            client.receiveBridgeReadout(
                    currentPublishedTick, CascadeWire.encodeBridgeReadoutClear(renderId));
            return true;
        }
    }

    /** Encodes each delivery with the shipped codec and hands the bytes to the addressed client. */
    private final class RecordingSink implements DecompressionReplicationCoordinator.Sink {

        @Override
        public boolean send(long observerId, ShipKey ship, DecompressionShipProjection projection) {
            Client client = clients.get(observerId);
            if (client == null || !client.online) {
                return false;
            }
            client.receiveDecompression(
                    currentPublishedTick, CascadeWire.encodeDecompression(renderId, projection));
            if (breachTick < 0
                    && projection.sources().stream().anyMatch(source -> source.vacuum())) {
                breachTick = currentPublishedTick;
            }
            return true;
        }

        @Override
        public boolean clear(long observerId, ShipKey ship) {
            Client client = clients.get(observerId);
            if (client == null || !client.online) {
                return false;
            }
            client.receiveDecompression(
                    currentPublishedTick, CascadeWire.encodeDecompressionClear(renderId));
            return true;
        }
    }

    /** The shipped impact-disclosure rule, wire mapping, and interest rule. */
    private final class ImpactBroadcast implements ShieldFailureEffectHook {

        @Override
        public void onShieldImpact(ShieldImpactEvent event) {
            if (!ShieldImpactBroadcastHook.broadcasts(event.severity())) {
                return;
            }
            // The same three steps ShieldImpactBroadcastHook.send makes: resolve the struck ship's
            // frame, convert the ship-local anchor into the world point the interest test needs,
            // and hand the mapping to the transport. No filter on which ship was struck, because
            // the shipped hook has none either.
            ShipFrame frame = harness.world.frameOf(event.ship());
            WorldPoint at = frame.toWorld(event.anchor().point());
            // The id follows the struck ship rather than assuming the defender, because the filter
            // that used to guarantee they were the same is gone.
            broadcast(
                    event.ship().value(), frame, at,
                    event.anchor(), event.severity(), event.collapsed(), event.colour());
        }

        @Override
        public void onShieldFailure(ShieldFailureEvent event) {
            // Only a collapse is rendered, and the cascade's starboard region does not collapse. Left
            // unimplemented rather than approximated: the shipped hook needs a bank snapshot to
            // anchor a causeless collapse at a face centre, and inventing one here would be
            // presentation this run did not earn.
        }

        private void broadcast(
                long struckShipId,
                ShipFrame frame,
                WorldPoint at,
                ShieldSurfaceAnchor anchor,
                ShieldImpactSeverity severity,
                boolean collapsed,
                dev.voidcraft.model.shield.ShieldColour colour) {
            byte[] wire = CascadeWire.encodeImpact(
                    ShieldImpactBroadcastHook.payloadFor(
                            struckShipId, anchor, severity, collapsed,
                            dev.voidcraft.model.shield.ShieldPresentationTransition.IMPACT, colour));
            for (Client client : clients.values()) {
                if (!client.online || !client.dimension.equals(frame.dimension())) {
                    continue;
                }
                if (!ShieldImpactBroadcast.withinInterest(
                        at.x(), at.y(), at.z(),
                        client.at.x(), client.at.y(), client.at.z())) {
                    continue;
                }
                // P8 runs before this tick's P9, so the tick this byte belongs to is the one
                // publish() is about to open rather than the one it last opened.
                client.receiveShieldImpact(publishedTicks, harness.tick().tick(), wire);
            }
        }
    }

    /**
     * One connected client: the bytes it was queued, and the stores those bytes drive.
     *
     * <p>A client is modelled as its own wire stream because that is what a dedicated server
     * actually produces — one queue per player — and because the shipped decompression store is a
     * per-JVM singleton, which is correct for a real client and unusable for six of them at once.
     * {@link #decompressionReplay()} replays this client's own stream through that real store, in
     * order, which is exactly what would have happened on its own machine.
     */
    static final class Client {

        private final long actor;
        private final String name;
        private final AccessibilityConfig accessibility;
        private final long renderId;
        private final ShieldImpactEffects effects = new ShieldImpactEffects();
        private final List<Frame> decompressionFrames = new ArrayList<>();
        private final List<Frame> bridgeFrames = new ArrayList<>();
        private final List<ShieldImpactEffects.ImpactCue> impactCues = new ArrayList<>();
        private final Set<Integer> alertLevelsSeen = new LinkedHashSet<>();
        private final Set<AlertSource> alertSourcesSeen = new LinkedHashSet<>();
        private final Set<Integer> helmConsoleFeasibleSeen = new LinkedHashSet<>();
        private final Set<Integer> helmConsoleExcludedSeen = new LinkedHashSet<>();
        private final Set<Integer> helmConsoleAlertSeen = new LinkedHashSet<>();

        private DimensionKey dimension;
        private WorldPoint at;
        private StationDescriptor station;
        private long sessionId;
        private long incarnation;
        private boolean online;
        private boolean flightPermitted;
        private boolean powerPermitted;
        private boolean damageControlPermitted;
        private final Map<Integer, Long> bytesByTick = new LinkedHashMap<>();
        private final Map<Integer, Long> decompressionBytesByTick = new LinkedHashMap<>();
        private final Map<Integer, Long> bridgeBytesByTick = new LinkedHashMap<>();

        private int connection = -1;
        private int currentPublishedTick;
        private long clientTick;
        private long decompressionBytes;
        private long bridgeBytes;
        private long shieldBytes;
        private int shieldPackets;
        private long peakTickBytes;

        private ShieldImpactEffects.BridgeFeedback feedbackAtImpact;
        private int[] helmConsole;
        private int[] engineeringConsole;
        private BridgeReadoutProjection bridgeReadout = BridgeReadoutProjection.omitted();

        private Client(long actor, String name, AccessibilityConfig accessibility, long renderId) {
            this.actor = actor;
            this.name = name;
            this.accessibility = accessibility;
            this.renderId = renderId;
        }

        long actor() {
            return actor;
        }

        String name() {
            return name;
        }

        int decompressionPacketsReceived() {
            return decompressionFrames.size();
        }

        long decompressionBytes() {
            return decompressionBytes;
        }

        int shieldPacketsReceived() {
            return shieldPackets;
        }

        long shieldBytes() {
            return shieldBytes;
        }

        /** Bytes this client was queued on Issue #110's role-scoped bridge readout channel. */
        long bridgeBytes() {
            return bridgeBytes;
        }

        /** How many bridge readouts this client was queued, entitlement removals included. */
        int bridgeReadoutsReceived() {
            return bridgeFrames.size();
        }

        /** The largest single bridge-readout packet this client was queued, in bytes. */
        int largestBridgeReadoutBytes() {
            return bridgeFrames.stream().mapToInt(frame -> frame.bytes().length).max().orElse(0);
        }

        long totalBytes() {
            return decompressionBytes + bridgeBytes + shieldBytes;
        }

        /** The most bytes this client was queued in any single tick of the run. */
        long peakTickBytes() {
            return peakTickBytes;
        }

        /** The largest single decompression packet this client was queued, in bytes. */
        int largestDecompressionPacketBytes() {
            return decompressionFrames.stream()
                    .mapToInt(frame -> frame.bytes().length)
                    .max()
                    .orElse(0);
        }

        /**
         * Bytes queued to this client on each published tick, silent ticks included as zero.
         *
         * <p>Including the silent ticks is the point. A change-only channel spends almost every
         * tick sending nothing, and a percentile taken only over the ticks that carried a packet
         * would describe a stream this client never experienced.
         *
         * @param publishedTicks how many ticks the run published
         * @return one entry per tick, in order
         */
        long[] bytesPerTick(int publishedTicks) {
            return series(bytesByTick, publishedTicks);
        }

        /**
         * The same series for the decompression channel alone.
         *
         * <p>Per channel rather than per client, because a bounded-work claim belongs to the
         * channel that makes it: two change-only channels answer different questions about the
         * same ship, and one of them going quiet says nothing about the other.
         *
         * @param publishedTicks how many ticks the run published
         * @return one entry per tick, in order
         */
        long[] decompressionBytesPerTick(int publishedTicks) {
            return series(decompressionBytesByTick, publishedTicks);
        }

        /**
         * The same series for Issue #110's bridge readout channel alone.
         *
         * @param publishedTicks how many ticks the run published
         * @return one entry per tick, in order
         */
        long[] bridgeBytesPerTick(int publishedTicks) {
            return series(bridgeBytesByTick, publishedTicks);
        }

        /** The published ticks this client was queued a bridge readout on, in order. */
        List<Integer> bridgeArrivalTicks() {
            return bridgeFrames.stream().map(Frame::publishedTick).toList();
        }

        private static long[] series(Map<Integer, Long> byTick, int publishedTicks) {
            long[] values = new long[publishedTicks];
            byTick.forEach((tick, bytes) -> {
                if (tick >= 0 && tick < publishedTicks) {
                    values[tick] = bytes;
                }
            });
            return values;
        }

        /** Every one-shot impact cue this client's own effect store produced. */
        List<ShieldImpactEffects.ImpactCue> impactCues() {
            return List.copyOf(impactCues);
        }

        /**
         * The interior feedback this client was applying on the tick the impact arrived.
         *
         * <p>An impact effect has a lifetime and the run continues for two hundred ticks after the
         * shot lands, so asking the store at the end of the run correctly answers "nothing". What a
         * viewer aboard actually experienced has to be sampled when it happened.
         *
         * @return the shake, flash, colour, and status this client applied, empty if it saw no impact
         */
        Optional<ShieldImpactEffects.BridgeFeedback> feedbackAtImpact() {
            return Optional.ofNullable(feedbackAtImpact);
        }

        /**
         * Helm's station detail as this client last decoded it off the wire.
         *
         * @return the projection, omitted when this client was never sent one
         */
        HelmStationProjection helmReadout() {
            return bridgeReadout.helm();
        }

        /**
         * Engineering's station detail as this client last decoded it off the wire.
         *
         * @return the projection, omitted when this client was never sent one
         */
        EngineeringStationProjection engineeringReadout() {
            return bridgeReadout.engineering();
        }

        /**
         * The alert panel as this client last decoded it off the wire.
         *
         * @return the projection, omitted when this client was never sent one
         */
        BridgeAlertProjection alertReadout() {
            return bridgeReadout.alerts();
        }

        /** The whole readout this client is holding, as the shipped client store would hold it. */
        BridgeReadoutProjection bridgeReadout() {
            return bridgeReadout;
        }

        /**
         * What this client's own bridge stream leaves in the shipped client store.
         *
         * <p>Replayed rather than accumulated, for the reason the decompression replay exists: the
         * store is a per-JVM singleton that is correct for one real client and unusable for six at
         * once, and the reset at each connection boundary is what the shipped receiver does.
         *
         * @return the retained readout, empty when this client holds none
         */
        Optional<BridgeReadoutProjection> bridgeStoreState() {
            try {
                BridgeReadoutClientState.reset();
                int currentConnection = -1;
                for (Frame frame : bridgeFrames) {
                    if (frame.connection() != currentConnection) {
                        BridgeReadoutClientState.reset();
                        currentConnection = frame.connection();
                    }
                    BridgeReadoutPacket.Payload payload =
                            CascadeWire.decodeBridgeReadout(frame.bytes());
                    payload.readout().ifPresentOrElse(
                            readout -> BridgeReadoutClientState.accept(payload.shipId(), readout),
                            () -> BridgeReadoutClientState.clear(payload.shipId()));
                }
                return BridgeReadoutClientState.readout(renderId);
            } finally {
                BridgeReadoutClientState.reset();
            }
        }

        Set<Integer> alertLevelsSeen() {
            return Set.copyOf(alertLevelsSeen);
        }

        /**
         * Which alert domains this client's panel ever named during the run.
         *
         * <p>An alert is a condition, and a condition ends: the atmosphere alarm this cascade raises
         * is gone by the time the room has finished venting. What a role was told has to be recorded
         * as it arrives, or the assertion becomes one about tick 240 rather than about disclosure.
         *
         * @return the distinct sources, in first-seen order
         */
        Set<AlertSource> alertSourcesSeen() {
            return Set.copyOf(alertSourcesSeen);
        }

        /** Whether this client is seated at a station of the given role. */
        boolean isSeatedAt(StationRole role) {
            return station != null && station.role().equals(role);
        }

        /**
         * The integers a real Helm console would be showing, from the shipped encoder.
         *
         * @return the array, empty when this client is not seated at Helm or nothing was published
         */
        Optional<int[]> helmConsole() {
            return Optional.ofNullable(helmConsole).map(int[]::clone);
        }

        /**
         * The integers a real Engineering console would be showing, from the shipped encoder.
         *
         * @return the array, empty when this client is not seated at Engineering
         */
        Optional<int[]> engineeringConsole() {
            return Optional.ofNullable(engineeringConsole).map(int[]::clone);
        }

        /** Distinct feasible-actuator counts this client's real Helm console showed. */
        Set<Integer> helmConsoleFeasibleSeen() {
            return Set.copyOf(helmConsoleFeasibleSeen);
        }

        /** Distinct excluded-actuator counts this client's real Helm console showed. */
        Set<Integer> helmConsoleExcludedSeen() {
            return Set.copyOf(helmConsoleExcludedSeen);
        }

        /** Distinct ship alert levels this client's real Helm console showed. */
        Set<Integer> helmConsoleAlertSeen() {
            return Set.copyOf(helmConsoleAlertSeen);
        }

        AccessibilityConfig accessibility() {
            return accessibility;
        }

        /** What this client is left holding after its own stream goes through the shipped store. */
        Optional<DecompressionShipProjection> decompressionState() {
            return decompressionReplay().state();
        }

        /**
         * Every state projection this client decoded, in arrival order.
         *
         * <p>The decompression view is rebuilt from the current pressure gradient every tick, so a
         * venting aperture exists only while the room is actually venting. Asking what the client
         * holds at the end of the run answers "was it still venting on tick 240", which is a
         * different question from "was this client shown the breach". Both are worth asking and
         * they need different accessors.
         *
         * @return the decoded projections, excluding entitlement removals
         */
        List<DecompressionShipProjection> decodedStates() {
            List<DecompressionShipProjection> states = new ArrayList<>(decompressionFrames.size());
            for (Frame frame : decompressionFrames) {
                CascadeWire.decodeDecompression(frame.bytes())
                        .projection()
                        .ifPresent(states::add);
            }
            return List.copyOf(states);
        }

        /** How many separate connections this client held during the run. */
        int connections() {
            return connection + 1;
        }

        /**
         * The first state projection queued to one of this client's connections.
         *
         * @param index the connection
         * @return the projection, empty when nothing was queued to it
         */
        Optional<DecompressionShipProjection> firstStateOnConnection(int index) {
            return decompressionFrames.stream()
                    .filter(frame -> frame.connection() == index)
                    .map(frame -> CascadeWire.decodeDecompression(frame.bytes()))
                    .flatMap(payload -> payload.projection().stream())
                    .findFirst();
        }

        /**
         * The published tick the first packet on one connection arrived on.
         *
         * @param index the connection
         * @return the tick, or -1 when nothing arrived on it
         */
        int firstArrivalOnConnection(int index) {
            return decompressionFrames.stream()
                    .filter(frame -> frame.connection() == index)
                    .mapToInt(Frame::publishedTick)
                    .min()
                    .orElse(-1);
        }

        /**
         * What this client was holding at the end of a given published tick.
         *
         * @param publishedTick the tick to stop the replay after
         * @return the retained state, empty when it held nothing yet
         */
        Optional<DecompressionShipProjection> decompressionStateAt(int publishedTick) {
            return replay(true, publishedTick).state();
        }

        /**
         * The same reading for a client that never cleared its store on disconnect.
         *
         * @param publishedTick the tick to stop the replay after
         * @return what that client would have been showing then
         */
        Optional<DecompressionShipProjection> decompressionStateAtWithoutConnectionReset(
                int publishedTick) {
            return replay(false, publishedTick).state();
        }

        /**
         * How many packets were queued to this client inside a window of published ticks.
         *
         * @param fromExclusive the tick after which to start counting
         * @param toInclusive the last tick to count
         * @return the packet count
         */
        int packetsInTickRange(int fromExclusive, int toInclusive) {
            return (int) decompressionFrames.stream()
                    .filter(frame -> frame.publishedTick() > fromExclusive)
                    .filter(frame -> frame.publishedTick() <= toInclusive)
                    .count();
        }

        /**
         * Replays this client's wire stream through the shipped client store.
         *
         * <p>The store is reset at each connection boundary because that is what the shipped
         * receiver does: {@code DecompressionClientNetworking} registers
         * {@code ClientPlayConnectionEvents.JOIN} and {@code DISCONNECT} and clears on both.
         *
         * @return what was accepted, rejected as stale, and cleared, and the final retained state
         */
        Replay decompressionReplay() {
            return replay(true, Integer.MAX_VALUE);
        }

        /**
         * The same replay with the connection-boundary reset omitted.
         *
         * <p>Exists to show the reset is load-bearing rather than decorative: the coordinator
         * restarts a reconnected observer's transport version at 1, so a client that kept its old
         * retained version would reject its own resynchronisation as stale.
         *
         * @return the replay a client that never cleared on disconnect would have produced
         */
        Replay decompressionReplayWithoutConnectionReset() {
            return replay(false, Integer.MAX_VALUE);
        }

        private Replay replay(boolean resetOnConnectionBoundary, int throughPublishedTick) {
            try {
                return replayInto(resetOnConnectionBoundary, throughPublishedTick);
            } finally {
                // The shipped store is a per-JVM singleton shared with every other test in this
                // source set. Leaving one client's ship in it because a decode threw would make
                // the next test's failure someone else's to debug.
                DecompressionClientState.reset();
            }
        }

        private Replay replayInto(boolean resetOnConnectionBoundary, int throughPublishedTick) {
            DecompressionClientState.reset();
            int accepted = 0;
            int rejected = 0;
            int cleared = 0;
            int currentConnection = -1;
            for (Frame frame : decompressionFrames) {
                if (frame.publishedTick() > throughPublishedTick) {
                    break;
                }
                if (resetOnConnectionBoundary && frame.connection() != currentConnection) {
                    DecompressionClientState.reset();
                    currentConnection = frame.connection();
                }
                DecompressionStatePacket.Payload payload =
                        CascadeWire.decodeDecompression(frame.bytes());
                if (payload.projection().isPresent()) {
                    if (DecompressionClientState.accept(
                            payload.shipId(), payload.projection().orElseThrow())) {
                        accepted++;
                    } else {
                        rejected++;
                    }
                } else {
                    DecompressionClientState.clear(payload.shipId());
                    cleared++;
                }
            }
            return new Replay(
                    DecompressionClientState.state(renderId), accepted, rejected, cleared);
        }

        private void beginTick(long serverTick, int publishedTick) {
            clientTick = serverTick;
            currentPublishedTick = publishedTick;
        }

        /**
         * Opens a new connection.
         *
         * <p>The index advances on connect rather than on disconnect, so a client that is away is
         * on no connection at all and the frames tagged with index {@code n} are exactly the ones
         * queued to its {@code n}th session.
         */
        private void beginConnection() {
            connection++;
            online = true;
        }

        private void endConnection() {
            // The shipped client clears its stores on disconnect. A reconnecting client must not
            // keep a ripple anchored to an id the server may have re-minted, nor a compartment
            // topology it can no longer be sure of, nor a bridge readout whose transport version
            // the coordinator is about to restart at one.
            effects.clear();
            bridgeReadout = BridgeReadoutProjection.omitted();
        }

        private void receiveDecompression(int publishedTick, byte[] wire) {
            decompressionFrames.add(new Frame(connection, publishedTick, wire));
            decompressionBytes += wire.length;
            decompressionBytesByTick.merge(publishedTick, (long) wire.length, Long::sum);
            account(wire.length);
        }

        /**
         * Decodes one arriving bridge readout with the shipped codec.
         *
         * <p>The alert level and the sources a seat was named are accumulated as they arrive
         * rather than read at the end of the run, for the reason {@link #alertSourcesSeen} gives:
         * an alert is a condition and a condition ends.
         */
        private void receiveBridgeReadout(int publishedTick, byte[] wire) {
            bridgeFrames.add(new Frame(connection, publishedTick, wire));
            bridgeBytes += wire.length;
            bridgeBytesByTick.merge(publishedTick, (long) wire.length, Long::sum);
            account(wire.length);
            BridgeReadoutPacket.Payload payload = CascadeWire.decodeBridgeReadout(wire);
            if (payload.readout().isEmpty()) {
                bridgeReadout = BridgeReadoutProjection.omitted();
                return;
            }
            bridgeReadout = payload.readout().orElseThrow();
            if (!bridgeReadout.alerts().available()) {
                return;
            }
            alertLevelsSeen.add(bridgeReadout.alerts().shipLevel().ordinal());
            bridgeReadout.alerts().entries().forEach(alert -> alertSourcesSeen.add(alert.source()));
        }

        private void receiveShieldImpact(int publishedTick, long serverTick, byte[] wire) {
            shieldBytes += wire.length;
            shieldPackets++;
            clientTick = serverTick;
            accountAt(publishedTick, wire.length);
            ShieldImpactPacket.Payload payload = CascadeWire.decodeImpact(wire);
            Optional<ShieldSurfaceAnchor> anchor = ShieldImpactAnchors.rebuild(
                    payload.regionOrdinal(),
                    payload.localX(),
                    payload.localY(),
                    payload.localZ(),
                    payload.rippleRadiusCapMetres(),
                    payload.halfExtentU(),
                    payload.halfExtentV());
            Optional<ShieldImpactSeverity> severity =
                    ShieldImpactAnchors.severity(payload.severityOrdinal());
            if (anchor.isEmpty() || severity.isEmpty()) {
                return;
            }
            effects.accept(
                    payload.shipId(),
                    anchor.orElseThrow(),
                    severity.orElseThrow(),
                    payload.collapsed(),
                    ShieldImpactAnchors.colour(payload.colourWireId()),
                    clientTick,
                    accessibility).ifPresent(impactCues::add);
            if (feedbackAtImpact == null) {
                feedbackAtImpact = effects.bridgeFeedback(renderId, clientTick).orElse(null);
            }
        }

        private void account(int bytes) {
            accountAt(currentPublishedTick, bytes);
        }

        private void accountAt(int publishedTick, int bytes) {
            long total = bytesByTick.merge(publishedTick, (long) bytes, Long::sum);
            peakTickBytes = Math.max(peakTickBytes, total);
        }
    }

    /** One queued packet, tagged with the connection and the published tick it arrived on. */
    private record Frame(int connection, int publishedTick, byte[] bytes) {
    }

    /** A session change to make once the run reaches a known point in the cascade. */
    private record ScheduledAction(int ticksAfterBreach, Consumer<CascadeClients> action) {
    }

    /**
     * What a client's stream did to the shipped store.
     *
     * @param state what the client is left holding, empty when it holds nothing
     * @param accepted deliveries applied
     * @param rejected deliveries refused as duplicate or stale
     * @param cleared entitlement removals applied
     */
    record Replay(
            Optional<DecompressionShipProjection> state, int accepted, int rejected, int cleared) {
    }

    /**
     * A block port {@link RepairSystem} is constructed with but that no scenario in this rig ever
     * reports repair work through, so no method beyond the constructor call is ever reached.
     */
    private static final class NoOpRepairBlocks implements ShipBlockPort {

        @Override
        public ShipResult<BlockRegion> extentOf(ShipHandle ship) {
            throw new UnsupportedOperationException("not exercised by this rig");
        }

        @Override
        public long maxSampleRegionCells() {
            return 32L;
        }

        @Override
        public ShipResult<BlockSample> sample(ShipHandle ship, BlockCell cell) {
            throw new UnsupportedOperationException("not exercised by this rig");
        }

        @Override
        public ShipResult<List<BlockSample>> sampleRegion(ShipHandle ship, BlockRegion region) {
            throw new UnsupportedOperationException("not exercised by this rig");
        }

        @Override
        public ShipResult<CommittedPlan> commit(BlockMutationPlan plan) {
            throw new UnsupportedOperationException("not exercised by this rig");
        }

        @Override
        public ShipResult<CommittedPlan> commitWithoutStructureNotification(BlockMutationPlan plan) {
            throw new UnsupportedOperationException("not exercised by this rig");
        }

        @Override
        public void addStructureListener(ShipStructureListener listener) {
        }
    }

    /** An inventory port the minimal {@link RepairSystem} built here never actually reserves from. */
    private static final class NoOpRepairInventory implements RepairInventoryPort {

        @Override
        public Optional<RepairReservation> reserve(
                RepairActionKey action, RepairToolId tool, RepairMaterial material) {
            throw new UnsupportedOperationException("not exercised by this rig");
        }

        @Override
        public void consume(RepairReservation reservation) {
            throw new UnsupportedOperationException("not exercised by this rig");
        }

        @Override
        public void refund(RepairReservation reservation) {
            throw new UnsupportedOperationException("not exercised by this rig");
        }
    }
}
