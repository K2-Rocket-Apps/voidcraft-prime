package dev.voidcraft.bootstrap.power;

import dev.voidcraft.adapter.fabric.audio.ShipCuePacket;
import dev.voidcraft.adapter.fabric.power.PowerPanelNetwork;
import dev.voidcraft.adapter.vs.VsShipAdapter;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.station.StationRegistry;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationRoles;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/**
 * Tells nearby clients when a breaker or the life support lock changed, from committed state only.
 *
 * <p>A breaker is heard at itself, the lock at the ship's Engineering consoles. Nothing is sent on a press, on a
 * refused order, or when a state is re-sent unchanged; a breaker moved and moved back in one tick is not heard.
 */
public final class PowerCueProjection {
    /** The most breaker cues per ship per tick. */
    public static final int MAX_BREAKER_CUES = 8;
    /** The most Engineering consoles a lock cue is sent at. */
    public static final int MAX_CONSOLE_CUES = 4;

    /**
     * One sound to send.
     *
     * @param ship the ship
     * @param breaker the breaker it is heard at, empty for a lock cue
     * @param kind what happened
     */
    public record Cue(ShipKey ship, Optional<ComponentKey> breaker, ShipCuePacket.Kind kind) {
        public Cue {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(breaker, "breaker");
            Objects.requireNonNull(kind, "kind");
        }
    }

    /** Sends the cues; the planning above it needs no server. */
    public record Sink(MinecraftServer server, VsShipAdapter ships, ComponentRegistry registry,
            StationRegistry stations) {}

    private final Map<ShipKey, Boolean> lockWas = new HashMap<>();

    /**
     * Plans one tick's cues and remembers each ship's lock for the next.
     *
     * @param changes breaker changes committed this tick, by ship
     * @param lockedNow whether each active ship's lock is on now; a ship absent is forgotten
     * @return the cues, breakers first
     */
    public List<Cue> plan(Map<ShipKey, List<PowerNetworkSystem.BreakerChange>> changes,
            Map<ShipKey, Boolean> lockedNow) {
        List<Cue> cues = new ArrayList<>();
        changes.forEach((ship, list) -> {
            // Each breaker's position before its first change this tick, and after its last.
            Map<ComponentKey, boolean[]> moves = new LinkedHashMap<>();
            for (PowerNetworkSystem.BreakerChange change : list) {
                moves.computeIfAbsent(change.breaker(), key -> new boolean[] {!change.closed(), change.closed()})[1] =
                        change.closed();
            }
            int sent = 0;
            for (var move : moves.entrySet()) {
                if (move.getValue()[0] != move.getValue()[1] && sent < MAX_BREAKER_CUES) {
                    cues.add(new Cue(ship, Optional.of(move.getKey()), move.getValue()[1]
                            ? ShipCuePacket.Kind.BREAKER_CLOSED : ShipCuePacket.Kind.BREAKER_OPENED));
                    sent++;
                }
            }
        });
        lockWas.keySet().retainAll(lockedNow.keySet());
        lockedNow.forEach((ship, on) -> {
            Boolean was = lockWas.put(ship, on);
            // A ship first seen (just loaded, or her first battery) is not a lock changing.
            if (was != null && was != on.booleanValue()) {
                cues.add(new Cue(ship, Optional.empty(),
                        on ? ShipCuePacket.Kind.LIFE_SUPPORT_LOCK_ON : ShipCuePacket.Kind.LIFE_SUPPORT_LOCK_OFF));
            }
        });
        return cues;
    }

    /**
     * P10: takes the tick's committed breaker changes and lock states, sends their cues, and asks the ships' power
     * panels for a prompt report.
     *
     * @param sink where the cues go
     * @param power the breakers
     * @param allocation the lock
     * @param active the active ships
     */
    public void publish(Sink sink, PowerNetworkSystem power, PowerAllocationSystem allocation,
            Set<ShipHandle> active) {
        Map<ShipKey, List<PowerNetworkSystem.BreakerChange>> changes = power.drainBreakerChanges();
        Map<ShipKey, ShipHandle> handles = new HashMap<>();
        Map<ShipKey, Boolean> locked = new HashMap<>();
        for (ShipHandle handle : active) {
            handles.put(handle.ship(), handle);
            locked.put(handle.ship(), allocation.lifeSupportStatus(handle.ship()).active());
        }
        changes.keySet().forEach(PowerPanelNetwork::changed);
        for (Cue cue : plan(changes, locked)) {
            PowerPanelNetwork.changed(cue.ship());
            ShipHandle handle = handles.get(cue.ship());
            ServerLevel level = handle == null ? null : levelOf(sink, handle);
            if (level == null) {
                continue;
            }
            for (BlockCell cell : cellsOf(sink, cue)) {
                // The shipyard cell is the block's own position: the client finds the ship from it (ShipPoints).
                ShipCuePacket.broadcast(level, new BlockPos(cell.x(), cell.y(), cell.z()), cue.kind());
            }
        }
    }

    private static List<BlockCell> cellsOf(Sink sink, Cue cue) {
        if (cue.breaker().isPresent()) {
            var record = sink.registry().get(cue.breaker().get(), cue.ship());
            return record.isAvailable() ? List.of(record.orElseThrow().placement().cell()) : List.of();
        }
        return sink.stations().stationsOf(cue.ship(), StationRoles.ENGINEERING).stream()
                .map(StationDescriptor::cell).limit(MAX_CONSOLE_CUES).toList();
    }

    private static ServerLevel levelOf(Sink sink, ShipHandle handle) {
        var frame = sink.ships().state().frameOf(handle);
        if (!frame.isAvailable()) {
            return null;
        }
        var dimension = frame.orElseThrow().dimension();
        for (ServerLevel level : sink.server().getAllLevels()) {
            var location = level.dimension().location();
            if (new DimensionKey(location.getNamespace(), location.getPath()).equals(dimension)) {
                return level;
            }
        }
        return null;
    }
}
