package dev.voidcraft.bootstrap.lifesupport;

import dev.voidcraft.adapter.fabric.lifesupport.SpaceSuitItem;
import dev.voidcraft.adapter.fabric.lifesupport.SpaceSuitRegistrations;
import dev.voidcraft.adapter.fabric.space.SpaceDimension;
import dev.voidcraft.adapter.fabric.space.SpaceWeightless;
import dev.voidcraft.application.lifesupport.CrewAir;
import dev.voidcraft.application.lifesupport.WeightlessDriftCheck;
import dev.voidcraft.application.lifesupport.WeightlessPush;
import dev.voidcraft.bootstrap.engine.CrewedShips;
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
import java.util.function.Function;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.effect.MobEffectUtil;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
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
 * debt to the next suit worn, so moving or swapping suits can neither gain nor lose air. A sealed suit is breathed
 * from it in vacuum and wherever vanilla would drown its wearer, so the water never reaches them until it is empty.
 *
 * <p><b>Zero-g.</b> A player in space whom no artificial gravity holds is weightless: recorded in
 * {@link SpaceWeightless} for the mixins (no vanilla gravity on the server's copy, no flight kick, no
 * fall damage), and policed by {@link WeightlessDriftCheck} whenever they touch nothing.
 *
 * <p><b>The ion current's push</b> (Issue #38 slice 3, ADR-0109 D10) is applied here, in {@code police}, <i>after</i>
 * the drift check each tick and to exactly the players this hook has just decided are weightless, so there is one
 * rule for who is weightless and the push can never act on anyone the hook excludes (a spectator, a creative player,
 * a dead player, a rider, a swimmer). {@link WeightlessPush} does the step.
 *
 * <p>One player's failure is logged once and skips that player; it never stops the server.
 */
public final class CrewLifeSupportHook {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/life-support");

    /** How often a player's air is judged. Exposure still steps every tick. */
    static final int AIR_EVERY_TICKS = 4;

    /** The longest run of "not known yet" that is given the benefit of the doubt: ten seconds. */
    static final int UNKNOWN_GRACE_TICKS = 200;

    /** How far around a weightless player a block counts as something to push against. */
    private static final double DRIFT_CONTACT_MARGIN = 0.3;

    /**
     * How long after the last contact a weightless player still counts as touching: a push-off and
     * the packets around it can arrive bunched, and a review found contact read only on the one tick
     * could miss it.
     */
    private static final int CONTACT_MEMORY_TICKS = 10;

    /** Charges compartments for the oxygen breathed in them. */
    @FunctionalInterface
    public interface Respirator {

        /**
         * @param ship the ship
         * @param breaths each compartment and how many person-ticks of breathing it supplied
         */
        void respire(ShipKey ship, Map<CompartmentId, Integer> breaths);
    }

    private final CrewedShips ships;
    private final CrewAir air;
    private final Predicate<ServerPlayer> heldByGravity;
    private final Respirator respirator;
    private final Function<WorldPoint, WorldVector> acceleration;
    private final Map<UUID, Breath> breaths = new HashMap<>();
    private final Set<UUID> failedOnce = new HashSet<>();
    /** Person-ticks of oxygen owed by each compartment since it was last charged. */
    private final Map<ShipKey, Map<CompartmentId, Integer>> owed = new LinkedHashMap<>();
    private long ticks;

    /** One player's state between ticks. */
    private static final class Breath {
        ItemStack tankStack = ItemStack.EMPTY;
        final SuitTankLedger tank = new SuitTankLedger();
        CrewAir.Reading reading;
        int unknownRun;
        int shownAir = -1;
        final WeightlessDriftCheck drift = new WeightlessDriftCheck();
        final WeightlessPush push = new WeightlessPush();
        WorldPoint lastPosition;
        boolean lastWeightless;
        long lastContactTick = Long.MIN_VALUE / 2;
    }

