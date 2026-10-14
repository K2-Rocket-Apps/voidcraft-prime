package dev.voidcraft.bootstrap.sensor;

import dev.voidcraft.adapter.fabric.sensor.TacticalPictureSend;
import dev.voidcraft.adapter.fabric.systems.CrewStatusSend;
import dev.voidcraft.adapter.vs.VsShipAdapter;
import dev.voidcraft.contract.sensor.TacticalPictureProjection;
import dev.voidcraft.contract.systems.CrewStatusProjection;
import dev.voidcraft.domain.ship.ProximityQuery;
import dev.voidcraft.domain.ship.ProximityVerdict;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.domain.viewscreen.ViewscreenDisplayIndex;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.bridge.BridgeReadoutCadence;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.replication.sensor.TacticalPictureCadence;
import dev.voidcraft.replication.sensor.TacticalPictures;
import dev.voidcraft.replication.systems.CrewStatusCoordinator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Composition-root bridge from each ship's Tactical seat to the {@code voidcraft:tactical_picture}
 * channel: ADR-0066's bridge tactical picture, which the main viewscreen draws its reticle, lock and
 * target read-out from.
 *
 * <p>Nothing here is a rule. Whose picture a ship shows and who may read it are
 * {@link TacticalPictures}' decisions, and when a reader is owed bytes is
 * {@link TacticalPictureCadence}'s, all unit-tested without a server. What this class owns is what
 * needs one: which players are online, which ship each stands on, whether they are near one of its
 * live screens (the station proximity rule, {@code ShipProximityPort}), and which engine id their
 * client holds for the ship.
 *
 * <p><b>Cadence and budget.</b> The aboard lookup and the reach test are refreshed once per
 * {@link BridgeReadoutCadence#MIN_PUBLISH_INTERVAL_TICKS}, as the alert HUD's are, and the display
 * index rolls its window at the same time. A reader who was sent their own Science report this tick is
 * held back one tick, as the bridge readout is, so no reader is sent two whole pictures in one tick —
 * ADR-0003's per-observer tick ceiling is met by each channel alone, not by both together.
 */
public final class TacticalPictureReplicationHook {

    private final MinecraftServer server;
    private final VsShipAdapter ships;
    private final ViewscreenDisplayIndex displays;
    private final TacticalPictureCadence cadence = new TacticalPictureCadence();
    private final Map<ShipKey, Long> engineIds = new LinkedHashMap<>();
    private final Map<Long, Long> lastEngineIdOf = new LinkedHashMap<>();
    private Map<Long, ShipKey> readers = Map.of();
    private long lastRefresh = Long.MIN_VALUE;
    private Supplier<Map<ShipKey, List<BlockCell>>> chairs = Map::of;
    /** Who read through a chair at the last refresh, and which ship's picture. */
    private Map<Long, ShipKey> chairReaders = Map.of();
    private final CrewStatusCoordinator crewStatus = new CrewStatusCoordinator();
    /** The engine id each reader's crew status was sent under, so a removal reaches it after the ship is gone. */
    private final Map<Long, Long> statusEngineIdOf = new LinkedHashMap<>();
    private BiFunction<ShipKey, Long, Optional<CrewStatusProjection>> crewStatusOf = (ship, tick) -> Optional.empty();
    private Predicate<ShipKey> inMatch = ship -> false;
    private BiPredicate<Long, ShipKey> crewOf = (actor, ship) -> false;
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger("voidcraft/tactical-picture");
    /** {@code -Dvoidcraft.bridgeDiagnostics=true} raises the readers line from DEBUG to INFO. */
    private static final boolean VERBOSE = Boolean.getBoolean("voidcraft.bridgeDiagnostics");
    private Supplier<Set<Long>> seated = Set::of;

    /**
     * @param server the live server, used to list online players
     * @param ships the ship adapter: which ship a player stands on, proximity, and engine ids
     * @param displays which screens each ship reported showing a picture
     */
    public TacticalPictureReplicationHook(
            MinecraftServer server, VsShipAdapter ships, ViewscreenDisplayIndex displays) {
        this.server = Objects.requireNonNull(server, "server");
        this.ships = Objects.requireNonNull(ships, "ships");
        this.displays = Objects.requireNonNull(displays, "displays");
    }

    /**
     * Occupied command chairs are displays too (plan §6.5, D14): a crew member within
     * {@link TacticalPictures#CHAIR_READ_RADIUS_METRES} of one is shown the ship's picture, which is what their own
     * client paints into that chair's shared projections. Only on a ship whose picture is already on a live screen
     * ({@link TacticalPictures#chairReaders}). The occupant is not a reader through it: their own seat's
     * feeds already carry everything the picture would.
     *
     * <p>Both are read once a refresh, not once a reader.
     *
     * @param occupied each ship's occupied chairs, as ship-local cells
     * @param seatedActors every actor sitting in a chair
     * @return this hook
     */
    public TacticalPictureReplicationHook useChairs(
            Supplier<Map<ShipKey, List<BlockCell>>> occupied, Supplier<Set<Long>> seatedActors) {
        this.chairs = Objects.requireNonNull(occupied, "occupied");
        this.seated = Objects.requireNonNull(seatedActors, "seatedActors");
        return this;
    }

    /**
     * The own-ship glass of an occupied chair (ADR-0127 Amendment 3): each crew member reading a ship's picture through
     * a chair is also sent her crew status, a summary of shields, power and hull damage; on a ship in a match, only her
     * own crew are.
     *
     * @param statusOf a ship's current crew status at a tick, empty when it has none
     * @param shipInMatch whether a ship is on a side of the running match
     * @param actorCrews whether an actor crews a ship in the running match
     * @return this hook
     */
    public TacticalPictureReplicationHook useCrewStatus(
            BiFunction<ShipKey, Long, Optional<CrewStatusProjection>> statusOf, Predicate<ShipKey> shipInMatch,
            BiPredicate<Long, ShipKey> actorCrews) {
        this.crewStatusOf = Objects.requireNonNull(statusOf, "statusOf");
        this.inMatch = Objects.requireNonNull(shipInMatch, "shipInMatch");
        this.crewOf = Objects.requireNonNull(actorCrews, "actorCrews");
        return this;
    }

    /**
     * Delivers each reader's ship's picture when it is due.
     *
     * @param activeShips every ship this tick simulated
     * @param manned each ship's picture, from its Tactical seat; ships absent here are unmanned
     * @param tick the publishing tick
     * @param heldBack readers sent their own Science report this tick
     * @return how many pictures and clears were queued
     */
    public int publish(
            Iterable<ShipHandle> activeShips,
            Map<ShipKey, TacticalPictureProjection> manned,
            TickStamp tick,
            Set<Long> heldBack) {
        Objects.requireNonNull(activeShips, "activeShips");
        Objects.requireNonNull(manned, "manned");
        Objects.requireNonNull(tick, "tick");
        Objects.requireNonNull(heldBack, "heldBack");
        Map<ShipKey, ShipHandle> active = new LinkedHashMap<>();
        for (ShipHandle handle : activeShips) {
            active.put(handle.ship(), handle);
            ships.engineIdFor(handle.ship()).ifPresent(id -> engineIds.put(handle.ship(), id));
        }
        engineIds.keySet().retainAll(active.keySet());
        Map<Long, ServerPlayer> online = new LinkedHashMap<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            online.put(ActorKeys.fromUuid(player.getUUID()).value(), player);
        }
        if (lastRefresh == Long.MIN_VALUE || BridgeReadoutCadence.pastInterval(lastRefresh, tick.tick())) {
            lastRefresh = tick.tick();
            Map<Long, ShipKey> aboard = new LinkedHashMap<>();
            for (Map.Entry<Long, ServerPlayer> player : online.entrySet()) {
                ships.shipCarrying(player.getValue())
                        .filter(active::containsKey)
                        .ifPresent(ship -> aboard.put(player.getKey(), ship));
            }
            Map<Long, ShipKey> reading = new LinkedHashMap<>(TacticalPictures.recipients(aboard, online::containsKey,
                    displays::live, (actor, ship, display) -> reads(actor, active.get(ship), display,
                            TacticalPictures.DISPLAY_READ_RADIUS_METRES)));
            Map<Long, ShipKey> throughChairs = TacticalPictures.chairReaders(aboard, online::containsKey,
                    seated.get(), displays::live, chairs.get(), (actor, ship, chair) -> reads(actor, active.get(ship),
                            chair, TacticalPictures.CHAIR_READ_RADIUS_METRES));
            throughChairs.forEach(reading::putIfAbsent);
            if (!reading.equals(readers) || !throughChairs.equals(chairReaders)) {
                // Who is shown which ship's picture, and who only through an occupied chair: the line a live check
                // reads to show a chair adds a reader only where a screen already shows the picture.
                String line = "tactical picture readers: " + reading + ", through a chair: " + throughChairs.keySet();
                if (VERBOSE) {
                    LOG.info(line);
                } else {
                    LOG.debug(line);
                }
            }
            chairReaders = Map.copyOf(throughChairs);
            readers = Map.copyOf(reading);
            displays.roll();
        }
        int queued = 0;
        for (long retired : cadence.retain(readers.keySet())) {
            ServerPlayer player = online.get(retired);
            Long engineId = lastEngineIdOf.remove(retired);
            if (player != null && TacticalPictureSend.clear(player, engineId == null ? 0L : engineId)) {
                queued++;
            }
        }
        for (Map.Entry<Long, ShipKey> reader : readers.entrySet()) {
            long actor = reader.getKey();
            ShipKey ship = reader.getValue();
            ServerPlayer player = online.get(actor);
            Long engineId = engineIds.get(ship);
            if (player == null || engineId == null || heldBack.contains(actor)) {
                continue;
            }
            TacticalPictureProjection picture = manned.getOrDefault(ship, TacticalPictureProjection.UNMANNED);
            if (!cadence.due(actor, ship, picture, tick.tick())) {
                continue;
            }
            if (TacticalPictureSend.picture(player, engineId, picture)) {
                cadence.sent(actor, ship, picture, tick.tick());
                lastEngineIdOf.put(actor, engineId);
                queued++;
            }
        }
        // Held back with the picture, on the tick a reader was sent a Science report, as the picture is.
        Map<Long, ShipKey> statusReaders = CrewStatusCoordinator.entitled(chairReaders, inMatch, crewOf);
        queued += crewStatus.publish(statusReaders, ship -> crewStatusOf.apply(ship, tick.tick()), tick.tick(),
                new CrewStatusCoordinator.Sink() {
                    @Override
                    public boolean send(long actor, ShipKey ship, CrewStatusProjection status) {
                        Long engineId = engineIds.get(ship);
                        if (engineId == null || !CrewStatusSend.status(online.get(actor), engineId, status)) {
                            return false;
                        }
                        statusEngineIdOf.put(actor, engineId);
                        return true;
                    }

                    @Override
                    public boolean clear(long actor, ShipKey ship) {
                        // The id it was sent under: the ship may have left the active set, and her id with it.
                        Long engineId = statusEngineIdOf.remove(actor);
                        return engineId != null && CrewStatusSend.clear(online.get(actor), engineId);
                    }
                }, heldBack::contains);
        return queued;
    }

    /** Forgets a reader whose connection closed; the client clears its own copy on disconnect. */
    public void disconnect(ActorKey actor) {
        long id = Objects.requireNonNull(actor, "actor").value();
        cadence.disconnect(id);
        lastEngineIdOf.remove(id);
        crewStatus.disconnect(id);
        statusEngineIdOf.remove(id);
    }

    private boolean reads(long actor, ShipHandle ship, BlockCell display, double radius) {
        if (ship == null) {
            return false;
        }
        ShipResult<ProximityVerdict> verdict = ships.proximity().evaluate(new ProximityQuery(
                new ActorKey(actor), ship, display, radius));
        return verdict.isAvailable() && verdict.orElseThrow() == ProximityVerdict.WITHIN;
    }
}
