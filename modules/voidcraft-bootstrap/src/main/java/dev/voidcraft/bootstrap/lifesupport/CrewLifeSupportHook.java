package dev.voidcraft.bootstrap.lifesupport;

import dev.voidcraft.adapter.fabric.lifesupport.SpaceSuitItem;
import dev.voidcraft.adapter.fabric.lifesupport.SpaceSuitRegistrations;
import dev.voidcraft.adapter.fabric.space.SpaceDimension;
import dev.voidcraft.adapter.vs.VsShipAdapter;
import dev.voidcraft.application.lifesupport.CrewAir;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.lifesupport.VacuumExposure;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/**
 * ADR-0107 on the server: every player's air, every tick, and the server's half of zero-g.
 *
 * <p>For each survival or adventure player it asks {@link CrewAir} whether they can breathe where
 * their head is, steps {@link VacuumExposure} with whether their suit is sealed and what its tank
 * holds, and applies what that decides: vacuum damage, the tank's new level, and the air-bubble
 * bar that shows the tank. Creative and spectator players are left alone, as vanilla leaves them
 * alone underwater.
 *
 * <p><b>The tank's authoritative level is held here and written to the suit every second</b>, not
 * every tick: a stack whose tag changes is re-sent to its owner, and twenty item updates a second
 * per player would be traffic for a number that moves by one. It is also written whenever the
 * player's state flips between air and vacuum, and whenever the worn chest stack changes — a suit
 * taken off is a different stack next tick, read afresh from its own tag.
 *
 * <p><b>Zero-g's server half</b> is only bookkeeping: a weightless player's fall distance is reset
 * every tick, so drifting into a hull is not a fall. Their movement is their client's
 * ({@code WeightlessClient}); the "Flying is not enabled" kick is suppressed in the space dimension
 * by a mixin.
 */
public final class CrewLifeSupportHook {

    private static final int FLUSH_EVERY_TICKS = 20;

    private final VsShipAdapter ships;
    private final CrewAir air;
    private final Predicate<ServerPlayer> heldByGravity;
    private final Map<UUID, Breath> breaths = new HashMap<>();

    /** One player's state between ticks. */
    private static final class Breath {
        ItemStack tankStack = ItemStack.EMPTY;
        int tankTicks = VacuumExposure.NO_TANK;
        int exposedTicks;
        int sinceFlush;
        boolean lastBreathable = true;
        boolean showingTank;
    }

    /**
     * @param ships the Ship API, for which hull carries a player
     * @param air which air a player breathes
     * @param heldByGravity whether a ship's artificial gravity holds a player to a deck
     */
    public CrewLifeSupportHook(VsShipAdapter ships, CrewAir air, Predicate<ServerPlayer> heldByGravity) {
        this.ships = Objects.requireNonNull(ships, "ships");
        this.air = Objects.requireNonNull(air, "air");
        this.heldByGravity = Objects.requireNonNull(heldByGravity, "heldByGravity");
    }

    /**
     * One server tick, every tick, ahead of ADR-0059's slow-motion gate: breathing does not slow
     * down for a developer's timescale any more than walking does.
     *
     * @param server the server
     */
    public void tick(MinecraftServer server) {
        Set<UUID> online = new HashSet<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            UUID id = player.getUUID();
            online.add(id);
            if (player.isSpectator() || player.isCreative() || player.isRemoved() || !player.isAlive()) {
                Breath idle = breaths.remove(id);
                if (idle != null) {
                    flush(idle);
                }
                continue;
            }
            boolean inSpace = player.level().dimension().equals(SpaceDimension.LEVEL);
            if (inSpace && !heldByGravity.test(player)) {
                player.resetFallDistance();
            }
            breathe(player, inSpace, breaths.computeIfAbsent(id, unused -> new Breath()));
        }
        breaths.keySet().retainAll(online);
    }

    /**
     * A player disconnected: their tank level is written to the suit they are wearing.
     *
     * @param player the player
     */
    public void disconnect(ServerPlayer player) {
        Breath breath = breaths.remove(player.getUUID());
        if (breath != null) {
            flush(breath);
        }
    }

    /**
     * The server is stopping: every tracked tank is written to its suit before players are saved.
     */
    public void flushAll() {
        breaths.values().forEach(CrewLifeSupportHook::flush);
    }

    private void breathe(ServerPlayer player, boolean inSpace, Breath breath) {
        ItemStack chest = SpaceSuitRegistrations.wornTank(player).orElse(ItemStack.EMPTY);
        if (chest != breath.tankStack) {
            flush(breath);
            breath.tankStack = chest;
            breath.tankTicks = chest.isEmpty() ? VacuumExposure.NO_TANK : SpaceSuitItem.tankTicks(chest);
            breath.sinceFlush = 0;
        }
        boolean breathable = air.breathable(aboard(player),
                new WorldPoint(player.getX(), player.getEyeY(), player.getZ()), inSpace);
        boolean sealed = SpaceSuitRegistrations.isSealed(player);
        VacuumExposure.Step step = VacuumExposure.step(breathable, sealed, breath.tankTicks, breath.exposedTicks);
        boolean flipped = breathable != breath.lastBreathable;
        boolean tankChanged = step.tankTicks() != breath.tankTicks;
        breath.tankTicks = step.tankTicks();
        breath.exposedTicks = step.exposedTicks();
        breath.lastBreathable = breathable;
        if (tankChanged) {
            breath.sinceFlush++;
            if (flipped || breath.sinceFlush >= FLUSH_EVERY_TICKS
                    || breath.tankTicks == 0 || breath.tankTicks == VacuumExposure.TANK_CAPACITY_TICKS) {
                flush(breath);
            }
        } else if (flipped) {
            flush(breath);
        }
        if (!breathable) {
            player.setAirSupply(VacuumExposure.airSupply(sealed ? breath.tankTicks : VacuumExposure.NO_TANK,
                    player.getMaxAirSupply()));
            breath.showingTank = true;
        } else if (breath.showingTank) {
            // Back in air: vanilla refills the bar from here, as it does after surfacing.
            breath.showingTank = false;
        }
        if (step.damage()) {
            SpaceSuitRegistrations.warnNoAir(player, sealed);
            player.hurt(player.damageSources().source(SpaceSuitRegistrations.VACUUM), VacuumExposure.DAMAGE);
        }
    }

    private Optional<ShipHandle> aboard(ServerPlayer player) {
        Optional<ShipKey> ship = ships.shipCarrying(player);
        if (ship.isEmpty()) {
            return Optional.empty();
        }
        ShipResult<ShipHandle> handle = ships.directory().resolve(ship.get());
        return handle.isAvailable() ? Optional.of(handle.orElseThrow()) : Optional.empty();
    }

    private static void flush(Breath breath) {
        if (!breath.tankStack.isEmpty() && breath.tankTicks != VacuumExposure.NO_TANK
                && SpaceSuitItem.tankTicks(breath.tankStack) != breath.tankTicks) {
            SpaceSuitItem.setTankTicks(breath.tankStack, breath.tankTicks);
        }
        breath.sinceFlush = 0;
    }
}
