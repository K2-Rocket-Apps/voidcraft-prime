package dev.voidcraft.bootstrap.presentation;

import dev.voidcraft.adapter.fabric.collision.CollisionEventNetworking;
import dev.voidcraft.bootstrap.engine.ReplicatedShips;
import dev.voidcraft.contract.collision.CollisionEventWire;
import dev.voidcraft.domain.collision.CollisionCueBook;
import dev.voidcraft.model.collision.CollisionCue;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiPredicate;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Issue #683 (E1): sends each tick's committed collision cues on {@code voidcraft:collision_event} to the players who
 * could see them happen: in the ship's dimension, within {@link #RANGE_METRES} of the anchor, and not kept from her
 * by her stealth field unless they are aboard (the same rule as ADR-0148's hull field events). At most
 * {@link CollisionEventWire#MAX_EVENTS} cues go to one player in one tick; the rest are counted and dropped, which
 * changes nothing but what is drawn. Nothing is replayed to a late joiner: the world already shows the damage.
 */
public final class CollisionEventProjection {
    /** How far from a cue's anchor a player is told of it. */
    public static final double RANGE_METRES = 160;

    private final MinecraftServer server;
    private final ReplicatedShips ships;
    private final CollisionCueBook book;
    private final BiPredicate<ShipKey, UUID> hidden;
    private long sent;
    private long bytes;
    private long overflow;
    private long unplaced;

    /**
     * @param server the server
     * @param ships the ship adapter, for frames and client-facing ids
     * @param book the cues the crash drivers commit into
     * @param hidden whether a ship is hidden from a player (stealthed and they are not aboard)
     */
    public CollisionEventProjection(MinecraftServer server, ReplicatedShips ships, CollisionCueBook book,
            BiPredicate<ShipKey, UUID> hidden) {
        this.server = Objects.requireNonNull(server, "server");
        this.ships = Objects.requireNonNull(ships, "ships");
        this.book = Objects.requireNonNull(book, "book");
        this.hidden = Objects.requireNonNull(hidden, "hidden");
    }

    /** One tick: drain the book and send each player their batch. */
    public void tick() {
        List<CollisionCue> cues = book.drain();
        if (cues.isEmpty()) {
            return;
        }
        Map<ShipKey, Placed> placed = new HashMap<>();
        Map<UUID, List<dev.voidcraft.contract.collision.CollisionEventProjection>> batches = new HashMap<>();
        Map<UUID, ServerPlayer> recipients = new HashMap<>();
        double range = RANGE_METRES * RANGE_METRES;
        for (CollisionCue cue : cues) {
            Placed where = placed.computeIfAbsent(cue.ship(), this::place);
            if (where == null) {
                unplaced++;
                continue;
            }
            WorldPoint at = where.frame().toWorld(cue.anchor());
            String dimension = where.frame().dimension().namespace() + ":" + where.frame().dimension().path();
            var event = dev.voidcraft.contract.collision.CollisionEventProjection.of(where.engineId(), cue);
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                if (!player.level().dimension().location().toString().equals(dimension)) {
                    continue;
                }
                double dx = player.getX() - at.x();
                double dy = player.getY() - at.y();
                double dz = player.getZ() - at.z();
                if (dx * dx + dy * dy + dz * dz > range || hidden.test(cue.ship(), player.getUUID())) {
                    continue;
                }
                var batch = batches.computeIfAbsent(player.getUUID(), id -> new ArrayList<>());
                if (batch.size() >= CollisionEventWire.MAX_EVENTS) {
                    overflow++;
                    continue;
                }
                batch.add(event);
                recipients.put(player.getUUID(), player);
            }
        }
        for (var entry : batches.entrySet()) {
            byte[] encoded = CollisionEventWire.encode(entry.getValue());
            if (CollisionEventNetworking.send(recipients.get(entry.getKey()), encoded)) {
                sent += entry.getValue().size();
                bytes += encoded.length;
            }
        }
    }

    /** @return the book's counters and what was sent, for {@code collision stats} */
    public String describe() {
        return book.describe() + "; sent=" + sent + " bytes=" + bytes + " overflow=" + overflow + " unplaced="
                + unplaced;
    }

    private Placed place(ShipKey ship) {
        var handle = ships.directory().resolve(ship);
        if (!handle.isAvailable()) {
            return null;
        }
        ShipHandle resolved = handle.orElseThrow();
        var frame = ships.state().frameOf(resolved);
        var engineId = ships.engineIdFor(ship);
        if (!frame.isAvailable() || engineId.isEmpty()) {
            return null;
        }
        return new Placed(frame.orElseThrow(), engineId.orElseThrow());
    }

    private record Placed(ShipFrame frame, long engineId) { }
}