    /**
     * @param ships the Ship API, for which hull carries a player
     * @param air which air a player breathes
     * @param heldByGravity whether a ship's artificial gravity holds a player to a deck
     * @param respirator charges compartments for oxygen breathed
     * @param acceleration what the ion currents push a weightless player at a position, in metres per tick per tick:
     *     zero outside every field
     */
    public CrewLifeSupportHook(CrewedShips ships, CrewAir air, Predicate<ServerPlayer> heldByGravity,
            Respirator respirator, Function<WorldPoint, WorldVector> acceleration) {
        this.acceleration = Objects.requireNonNull(acceleration, "acceleration");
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
                // The same exclusions the client applies: riders, elytra, flight, water and lava keep
                // vanilla, and a review found the server policing an honest boat passenger.
                boolean weightless = inSpace && !heldByGravity.test(player) && !player.isPassenger()
                        && !player.isFallFlying() && !player.getAbilities().flying
                        && !player.isInWater() && !player.isInLava();
                // Vacuum rules (breathe only from a ship's compartments) apply in space and on any planet surface
                // whose open air cannot be breathed (ADR-0176): Luna has none, Mars about 610 Pa of CO2.
                net.minecraft.resources.ResourceLocation level = player.level().dimension().location();
                boolean airless = inSpace || dev.voidcraft.model.planet.PlanetProfiles.bySurface(
                        new dev.voidcraft.model.space.DimensionKey(level.getNamespace(), level.getPath()))
                        .map(profile -> !profile.breathable()).orElse(false);
                if (judge || breath.reading == null) {
                    breath.reading = read(player, airless);
                    // Only real air ends the benefit of the doubt: a review found a vacuum reading
                    // between two unknown ones re-armed it, so bobbing out of a hull's bound once
                    // every ten seconds was endless air.
                    if (breath.reading.air() == CrewAir.Air.UNKNOWN) {
                        breath.unknownRun += AIR_EVERY_TICKS;
                    } else if (breath.reading.air() == CrewAir.Air.BREATHABLE) {
                        breath.unknownRun = 0;
                    }
                }
                boolean breathable = breath.reading.air() == CrewAir.Air.BREATHABLE
                        || (breath.reading.air() == CrewAir.Air.UNKNOWN && breath.unknownRun <= UNKNOWN_GRACE_TICKS);
                SpaceWeightless.record(player, weightless, !breathable);
                boolean underWater = breathable && player.isEyeInFluid(FluidTags.WATER);
                int refilled = breathe(player, breath, breathable, underWater);
                if (breath.reading.room().isPresent() && !underWater) {
                    // Breathing the room's air, and filling a tank from it, both take its oxygen.
                    owed.computeIfAbsent(breath.reading.ship().orElseThrow(), unused -> new HashMap<>())
                            .merge(breath.reading.room().get(), 1 + refilled, Integer::sum);
                }
                police(player, breath, weightless, server.getTickCount());
                failedOnce.remove(id);
            } catch (RuntimeException failure) {
                if (failedOnce.add(id)) {
                    LOGGER.error("Voidcraft life support skipped {} after a failure", player.getGameProfile().getName(),
                            failure);
                }
            }
        }
        if (judge) {
            for (Map.Entry<ShipKey, Map<CompartmentId, Integer>> ship : owed.entrySet()) {
                try {
                    respirator.respire(ship.getKey(), ship.getValue());
                } catch (RuntimeException failure) {
                    LOGGER.error("Voidcraft life support could not charge {} for its crew's oxygen", ship.getKey(),
                            failure);
                }
            }
            owed.clear();
        }
        for (UUID gone : new ArrayList<>(breaths.keySet())) {
            if (!online.contains(gone)) {
                Breath departed = breaths.remove(gone);
                if (departed != null) settle(departed);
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
        // A network close can race the end-of-tick sweep. Keep the tank and map on
        // the server thread, and never settle a new session for the same UUID.
        var server = player.serverLevel().getServer();
        if (server != null) {
            if (!server.isSameThread()) {
                server.execute(() -> disconnect(player));
                return;
            }
            var online = server.getPlayerList().getPlayer(player.getUUID());
            if (online != null && online != player) return;
        }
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

    /** Whether a submerged player needs the tank under the rules in {@code LivingEntity.baseTick}. */
    private static boolean needsAirUnderWater(ServerPlayer player) {
        return !MobEffectUtil.hasWaterBreathing(player)
                && !player.level().getBlockState(BlockPos.containing(player.getX(), player.getEyeY(), player.getZ()))
                        .is(Blocks.BUBBLE_COLUMN);
    }

    /** @return how many ticks of air the tank took from the room this tick */
    private int breathe(ServerPlayer player, Breath breath, boolean breathable, boolean underWater) {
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
        int before = breath.tank.tankTicks();
        // Water breathing and bubbles spare the tank but cannot fill it with air from the room.
        boolean needsTank = underWater && needsAirUnderWater(player);
        VacuumExposure.Step step = underWater ? breath.tank.underWater(sealed && needsTank)
                : breath.tank.breathe(breathable, sealed);
        int refilled = breathable && before != VacuumExposure.NO_TANK ? Math.max(0, step.tankTicks() - before) : 0;
        writeTo(breath.tankStack, breath.tank.dueWrite());
        boolean onTank = sealed && breath.tank.tankTicks() > 0 && (needsTank || !breathable);
        SpaceWeightless.recordTank(player, onTank);
        int shown = breathable && !onTank ? -1 : VacuumExposure.airSupply(
                sealed ? breath.tank.tankTicks() : VacuumExposure.NO_TANK, player.getMaxAirSupply());
        if (shown >= 0 && shown != breath.shownAir) {
            // Set only on change: the air-supply mixin holds vanilla's refill while in vacuum, and its drowning
            // while on the tank, so nothing else moves it and the bar costs an entity-data update only when it
            // changes.
            player.setAirSupply(shown);
        }
        breath.shownAir = shown;
        if (step.damage()) {
            SpaceSuitRegistrations.warnNoAir(player, sealed);
            player.hurt(player.damageSources().source(SpaceSuitRegistrations.VACUUM), VacuumExposure.DAMAGE);
        }
        return refilled;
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

    /**
     * The most a player can plausibly move in one tick, in metres: far past a ship under full thrust. A larger step
     * is a teleport, and what it moved is not a velocity.
     */
    static final double TELEPORT_STEP_METRES = 32.0;

    /**
     * What a weightless player's velocity is, from where they were last tick and where they are now.
     *
     * @param wasWeightless whether they were weightless last tick: a player who arrives from the overworld, or from
     *     a deck's artificial gravity, has no weightless step to read (their last position is somewhere else)
     * @param previous where they were last tick, if they were tracked
     * @param now where they are
     * @return the step in metres a tick, or empty when there is none to read: no weightless tick before it, or a step
     *     so large that it was a teleport (a {@code /tp}, {@code space go} or a turbolift), which must not be handed to
     *     the server as the player's velocity and sent to the client with the next knockback
     */
    static Optional<WorldVector> observedVelocity(boolean wasWeightless, WorldPoint previous, WorldPoint now) {
        if (!wasWeightless || previous == null) {
            return Optional.empty();
        }
        WorldVector step = now.minus(previous);
        double length = Math.sqrt(step.x() * step.x() + step.y() * step.y() + step.z() * step.z());
        return length > TELEPORT_STEP_METRES ? Optional.empty() : Optional.of(step);
    }

    /** ADR-0107 D6: a weightless player who touches nothing must be drifting. */
    private void police(ServerPlayer player, Breath breath, boolean weightless, long tick) {
        WorldPoint at = new WorldPoint(player.getX(), player.getY(), player.getZ());
        WorldPoint previous = breath.lastPosition;
        boolean wasWeightless = breath.lastWeightless;
        breath.lastPosition = at;
        breath.lastWeightless = weightless;
        if (!weightless) {
            // Held, or out of space: whatever line they had is over, and so is any push still expected back.
            breath.push.ownEcho(Optional.empty());
            breath.drift.observe(at, false, tick);
            return;
        }
        Optional<WorldVector> noted = SpaceWeightless.takeImpulse(player)
                .map(v -> new WorldVector(v.x, v.y, v.z));
        // The velocity the ion current's push sent last tick comes back here; it is already in the line, and giving
        // it to the check would restart the check's window every tick.
        boolean ownEcho = breath.push.ownEcho(noted);
        if (noted.isPresent() && !ownEcho) {
            breath.drift.impulse(at, noted.get(), tick);
        }
        Optional<WorldVector> moved = observedVelocity(wasWeightless, previous, at);
        if (moved.isPresent() && !player.hurtMarked) {
            // The server's copy of a weightless player's velocity is what they are actually doing:
            // vanilla's travel no longer runs for them, and a review found the stale value it left
            // being sent with the next knockback. Not while a hurt is about to be sent, which would
            // erase the knockback itself.
            player.setDeltaMovement(moved.get().x(), moved.get().y(), moved.get().z());
        }
        if (SpaceWeightless.touchesWorldBlock(player, DRIFT_CONTACT_MARGIN)
                || ships.touchesShip(player, DRIFT_CONTACT_MARGIN) || ships.shipCarrying(player).isPresent()) {
            breath.lastContactTick = tick;
        }
        boolean free = tick - breath.lastContactTick > CONTACT_MEMORY_TICKS;
        if (breath.drift.observe(at, free, tick) == WeightlessDriftCheck.Verdict.REWIND) {
            WorldPoint back = breath.drift.rewindTo();
            WorldVector line = breath.drift.referenceVelocity();
            if (SpaceWeightless.rewind(player, back.x(), back.y(), back.z(), line.x(), line.y(), line.z())) {
                breath.lastPosition = back;
                LOGGER.warn("Voidcraft rewound {}: weightless with nothing to push off, but not drifting",
                        player.getGameProfile().getName());
            }
            return;
        }
        push(player, breath, at, tick);
    }

    /**
     * ADR-0109 D10: the ion current's push, once, after the drift check. A velocity the server sets and marks hurt is
     * how vanilla sends one to a client, and the check was told about this one when {@link WeightlessPush} advanced
     * its line, so it is not read as a client deviation.
     */
    private void push(ServerPlayer player, Breath breath, WorldPoint at, long tick) {
        WorldVector field = acceleration.apply(at);
        if (field.x() == 0.0 && field.y() == 0.0 && field.z() == 0.0) {
            return;
        }
        net.minecraft.world.phys.Vec3 current = player.getDeltaMovement();
        Optional<WorldVector> told = breath.push.apply(breath.drift, field,
                new WorldVector(current.x, current.y, current.z), player.hurtMarked, tick);
        if (told.isPresent()) {
            WorldVector velocity = told.get();
            player.setDeltaMovement(velocity.x(), velocity.y(), velocity.z());
            player.hurtMarked = true;
        }
    }

    /** What a player breathes; a hull that is still loading around them is not known yet. */
    private CrewAir.Reading read(ServerPlayer player, boolean airless) {
        Optional<ShipHandle> aboard = aboard(player);
        if (airless && aboard.isEmpty() && ships.insidePendingShip(player)) {
            return new CrewAir.Reading(CrewAir.Air.UNKNOWN, Optional.empty(), Optional.empty());
        }
        return air.breathe(aboard, bodyOf(player), airless);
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
