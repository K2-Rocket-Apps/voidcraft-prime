package dev.voidcraft.adapter.fabric.personal;

import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.personal.PersonalEnergyMath;
import dev.voidcraft.model.personal.PersonalFireSetting;
import dev.voidcraft.model.personal.PersonalShotOutcome;
import dev.voidcraft.model.personal.PersonalShotRequest;
import dev.voidcraft.model.personal.PersonalWeaponState;
import dev.voidcraft.model.personal.PersonalWeaponTuning;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The server side of a handheld phaser (ADR-0149): every key the holder presses arrives here as intent, and the
 * server decides from its own copy of the weapon whether anything happens.
 *
 * <p><b>Firing.</b> A trigger is honoured only for a living, unstunned, non-spectating player holding a phaser in the
 * main hand, once a tick at most. The weapon's state is advanced and the shot paid for here, on the server thread, from
 * the stack's own data ({@link PersonalEnergyMath#fire}); the aim the client sent is used only within
 * {@link #AIM_TOLERANCE_DEGREES} of the rotation the server already holds for the player, and the server's own
 * rotation otherwise. The paid-for shot goes to the composition root's sink, which resolves it in P7.
 *
 * <p><b>Cutting.</b> A cutting beam fires a pulse each cycle while the client keeps it alive ({@link
 * #CUT_KEEPALIVE_TICKS}); a release, a lapse, a weapon change or a refusal ends it.
 *
 * <p><b>Cells.</b> A swap puts the installed cell, with its charge, into the inventory and installs the fullest cell
 * of the right family carried, only when that one holds more. Nothing is created: a cell's charge moves with it.
 */
public final class PersonalWeaponServer {

    /** How far the client's aim may differ from the server's own rotation and still be used. */
    public static final double AIM_TOLERANCE_DEGREES = 30.0;

    /** A cutting beam with no keep-alive for this long stops. */
    public static final long CUT_KEEPALIVE_TICKS = 10L;

    /** How far from a shot every client is told of it, in metres. */
    public static final double BROADCAST_RADIUS_METRES = 96.0;

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/personal");

    /** Whether every resolved shot is logged at INFO ({@code -Dvoidcraft.bridgeDiagnostics=true}). */
    static final boolean DIAGNOSTICS = Boolean.getBoolean("voidcraft.bridgeDiagnostics");

    /** Resolves paid-for shots; installed by the composition root for each server run. */
    @FunctionalInterface
    public interface ShotSink {
        /**
         * @param request a paid-for shot
         * @return false when it could not be queued
         */
        boolean submit(PersonalShotRequest request);
    }

    private static volatile ShotSink sink;
    private static volatile Predicate<ServerPlayer> stunned = player -> false;
    private static volatile BiPredicate<ServerPlayer, ServerPlayer> seesShooter = (viewer, shooter) -> true;
    private static final Map<UUID, Long> cutting = new HashMap<>();
    private static final Map<UUID, Long> lastTrigger = new HashMap<>();
    private static long sequence;

    private PersonalWeaponServer() {
    }

    /** Registers the action receiver and the cutting tick, once. */
    public static void register() {
        ServerPlayNetworking.registerGlobalReceiver(PersonalWeaponPackets.ACTION_CHANNEL,
                (server, player, handler, buf, responder) -> {
                    Optional<PersonalWeaponPackets.Action> action = PersonalWeaponPackets.readAction(buf);
                    action.ifPresent(value -> server.execute(() -> handle(server, player, value)));
                });
        ServerPlayNetworking.registerGlobalReceiver(AxSettings.CHANNEL, (server, player, handler, buf, responder) ->
                AxSettings.read(buf).ifPresent(profile -> server.execute(() -> AxServer.configure(player, profile))));
        ServerTickEvents.START_SERVER_TICK.register(server -> AxMetrics.start());
        ServerTickEvents.START_SERVER_TICK.register(PersonalWeaponServer::tickCutting);
    }

    /**
     * Installs this server run's sink and rules.
     *
     * @param shotSink where paid-for shots go
     * @param stunRule whether a player is stunned and can do nothing
     * @param visibility whether a viewer is told of a shooter's shots (a cloaked ship's crew are not seen from
     *     outside her)
     */
    public static void install(ShotSink shotSink, Predicate<ServerPlayer> stunRule,
            BiPredicate<ServerPlayer, ServerPlayer> visibility) {
        sink = Objects.requireNonNull(shotSink, "shotSink");
        stunned = Objects.requireNonNull(stunRule, "stunRule");
        seesShooter = Objects.requireNonNull(visibility, "visibility");
    }

    /** Forgets this server run. */
    public static void clear() {
        sink = null;
        stunned = player -> false;
        seesShooter = (viewer, shooter) -> true;
        synchronized (cutting) {
            cutting.clear();
        }
        lastTrigger.clear();
        AxServer.clear();
    }

    /**
     * Tells every client in range of a resolved shot, and the shooter what it hit.
     *
     * @param server the running server
     * @param outcome the outcome
     */
    public static void broadcast(MinecraftServer server, PersonalShotOutcome outcome) {
        if (AxServer.resolved(server, outcome)) {
            return;
        }
        PersonalShotRequest request = outcome.request();
        String line = String.format(java.util.Locale.ROOT,
                "PHASER shot #%d %s %s %d EU end=%s bodies=%d endpoint=%.2f %.2f %.2f submitted=%s ship=%s",
                request.sequence(), request.family(), request.setting(), request.shot().energyEu(), outcome.end(),
                outcome.bodies(), outcome.endpoint().x(), outcome.endpoint().y(), outcome.endpoint().z(),
                outcome.submitted(), outcome.shipEngineId().map(String::valueOf).orElse("-"));
        if (DIAGNOSTICS) {
            LOG.info(line);
        } else {
            LOG.debug(line);
        }
        ServerPlayer shooter = server.getPlayerList().getPlayer(request.shooter());
        PersonalWeaponPackets.Shot shot = new PersonalWeaponPackets.Shot(request.shooterEntityId(),
                request.family(), request.setting(), outcome.end(), outcome.bodies(), request.origin().x(),
                request.origin().y(), request.origin().z(), outcome.endpoint().x(), outcome.endpoint().y(),
                outcome.endpoint().z());
        double radius = BROADCAST_RADIUS_METRES * BROADCAST_RADIUS_METRES;
        for (ServerPlayer viewer : server.getPlayerList().getPlayers()) {
            if (!dimensionOf(viewer).equals(request.dimension())
                    || viewer.distanceToSqr(request.origin().x(), request.origin().y(), request.origin().z()) > radius
                    || !ServerPlayNetworking.canSend(viewer, PersonalWeaponPackets.SHOT_CHANNEL)) {
                continue;
            }
            if (shooter != null && viewer != shooter && !seesShooter.test(viewer, shooter)) {
                continue;
            }
            FriendlyByteBuf buf = PacketByteBufs.create();
            PersonalWeaponPackets.write(buf, shot);
            ServerPlayNetworking.send(viewer, PersonalWeaponPackets.SHOT_CHANNEL, buf);
        }
        if (shooter != null) {
            status(shooter, PersonalWeaponPackets.StatusKind.RESOLVED, outcome.end().wireCode());
        }
    }

    static void handle(MinecraftServer server, ServerPlayer player, PersonalWeaponPackets.Action action) {
        ItemStack stack = PhaserItem.weapon(player);
        if (!(stack.getItem() instanceof PhaserItem phaser) || !player.isAlive() || player.isSpectator()) {
            stopCutting(player);
            return;
        }
        if (stunned.test(player)) {
            stopCutting(player);
            status(player, PersonalWeaponPackets.StatusKind.STUNNED, 0);
            return;
        }
        long now = server.overworld().getGameTime();
        PersonalWeaponTuning tuning = phaser.tuning();
        if (PersonalCombatRegistrations.isAnnihilator(stack)) {
            stopCutting(player);
            boolean developer = stack.is(PersonalCombatRegistrations.ANNIHILATOR);
            if (developer && !player.hasPermissions(2)) {
                return;
            }
            if (!developer && action.kind() == PersonalWeaponPackets.Kind.SWAP_CELL) {
                swapCell(player, stack, phaser, now);
                return;
            }
            AxServer.handle(player, stack, action, now);
            return;
        }
        switch (action.kind()) {
            case FIRE -> trigger(server, player, stack, phaser, aimOf(player, action), now);
            case CUT_HOLD -> {
                PersonalWeaponState state = PersonalWeaponStacks.read(stack, tuning, now);
                if (state.setting().sustained()) {
                    boolean fresh;
                    synchronized (cutting) {
                        fresh = cutting.put(player.getUUID(), now) == null;
                    }
                    if (fresh) {
                        trigger(server, player, stack, phaser, aimOf(player, action), now);
                    }
                }
            }
            case CUT_RELEASE -> stopCutting(player);
            case SET_SETTING -> select(player, stack, tuning, PersonalFireSetting.fromWireCode(action.setting()), now);
            case CYCLE_SETTING -> {
                PersonalWeaponState state = PersonalWeaponStacks.read(stack, tuning, now);
                select(player, stack, tuning, tuning.cycle(state.setting(), action.step() == 0 ? 1 : action.step()),
                        now);
            }
            case SWAP_CELL -> swapCell(player, stack, phaser, now);
        }
    }

    private static void trigger(MinecraftServer server, ServerPlayer player, ItemStack stack, PhaserItem phaser,
            Vec3 aim, long now) {
        Long last = lastTrigger.get(player.getUUID());
        if (last != null && last == now) {
            return;
        }
        lastTrigger.put(player.getUUID(), now);
        ShotSink target = sink;
        if (target == null) {
            return;
        }
        PersonalWeaponTuning tuning = phaser.tuning();
        PersonalEnergyMath.Fire fire = PersonalEnergyMath.fire(PersonalWeaponStacks.read(stack, tuning, now),
                tuning, now);
        PersonalWeaponStacks.write(stack, fire.next());
        if (!fire.fired()) {
            if (fire.refusal().orElseThrow() != PersonalEnergyMath.Refusal.CYCLING) {
                stopCutting(player);
                status(player, PersonalWeaponPackets.StatusKind.REFUSED, fire.refusal().orElseThrow().ordinal());
            }
            return;
        }
        Vec3 eye = player.getEyePosition();
        PersonalShotRequest request = new PersonalShotRequest(player.getUUID(), player.getId(),
                Optional.of(new DamageProvenance(ActorKeys.fromUuid(player.getUUID()), Optional.empty(),
                        Optional.empty())),
                dimensionOf(player), new WorldPoint(eye.x, eye.y, eye.z), new WorldVector(aim.x, aim.y, aim.z),
                phaser.family(), fire.next().setting(), fire.shot().orElseThrow(), ++sequence);
        target.submit(request);
    }

    /** Called after the simulation phase, including P8 and the downstream invalidations. */
    public static void finishAxTick() {
        AxMetrics.end();
    }

    public static int axStride() {
        return AxMetrics.stride();
    }

    public static void reportAx(MinecraftServer server, dev.voidcraft.model.personal.AxReport report) {
        AxServer.report(server, report);
    }

    static boolean submitAx(PersonalShotRequest request) {
        return sink != null && sink.submit(request);
    }

    static long nextSequence() {
        return ++sequence;
    }

    static boolean visible(ServerPlayer viewer, ServerPlayer player) {
        return viewer == player || seesShooter.test(viewer, player);
    }

    static boolean canAct(ServerPlayer player, boolean developer) {
        return player.isAlive() && !player.isSpectator() && !stunned.test(player)
                && (!developer || player.hasPermissions(2));
    }

    private static void tickCutting(MinecraftServer server) {
        AxServer.tick(server);
        long now = server.overworld().getGameTime();
        // One trigger a tick per player: an entry older than this tick can never refuse anything again.
        lastTrigger.values().removeIf(tick -> tick < now);
        Map<UUID, Long> live;
        synchronized (cutting) {
            live = new HashMap<>(cutting);
        }
        for (Iterator<Map.Entry<UUID, Long>> it = live.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, Long> entry = it.next();
            ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
            ItemStack stack = player == null ? ItemStack.EMPTY : PhaserItem.weapon(player);
            if (player == null || now - entry.getValue() > CUT_KEEPALIVE_TICKS
                    || !(stack.getItem() instanceof PhaserItem phaser) || stunned.test(player)
                    || PersonalCombatRegistrations.isAnnihilator(stack)) {
                synchronized (cutting) {
                    cutting.remove(entry.getKey());
                }
                continue;
            }
            PersonalWeaponState state = PersonalWeaponStacks.read(stack, phaser.tuning(), now);
            if (!state.setting().sustained()) {
                stopCutting(player);
                continue;
            }
            if (state.cooldownUntilTick() <= now) {
                trigger(server, player, stack, phaser, player.getLookAngle(), now);
            }
        }
    }

    private static void select(ServerPlayer player, ItemStack stack, PersonalWeaponTuning tuning,
            PersonalFireSetting setting, long now) {
        if (tuning.shot(setting).isEmpty()) {
            return;
        }
        PersonalWeaponState state = PersonalEnergyMath.advance(PersonalWeaponStacks.read(stack, tuning, now), tuning,
                now);
        PersonalWeaponStacks.write(stack, state.withSetting(setting));
        if (!setting.sustained()) {
            stopCutting(player);
        }
        status(player, PersonalWeaponPackets.StatusKind.SETTING, setting.wireCode());
    }

    private static void swapCell(ServerPlayer player, ItemStack weapon, PhaserItem phaser, long now) {
        PersonalWeaponTuning tuning = phaser.tuning(weapon);
        PersonalWeaponState state = PersonalEnergyMath.advance(PersonalWeaponStacks.read(weapon, tuning, now), tuning,
                now);
        Inventory inventory = player.getInventory();
        int best = -1;
        long bestCharge = state.cellInstalled() ? state.cellMilli() : -1L;
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            ItemStack candidate = inventory.getItem(slot);
            if (candidate.getItem() instanceof EnergyCellItem cell && cell.family() == phaser.family()) {
                long charge = PersonalWeaponStacks.cellCharge(candidate, tuning);
                if (charge > bestCharge) {
                    best = slot;
                    bestCharge = charge;
                }
            }
        }
        if (best < 0) {
            status(player, PersonalWeaponPackets.StatusKind.NO_BETTER_CELL, 0);
            return;
        }
        ItemStack incoming = inventory.removeItem(best, 1);
        long incomingCharge = PersonalWeaponStacks.cellCharge(incoming, tuning);
        PersonalWeaponState next = state;
        if (state.cellInstalled()) {
            ItemStack outgoing = new ItemStack(PersonalCombatRegistrations.cellFor(phaser.family()));
            PersonalWeaponStacks.setCellCharge(outgoing, state.cellMilli());
            next = PersonalEnergyMath.removeCell(state, tuning, now);
            if (!inventory.add(outgoing)) {
                player.drop(outgoing, false);
            }
        }
        next = PersonalEnergyMath.insertCell(next, tuning, incomingCharge, now);
        PersonalWeaponStacks.write(weapon, next);
        stopCutting(player);
        status(player, PersonalWeaponPackets.StatusKind.CELL_SWAPPED, 0);
    }

    private static Vec3 aimOf(ServerPlayer player, PersonalWeaponPackets.Action action) {
        Vec3 server = player.getLookAngle();
        Vec3 claimed = Vec3.directionFromRotation(action.pitch(), action.yaw()).normalize();
        double cos = Math.max(-1.0, Math.min(1.0, server.dot(claimed)));
        return Math.toDegrees(Math.acos(cos)) <= AIM_TOLERANCE_DEGREES ? claimed : server.normalize();
    }

    private static void stopCutting(ServerPlayer player) {
        synchronized (cutting) {
            cutting.remove(player.getUUID());
        }
    }

    static void status(ServerPlayer player, PersonalWeaponPackets.StatusKind kind, int detail) {
        if (!ServerPlayNetworking.canSend(player, PersonalWeaponPackets.STATUS_CHANNEL)) {
            return;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        PersonalWeaponPackets.write(buf, new PersonalWeaponPackets.Status(kind, detail));
        ServerPlayNetworking.send(player, PersonalWeaponPackets.STATUS_CHANNEL, buf);
    }

    static DimensionKey dimensionOf(ServerPlayer player) {
        ResourceLocation id = player.level().dimension().location();
        return new DimensionKey(id.getNamespace(), id.getPath());
    }
}
