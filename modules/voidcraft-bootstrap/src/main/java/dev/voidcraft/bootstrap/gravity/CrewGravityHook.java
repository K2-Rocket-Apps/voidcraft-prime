package dev.voidcraft.bootstrap.gravity;

import dev.voidcraft.adapter.fabric.gravity.CrewGravityPacket;
import dev.voidcraft.adapter.vs.VsShipAdapter;
import dev.voidcraft.application.gravity.CrewGravityService;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import java.util.HashSet;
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
 * on change, recorded only once it has gone out ({@link CrewGravityLedger}). Fall distance is
 * cleared every tick, for players settled on a deck only. It runs on server ticks, not Voidcraft
 * ticks: players move at full speed under ADR-0059's slow motion, and so must the field that holds
 * them.
 */
public final class CrewGravityHook {

    /** How often, in server ticks, each player's membership is re-evaluated. */
    public static final int EVALUATE_EVERY_TICKS = 2;

    private final VsShipAdapter ships;
    private final CrewGravityService service;
    private final CrewGravityLedger ledger = new CrewGravityLedger();
    /**
     * Players let go by the field because they sat in a command seat, which holds them now. Their "weightless" is
     * owed, not lost: it is told when they stand up loose, and dropped if a field takes them as they stand.
     */
    private final Set<UUID> owedRelease = new HashSet<>();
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
                ledger.evaluated(id, shipHolding(player), wire(player));
                if (owedRelease.contains(id) && !seated(player)) {
                    owedRelease.remove(id);
                    if (!ledger.held(id)) {
                        CrewGravityPacket.announce(player, false);
                    }
                }
            }
            if (ledger.settled(id)) {
                player.resetFallDistance();
            }
        }
        ledger.retain(online);
        owedRelease.retainAll(online);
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
        Optional<Long> engineId = ships.engineIdFor(ship);
        if (engineId.isEmpty()) {
            // The next evaluation tells them whatever holds them where they now are.
            return;
        }
        ShipResult<ShipHandle> handle = ships.directory().resolve(ship);
        boolean heldThere = mayBeHeld(player) && handle.isAvailable()
                && service.heldAt(handle.orElseThrow(), feet);
        ledger.placed(player.getUUID(), engineId.get(), heldThere ? Optional.of(feet) : Optional.empty(),
                wire(player));
    }

    /**
     * Forgets a player who left, so a returning one is told their state afresh.
     *
     * @param player the player
     */
    public void disconnect(ServerPlayer player) {
        ledger.forget(player.getUUID());
        owedRelease.remove(player.getUUID());
    }

    /**
     * Whether a generator's field holds this player to a deck, as their client has been told.
     * ADR-0107: in voidcraft:space anyone it does not hold is weightless.
     *
     * @param player the player
     * @return whether they are held
     */
    public boolean holds(ServerPlayer player) {
        return ledger.settled(player.getUUID());
    }

    /** Whether the player rides a Voidcraft command seat, which holds them in its own frame. */
    private static boolean seated(ServerPlayer player) {
        return player.getVehicle() instanceof dev.voidcraft.adapter.fabric.seat.VoidcraftSeatEntity;
    }

    private CrewGravityLedger.Wire wire(ServerPlayer player) {
        return new CrewGravityLedger.Wire() {
            @Override
            public boolean send(CrewGravityPacket.Payload payload) {
                return CrewGravityPacket.send(player, payload);
            }

            @Override
            public void announce(boolean held) {
                // A pilot let go because a command seat holds them now is not weightless yet: the release is told
                // when they stand up loose (tick), not while they are strapped in.
                if (!held && seated(player)) {
                    owedRelease.add(player.getUUID());
                    return;
                }
                owedRelease.remove(player.getUUID());
                CrewGravityPacket.announce(player, held);
            }
        };
    }

    /** Whether anything about the player themself keeps a field from holding them. */
    private static boolean mayBeHeld(ServerPlayer player) {
        return !player.isSpectator() && !player.isPassenger() && !player.isSleeping() && !player.isFallFlying();
    }

    private Optional<Long> shipHolding(ServerPlayer player) {
        if (!mayBeHeld(player)) {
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
