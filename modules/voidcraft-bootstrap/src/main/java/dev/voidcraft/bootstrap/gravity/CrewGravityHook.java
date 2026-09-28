package dev.voidcraft.bootstrap.gravity;

import dev.voidcraft.adapter.fabric.gravity.CrewGravityPacket;
import dev.voidcraft.adapter.vs.VsShipAdapter;
import dev.voidcraft.application.gravity.CrewGravityService;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Composition-root bridge from ADR-0079's artificial gravity to each player's client.
 *
 * <p>The rule is {@link CrewGravityService}'s. What this owns is what needs a server: which players
 * are online, which ship each is aboard ({@link VsShipAdapter#shipCarrying}), which engine id their
 * client knows that ship by, and the one server-side effect of the field, which is that ship motion
 * never deals fall damage to anyone it holds.
 *
 * <p><b>Cadence and cost.</b> Membership is re-evaluated every {@value #EVALUATE_EVERY_TICKS} server
 * ticks, one aboard lookup and one {@link CrewGravityService#held} per online player, and sent only
 * on change. Fall distance is cleared every tick, for held players only. It runs on server ticks,
 * not Voidcraft ticks: players move at full speed under ADR-0059's slow motion, and so must the
 * field that holds them.
 */
public final class CrewGravityHook {

    /** How often, in server ticks, each player's membership is re-evaluated. */
    public static final int EVALUATE_EVERY_TICKS = 2;

    private final VsShipAdapter ships;
    private final CrewGravityService service;
    private final Map<UUID, Long> held = new HashMap<>();
    private long ticks;

    /**
     * @param ships the Valkyrien Skies adapter, for the aboard lookup and engine ids
     * @param service the gravity rule
     */
    public CrewGravityHook(VsShipAdapter ships, CrewGravityService service) {
        this.ships = Objects.requireNonNull(ships, "ships");
        this.service = Objects.requireNonNull(service, "service");
    }

    /**
     * One server tick.
     *
     * @param server the server
     */
    public void tick(MinecraftServer server) {
        ticks++;
        boolean evaluate = ticks % EVALUATE_EVERY_TICKS == 0;
        Set<UUID> online = new HashSet<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            UUID id = player.getUUID();
            online.add(id);
            if (evaluate) {
                update(player, id, shipHolding(player));
            }
            if (held.containsKey(id)) {
                player.resetFallDistance();
            }
        }
        held.keySet().retainAll(online);
    }

    /**
     * The server has just put a player's feet at a point of a ship's own frame (a turbolift
     * arrival). When her field holds them there, their client is told that point along with their
     * state, so it lands them on it rather than on the world point the move named, which a ship
     * under way has already carried her deck past.
     *
     * @param player the player moved
     * @param ship the ship they were put aboard
     * @param feet where their feet were put, in her own frame
     */
    public void placed(ServerPlayer player, ShipKey ship, ModelPoint feet) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(feet, "feet");
        ShipResult<ShipHandle> handle = ships.directory().resolve(ship);
        Optional<Long> engineId = ships.engineIdFor(ship);
        if (!handle.isAvailable() || engineId.isEmpty() || !service.heldAt(handle.orElseThrow(), feet)) {
            // The next evaluation tells them whatever holds them where they now are.
            return;
        }
        Long before = held.put(player.getUUID(), engineId.get());
        CrewGravityPacket.send(player, new CrewGravityPacket.Payload(true, engineId.get(), Optional.of(feet)));
        if (before == null) {
            CrewGravityPacket.announce(player, true);
        }
    }

    /**
     * Forgets a player who left, so a returning one is told their state afresh.
     *
     * @param player the player
     */
    public void disconnect(ServerPlayer player) {
        held.remove(player.getUUID());
    }

    private void update(ServerPlayer player, UUID id, Optional<Long> now) {
        Long before = held.get(id);
        if (Objects.equals(before, now.orElse(null))) {
            return;
        }
        if (now.isPresent()) {
            held.put(id, now.get());
            CrewGravityPacket.send(player, new CrewGravityPacket.Payload(true, now.get()));
            if (before == null) {
                CrewGravityPacket.announce(player, true);
            }
        } else {
            held.remove(id);
            CrewGravityPacket.send(player, CrewGravityPacket.Payload.RELEASED);
            CrewGravityPacket.announce(player, false);
        }
    }

    private Optional<Long> shipHolding(ServerPlayer player) {
        if (player.isSpectator() || player.isPassenger() || player.isSleeping() || player.isFallFlying()) {
            return Optional.empty();
        }
        Optional<ShipKey> aboard = ships.shipCarrying(player);
        if (aboard.isEmpty()) {
            return Optional.empty();
        }
        ShipResult<ShipHandle> handle = ships.directory().resolve(aboard.get());
        if (!handle.isAvailable()) {
            return Optional.empty();
        }
        WorldPoint eye = new WorldPoint(player.getX(), player.getEyeY(), player.getZ());
        if (!service.held(handle.orElseThrow(), eye, player.getEyeHeight())) {
            return Optional.empty();
        }
        return ships.engineIdFor(aboard.get());
    }
}
