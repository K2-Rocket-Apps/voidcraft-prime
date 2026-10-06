package dev.voidcraft.bootstrap.lifesupport;

import dev.voidcraft.adapter.fabric.lifesupport.SpaceSuitItem;
import dev.voidcraft.adapter.fabric.lifesupport.SpaceSuitRegistrations;
import dev.voidcraft.adapter.fabric.space.SpaceDimension;
import dev.voidcraft.adapter.fabric.space.SpaceWeightless;
import dev.voidcraft.adapter.vs.VsShipAdapter;
import dev.voidcraft.application.lifesupport.CrewAir;
import dev.voidcraft.application.lifesupport.WeightlessDriftCheck;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.lifesupport.SuitTankLedger;
import dev.voidcraft.model.lifesupport.VacuumExposure;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * ADR-0107 on the server: every player's air, their suit's tank, the oxygen they breathe out of a
 * compartment, and the server's half of zero-g.
 *
 * <p><b>Air.</b> Every {@value #AIR_EVERY_TICKS} ticks, for each survival or adventure player, it asks
 * {@link CrewAir} what they breathe from the cells their body overlaps (only voidcraft:space has no
 * air). A hull whose rooms are not known yet is breathable for at most {@value #UNKNOWN_GRACE_TICKS}
 * ticks in a row, so a ship that has just loaded does not kill its crew and one that never
 * classifies is not free air. Players breathing a compartment's air are charged its oxygen
 * ({@link Respirator}). Between evaluations the last answer stands; {@link VacuumExposure} steps
 * every tick.
 *
 * <p><b>The tank</b> lives on the suit's chest item; {@link SuitTankLedger} holds its level here,
 * writes it to the item once a second and at every transition, and carries air not yet written as a
 * debt to the next suit worn, so moving or swapping suits can neither gain nor lose air.
 *
 * <p><b>Zero-g.</b> A player in space whom no artificial gravity holds is weightless: recorded in
 * {@link SpaceWeightless} for the mixins (no vanilla gravity on the server's copy, no flight kick, no
 * fall damage), and policed by {@link WeightlessDriftCheck} whenever they touch nothing.
 *
 * <p>One player's failure is logged once and skips that player; it never stops the server.
 */
public final class CrewLifeSupportHook {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/life-support");

    /** How often a player's air is judged. Exposure still steps every tick. */
    static final int AIR_EVERY_TICKS = 4;

    /** The longest run of "not known yet" that is given the benefit of the doubt: ten seconds. */
    static final int UNKNOWN_GRACE_TICKS = 200;

    /** How far around a weightless player a world block counts as something to push against. */
    private static final double DRIFT_CONTACT_MARGIN = 0.3;

    /** Charges compartments for the oxygen breathed in them. */
    @FunctionalInterface
    public interface Respirator {

        /**
         * @param ship the ship
         * @param breaths each compartment and how many person-ticks of breathing it supplied
         */
        void respire(ShipKey ship, Map<CompartmentId, Integer> breaths);
    }

    private final VsShipAdapter ships;
    private final CrewAir air;
    private final Predicate<ServerPlayer> heldByGravity;
    private final Respirator respirator;
    private final Map<UUID, Breath> breaths = new HashMap<>();
    private final Set<UUID> failedOnce = new HashSet<>();
    private long ticks;

    /** One player's state between ticks. */
    private static final class Breath {
        ItemStack tankStack = ItemStack.EMPTY;
        final SuitTankLedger tank = new SuitTankLedger();
        CrewAir.Reading reading;
        int unknownRun;
        int shownAir = -1;
        final WeightlessDriftCheck drift = new WeightlessDriftCheck();
    }

    /**
     * @param ships the Ship API, for which hull carries a player
     * @param air which air a player breathes
     * @param heldByGravity whether a ship's artificial gravity holds a player to a deck
     * @param respirator charges compartments for oxygen breathed
     */
    public CrewLifeSupportHook(VsShipAdapter ships, CrewAir air, Predicate<ServerPlayer> heldByGravity,
            Respirator respirator) {
        this.ships = Objects.requireNonNull(ships, "ships");
        this.air = Objects.requireNonNull(air, "air");
        this.heldByGravity = Objects.requireNonNull(heldByGravity, "heldByGravity");
        this.respirator = Objects.requireNonNull(respirator, "respirator");
    }

    /**
     * One server tick, every tick, ahead of ADR-0059's slow-motion gate: breathing does not slow
     * down for a developer's timescale any more than walking does.
     *
     * @param server the server
     */
    public void tick(MinecraftServer server) {
        ticks++;
        boolean judge = ticks % AIR_EVERY_TICKS == 0;
        Map<ShipKey, Map<CompartmentId, Integer>> breathing = new LinkedHashMap<>();
        Set<UUID> online = new HashSet<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            UUID id = player.getUUID();
            online.add(id);
            try {
                if (player.isSpectator() || player.isCreative() || player.isRemoved() || !player.isAlive()) {
                    Breath idle = breaths.remove(id);
                    if (idle != null) {
                        settle(idle);
                    }
                    SpaceWeightless.forget(id);
                    continue;
                }
                Breath breath = breaths.computeIfAbsent(id, unused -> new Breath());
                boolean inSpace = player.level().dimension().equals(SpaceDimension.LEVEL);
                boolean weightless = inSpace && !heldByGravity.test(player);
                if (judge || breath.reading == null) {
                    breath.reading = air.breathe(aboard(player), bodyOf(player), inSpace);
                    breath.unknownRun = breath.reading.air() == CrewAir.Air.UNKNOWN
                            ? breath.unknownRun + AIR_EVERY_TICKS : 0;
                    if (breath.reading.room().isPresent()) {
                        breathing.computeIfAbsent(breath.reading.ship().orElseThrow(), unused -> new HashMap<>())
                                .merge(breath.reading.room().get(), AIR_EVERY_TICKS, Integer::sum);
                    }
                }
                boolean breathable = breath.reading.air() == CrewAir.Air.BREATHABLE
                        || (breath.reading.air() == CrewAir.Air.UNKNOWN && breath.unknownRun <= UNKNOWN_GRACE_TICKS);
                SpaceWeightless.record(player, weightless, !breathable);
                breathe(player, breath, breathable);
                if (weightless) {
                    police(player, breath, server.getTickCount());
                }
                failedOnce.remove(id);
            } catch (RuntimeException failure) {
                if (failedOnce.add(id)) {
                    LOGGER.error("Voidcraft life support skipped {} after a failure", player.getGameProfile().getName(),
                            failure);
                }
            }
        }
        for (Map.Entry<ShipKey, Map<CompartmentId, Integer>> ship : breathing.entrySet()) {
            try {
                respirator.respire(ship.getKey(), ship.getValue());
            } catch (RuntimeException failure) {
                LOGGER.error("Voidcraft life support could not charge {} for its crew's oxygen", ship.getKey(),
                        failure);
            }
        }
        for (UUID gone : new ArrayList<>(breaths.keySet())) {
            if (!online.contains(gone)) {
                settle(breaths.remove(gone));
                SpaceWeightless.forget(gone);
            }
        }
        failedOnce.retainAll(online);
    }

    /**
     * A player disconnected: their tank level is written to the suit they are wearing.
     *
     * @param player the player
     */
    public void disconnect(ServerPlayer player) {
        Breath breath = breaths.remove(player.getUUID());
        if (breath != null) {
            settle(breath);
        }
        SpaceWeightless.forget(player.getUUID());
    }

    /** The server is stopping: every tracked tank is written to its suit before players are saved. */
    public void flushAll() {
        breaths.values().forEach(CrewLifeSupportHook::settle);
        SpaceWeightless.clear();
    }

    private void breathe(ServerPlayer player, Breath breath, boolean breathable) {
        ItemStack chest = SpaceSuitRegistrations.wornTank(player).orElse(ItemStack.EMPTY);
        if (chest != breath.tankStack) {
            // A stack emptied by a move was copied away with its last written level; SuitTankLedger
            // carries what it was not told as a debt to the next suit worn.
            boolean live = !breath.tankStack.isEmpty();
            if (live) {
                writeTo(breath.tankStack, breath.tank.writeTo());
            }
            breath.tankStack = chest;
            writeTo(chest, breath.tank.wear(live,
                    chest.isEmpty() ? VacuumExposure.NO_TANK : SpaceSuitItem.tankTicks(chest)));
        }
        boolean sealed = SpaceSuitRegistrations.isSealed(player);
        VacuumExposure.Step step = breath.tank.breathe(breathable, sealed);
        writeTo(breath.tankStack, breath.tank.dueWrite());
        int shown = breathable ? -1 : VacuumExposure.airSupply(
                sealed ? breath.tank.tankTicks() : VacuumExposure.NO_TANK, player.getMaxAirSupply());
        if (shown >= 0 && shown != breath.shownAir) {
            // Set only on change: the air-supply mixin holds vanilla's refill while in vacuum, so
            // nothing else moves it and the bar costs an entity-data update only when it changes.
            player.setAirSupply(shown);
        }
        breath.shownAir = shown;
        if (step.damage()) {
            SpaceSuitRegistrations.warnNoAir(player, sealed);
            player.hurt(player.damageSources().source(SpaceSuitRegistrations.VACUUM), VacuumExposure.DAMAGE);
        }
    }

    private static void writeTo(ItemStack stack, OptionalInt level) {
        if (level.isPresent() && !stack.isEmpty()) {
            SpaceSuitItem.setTankTicks(stack, level.getAsInt());
        }
    }

    /** A player stops being tracked: write what can be written. */
    private static void settle(Breath breath) {
        if (!breath.tankStack.isEmpty()) {
            writeTo(breath.tankStack, breath.tank.writeTo());
        }
    }

    /** ADR-0107 D6: a weightless player who touches nothing must be drifting. */
    private void police(ServerPlayer player, Breath breath, long tick) {
        boolean pushedLegitimately = player.hurtTime > 0 || player.invulnerableTime > 0;
        boolean touching = SpaceWeightless.touchesWorldBlock(player, DRIFT_CONTACT_MARGIN)
                || ships.shipCarrying(player).isPresent();
        WorldPoint at = new WorldPoint(player.getX(), player.getY(), player.getZ());
        if (breath.drift.observe(at, !touching && !pushedLegitimately, tick)
                == WeightlessDriftCheck.Verdict.REWIND) {
            WorldPoint back = breath.drift.rewindTo();
            WorldVector line = breath.drift.referenceVelocity();
            LOGGER.warn("Voidcraft rewound {}: weightless with nothing to push off, but not drifting",
                    player.getGameProfile().getName());
            SpaceWeightless.rewind(player, back.x(), back.y(), back.z(), line.x(), line.y(), line.z());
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

    /** The eye and the box's corners at head and knee height: every cell the body is in. */
    private static List<WorldPoint> bodyOf(ServerPlayer player) {
        AABB box = player.getBoundingBox().deflate(0.05);
        List<WorldPoint> points = new ArrayList<>(9);
        points.add(new WorldPoint(player.getX(), player.getEyeY(), player.getZ()));
        for (double y : new double[] {player.getEyeY(), box.minY + 0.4}) {
            points.add(new WorldPoint(box.minX, y, box.minZ));
            points.add(new WorldPoint(box.minX, y, box.maxZ));
            points.add(new WorldPoint(box.maxX, y, box.minZ));
            points.add(new WorldPoint(box.maxX, y, box.maxZ));
        }
        return points;
    }
}
