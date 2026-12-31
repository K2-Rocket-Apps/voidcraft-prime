package dev.voidcraft.bootstrap.sensor;

import dev.voidcraft.adapter.fabric.sensor.TacticalPictureSend;
import dev.voidcraft.bootstrap.engine.ReplicatedShips;
import dev.voidcraft.contract.sensor.TacticalPictureProjection;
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
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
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
    private final ReplicatedShips ships;
    private final ViewscreenDisplayIndex displays;
    private final TacticalPictureCadence cadence = new TacticalPictureCadence();
    private final Map<ShipKey, Long> engineIds = new LinkedHashMap<>();
    private final Map<Long, Long> lastEngineIdOf = new LinkedHashMap<>();
    private Map<Long, ShipKey> readers = Map.of();
    private long lastRefresh = Long.MIN_VALUE;

    /**
     * @param server the live server, used to list online players
     * @param ships the ship adapter: which ship a player stands on, proximity, and engine ids
     * @param displays which screens each ship reported showing a picture
     */
    public TacticalPictureReplicationHook(
            MinecraftServer server, ReplicatedShips ships, ViewscreenDisplayIndex displays) {
        this.server = Objects.requireNonNull(server, "server");
        this.ships = Objects.requireNonNull(ships, "ships");
        this.displays = Objects.requireNonNull(displays, "displays");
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
            readers = Map.copyOf(TacticalPictures.recipients(aboard, online::containsKey, displays::live,
                    (actor, ship, display) -> reads(actor, active.get(ship), display)));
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
        return queued;
    }

    /** Forgets a reader whose connection closed; the client clears its own copy on disconnect. */
    public void disconnect(ActorKey actor) {
        long id = Objects.requireNonNull(actor, "actor").value();
        cadence.disconnect(id);
        lastEngineIdOf.remove(id);
    }

    private boolean reads(long actor, ShipHandle ship, BlockCell display) {
        if (ship == null) {
            return false;
        }
        ShipResult<ProximityVerdict> verdict = ships.proximity().evaluate(new ProximityQuery(
                new ActorKey(actor), ship, display, TacticalPictures.DISPLAY_READ_RADIUS_METRES));
        return verdict.isAvailable() && verdict.orElseThrow() == ProximityVerdict.WITHIN;
    }
}
