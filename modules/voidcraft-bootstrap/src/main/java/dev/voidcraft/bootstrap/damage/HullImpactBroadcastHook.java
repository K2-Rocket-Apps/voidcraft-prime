package dev.voidcraft.bootstrap.damage;

import dev.voidcraft.adapter.fabric.damage.HullImpactBroadcast;
import dev.voidcraft.adapter.fabric.damage.HullImpactPacket;
import dev.voidcraft.bootstrap.engine.ReplicatedShips;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.damage.DamagePipeline;
import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.damage.HullImpactFeedbackTuning;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.SessionState;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.replication.damage.HullImpactProjector;
import dev.voidcraft.replication.damage.HullImpactSummary;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Turns a ship's newly committed hull damage into the client-visible impact packet, and is the one
 * place the server decides that a client may be told about one.
 *
 * <p>Composition-root code by construction, the same split {@code ShieldImpactBroadcastHook} uses:
 * it reads already-committed domain state through {@link HullImpactProjector}, resolves the VS
 * engine id and world frame, and hands plain values to the Fabric transport module. It changes
 * nothing in {@link DamagePipeline} — Issue #158's own scope forbids that — it only reads the same
 * {@link DamagePipeline#lastCommit()} {@code DamageProjector} already reads, once per active ship
 * per tick, from {@link #publish}.
 *
 * <p><b>Why polling rather than an event callback.</b> Shields fire {@code ShieldImpactEvent}
 * synchronously from inside the system that resolves an impact, because that system is itself
 * presentation-adjacent domain code Issue #158 is free to extend. The damage pipeline is not: it is
 * out of scope to touch. Polling {@code lastCommit()} once per ship per tick, exactly as
 * {@code DamageProjector} already does, is the only way to observe a commit without adding a hook
 * call inside {@code DamagePipeline} itself. {@link #lastBroadcastSequence} is what turns that poll
 * into an event: a commit is sent exactly once, the tick it is first observed, never re-sent while
 * {@code lastCommit()} keeps returning it.
 *
 * <p><b>Two payloads per hit, matching {@link HullImpactBroadcast}'s own contract.</b> Every player
 * within interest range is sent a payload with no system named. A player whose seat holds {@link
 * CommandDomain#DAMAGE_CONTROL} on the struck ship is sent one with the system named instead. This
 * is Issue #158's own scope note: "an enemy must not learn a ship's damage state by watching its
 * sparks any more precisely than they could by looking at it," decided once here rather than trusted
 * to a renderer that received the detail and chose not to draw it.
 */
public final class HullImpactBroadcastHook implements ShipLifecycleListener {

    private final MinecraftServer server;
    private final ReplicatedShips ships;
    private final DamageEngine damage;
    private final ComponentRegistry components;
    private final StationProtocol stations;
    private final HullImpactFeedbackTuning tuning;
    private final HullImpactProjector projector = new HullImpactProjector();

    /** The last sequence broadcast per ship, keyed by {@code ShipKey.value()}. */
    private final Map<Long, Long> lastBroadcastSequence = new LinkedHashMap<>();

    /**
     * @param server the running server, used to find the players near an impact
     * @param ships the adapter that owns the {@code ShipKey}-to-engine-id mapping and transforms
     * @param damage the engine each ship's damage pipeline is read from
     * @param components the live registry a struck component's type is resolved through
     * @param stations the authoritative station protocol a viewer's damage-control seat is read from
     * @param tuning the presentation bound committed magnitude is scaled against
     */
    public HullImpactBroadcastHook(
            MinecraftServer server,
            ReplicatedShips ships,
            DamageEngine damage,
            ComponentRegistry components,
            StationProtocol stations,
            HullImpactFeedbackTuning tuning) {
        this.server = Objects.requireNonNull(server, "server");
        this.ships = Objects.requireNonNull(ships, "ships");
        this.damage = Objects.requireNonNull(damage, "damage");
        this.components = Objects.requireNonNull(components, "components");
        this.stations = Objects.requireNonNull(stations, "stations");
        this.tuning = Objects.requireNonNull(tuning, "tuning");
    }

    /**
     * Checks every active ship for a newly committed hit and broadcasts it once.
     *
     * @param activeShips every ship the server currently considers active
     */
    public void publish(Collection<ShipHandle> activeShips) {
        Objects.requireNonNull(activeShips, "activeShips");
        for (ShipHandle handle : activeShips) {
            ShipKey ship = handle.ship();
            Optional<DamagePipeline> pipeline = damage.pipeline(ship);
            if (pipeline.isEmpty()) {
                continue;
            }
            Optional<HullImpactSummary> summary =
                    projector.summarize(pipeline.get(), ship, ships.blocks(), components);
            if (summary.isEmpty()) {
                continue;
            }
            long already = lastBroadcastSequence.getOrDefault(ship.value(), 0L);
            if (summary.get().sequence() <= already) {
                continue;
            }
            lastBroadcastSequence.put(ship.value(), summary.get().sequence());
            send(ship, summary.get());
        }
    }

    /** Forgets a retired ship's last-broadcast bookkeeping, so a reused key starts fresh. */
    public void forget(ShipKey ship) {
        lastBroadcastSequence.remove(Objects.requireNonNull(ship, "ship").value());
    }

    /**
     * Drops a tombstoned ship's bookkeeping, so {@link #lastBroadcastSequence} stays bounded by the
     * number of currently-known ships rather than growing for the life of the server.
     *
     * @param transition the lifecycle move
     */
    @Override
    public void onLifecycleTransition(ShipLifecycleTransition transition) {
        Objects.requireNonNull(transition, "transition");
        if (transition.to() == ShipLifecycleState.RETIRED) {
            forget(transition.before().ship());
        }
    }

    private void send(ShipKey ship, HullImpactSummary summary) {
        Optional<Long> engineId = ships.engineIdFor(ship);
        if (engineId.isEmpty()) {
            return;
        }
        Optional<ShipHandle> liveHandle = ships.handleForEngineId(engineId.get());
        if (liveHandle.isEmpty()) {
            return;
        }
        ShipResult<ShipFrame> frame = ships.state().frameOf(liveHandle.get());
        if (!frame.isAvailable()) {
            return;
        }
        ShipFrame live = frame.orElseThrow();
        WorldPoint world = live.toWorld(summary.localPoint());
        int intensity = intensityOf(summary.mutationUnits(), tuning);
        HullImpactPacket.Payload visual = visualPayload(engineId.get(), summary, intensity);
        HullImpactPacket.Payload station = summary.affectedSystem()
                .map(type -> stationPayload(engineId.get(), summary, intensity, type))
                .orElse(visual);
        HullImpactBroadcast.broadcast(
                server,
                live.dimension().namespace(),
                live.dimension().path(),
                world.x(), world.y(), world.z(),
                visual,
                station,
                player -> damageControlEntitled(ship, player));
    }

    /**
     * The payload sent to every player merely within interest range: no system, ever. Split out as
     * a pure function, the same way {@code ShieldImpactBroadcastHook.payloadFor} is, so the
     * "unauthorized observer receives no privileged detail" acceptance criterion is provable without
     * a live adapter or a running server.
     */
    static HullImpactPacket.Payload visualPayload(long engineId, HullImpactSummary summary, int intensity) {
        return new HullImpactPacket.Payload(
                engineId, summary.region().ordinal(), intensity,
                summary.localPoint().x(), summary.localPoint().y(), summary.localPoint().z(),
                false, "", "");
    }

    /** The payload sent only to a player entitled to the struck system's type. */
    static HullImpactPacket.Payload stationPayload(
            long engineId, HullImpactSummary summary, int intensity, ComponentTypeId type) {
        return new HullImpactPacket.Payload(
                engineId, summary.region().ordinal(), intensity,
                summary.localPoint().x(), summary.localPoint().y(), summary.localPoint().z(),
                true, type.namespace(), type.path());
    }

    /**
     * Scales committed mutation units to the coarse 0..255 wire range.
     *
     * @param mutationUnits the committed plan's mutation units
     * @param tuning the bound {@code fullIntensityMutationUnits} caps against
     * @return the coarse intensity, always 0..255
     */
    static int intensityOf(int mutationUnits, HullImpactFeedbackTuning tuning) {
        double fraction = Math.min(1.0, (double) mutationUnits / tuning.fullIntensityMutationUnits());
        return (int) Math.round(fraction * 255.0);
    }

    private boolean damageControlEntitled(ShipKey ship, ServerPlayer player) {
        long actorId = ActorKeys.fromUuid(player.getUUID()).value();
        for (StationSession session : stations.sessionsOf(ship)) {
            if (session.state() == SessionState.OPEN && !session.serverSeat()
                    && session.actor().value() == actorId
                    && stations.permissions().allows(session.role(), CommandDomain.DAMAGE_CONTROL)) {
                return true;
            }
        }
        return false;
    }
}
