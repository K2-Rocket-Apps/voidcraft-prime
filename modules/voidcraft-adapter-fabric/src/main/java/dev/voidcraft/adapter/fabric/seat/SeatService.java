package dev.voidcraft.adapter.fabric.seat;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.BridgeStationBridge;
import dev.voidcraft.adapter.fabric.bridge.HelmManeuvers;
import dev.voidcraft.adapter.fabric.bridge.HelmNavKeys;
import dev.voidcraft.adapter.fabric.bridge.SeatPages;
import dev.voidcraft.application.seat.SeatGateway;
import dev.voidcraft.application.seat.SeatStand;
import dev.voidcraft.application.station.PhysicalStationHost;
import dev.voidcraft.contract.seat.SeatCodec;
import dev.voidcraft.contract.seat.SeatCommand;
import dev.voidcraft.contract.seat.SeatStatusProjection;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.helm.AssistFlags;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.time.TickStamp;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Who is sitting in which chair on this server, and every way they stop (ADR-0129).
 *
 * <p>It runs on the server thread only. It holds one entry per seated player, so it costs nothing while nobody
 * sits, and it never scans entities or ships: every check per tick is about a player already in its map.
 *
 * <p><b>Standing up is never refused</b> (ADR-0129 D6). {@link SeatCommand.Stand} and {@link SeatCommand.Release}
 * are the seat's own lifecycle, handled here before any rate limit and never sent through the station pipeline,
 * so no ship state — power, a lease, the ship's condition or combat status, air, gravity — can hold a player in a
 * chair. And because a player whose client cannot send them at all must still be able to get up, holding the sneak
 * key for {@link #FAILSAFE_TICKS} ticks stands them up too, read from the vanilla sneak state the server already
 * receives.
 *
 * <p>Every other request is a ship command, answered by the chair's own block entity through the same station
 * pipeline a console's key goes through.
 */
public final class SeatService {

    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("voidcraft/seat");
    /** {@code -Dvoidcraft.bridgeDiagnostics=true} raises the seat's per-command lines from DEBUG to INFO. */
    private static final boolean VERBOSE = Boolean.getBoolean("voidcraft.bridgeDiagnostics");

    /** How long the sneak key must be held to stand up without the seat channel: two seconds. */
    public static final int FAILSAFE_TICKS = 40;
    /** The least ticks between two status sends to one occupant, the bridge readout's own cadence. */
    public static final int STATUS_INTERVAL_TICKS = 4;
    /** The most ship commands one occupant's client may send in a second; stand and release are never counted. */
    public static final int COMMANDS_PER_SECOND = 40;
    /**
     * The most release requests answered in a second. Releasing is never refused, but each one is answered on the
     * action bar, and a client sending them without end must not be answered without end. Stand needs no allowance:
     * once the player is up there is nothing left for it to do.
     */
    public static final int RELEASES_PER_SECOND = 4;

    private static final SeatCodec CODEC = new SeatCodec();
    private static final Map<UUID, Seated> SEATED = new HashMap<>();

    private SeatService() {
    }

    /** One seated player. */
    private static final class Seated {
        final UUID seat;
        final ResourceKey<Level> level;
        final BlockPos chair;
        final Optional<StationId> station;
        int shiftTicks;
        final SeatRateLimit commands = new SeatRateLimit(COMMANDS_PER_SECOND);
        final SeatRateLimit releases = new SeatRateLimit(RELEASES_PER_SECOND);
        final SeatInputState input = new SeatInputState();
        SeatStatusProjection lastStatus;
        long lastStatusTick = Long.MIN_VALUE / 2;
        java.util.Set<dev.voidcraft.model.station.CommandDomain> lastClaims = java.util.Set.of();

        Seated(UUID seat, ResourceKey<Level> level, BlockPos chair, Optional<StationId> station) {
            this.seat = seat;
            this.level = level;
            this.chair = chair;
            this.station = station;
        }
    }

    /**
     * A player uses a chair: they are seated through the chair's station, then put in the seat.
     *
     * @param player the player
     * @param level the chair's level
     * @param chair the chair's lower half
     * @return true when they now sit in it
     */
    public static boolean sit(ServerPlayer player, ServerLevel level, BlockPos chair) {
        Objects.requireNonNull(player, "player");
        Seated already = SEATED.get(player.getUUID());
        if (already != null) {
            if (already.chair.equals(chair) && already.level.equals(level.dimension())) {
                return true;
            }
            stand(player, "moved to another chair");
        }
        if (player.isPassenger() || player.isSpectator() || !player.isAlive()) {
            return false;
        }
        if (occupied(level, chair)) {
            // One person to a chair: an occupant who released control still sits in it (ADR-0129 D6).
            player.displayClientMessage(Component.translatable("message.voidcraft.seat.occupied"), true);
            return false;
        }
        if (!(level.getBlockEntity(chair) instanceof BridgeStationBlockEntity station)) {
            return false;
        }
        BlockState state = level.getBlockState(chair);
        if (!(state.getBlock() instanceof CommandSeatBlock)) {
            return false;
        }
        if (!station.sit(player)) {
            return false;
        }
        VoidcraftSeatEntity seat = new VoidcraftSeatEntity(SeatRegistrations.seatEntityType(), level);
        Direction facing = state.getValue(CommandSeatBlock.FACING);
        seat.moveTo(chair.getX() + 0.5, chair.getY(), chair.getZ() + 0.5, facing.toYRot(), 0.0f);
        if (!level.addFreshEntity(seat) || !player.startRiding(seat, true)) {
            seat.discard();
            station.releaseSeat(player);
            player.displayClientMessage(Component.translatable("message.voidcraft.seat.cannot_sit"), true);
            return false;
        }
        player.setYRot(facing.toYRot());
        player.setYHeadRot(facing.toYRot());
        SEATED.put(player.getUUID(),
                new Seated(seat.getUUID(), level.dimension(), chair.immutable(), station.stationId()));
        player.displayClientMessage(Component.translatable("message.voidcraft.seat.seated"), true);
        diagnose("{} sat in the {} seat at {}", player.getGameProfile().getName(), station.role().path(),
                chair.toShortString());
        sendStatus(player, station.seatStatus(player), SEATED.get(player.getUUID()), level.getGameTime(), true);
        return true;
    }

    /**
     * One request from a seated player's client, on the server thread.
     *
     * @param player the sender
     * @param command the decoded request
     */
    public static void handle(ServerPlayer player, SeatCommand command) {
        Seated seated = SEATED.get(player.getUUID());
        if (seated == null) {
            return;
        }
        // Lifecycle first, and outside the rate limit: nothing may keep a player in a chair.
        if (command instanceof SeatCommand.Stand) {
            stand(player, "stood up");
            return;
        }
        Optional<BridgeStationBlockEntity> station = stationOf(player, seated);
        if (command instanceof SeatCommand.Release) {
            // Never refused; only the answer is rate limited.
            seated.input.clear();
            station.ifPresent(chair -> chair.releaseSeat(player));
            if (seated.releases.admit(player.serverLevel().getGameTime())) {
                diagnose("{} released control and stays seated", player.getGameProfile().getName());
                player.displayClientMessage(Component.translatable("message.voidcraft.seat.released"), true);
            }
            return;
        }
        if (station.isEmpty() || !seated.commands.admit(player.serverLevel().getGameTime())) {
            return;
        }
        BridgeStationBlockEntity chair = station.orElseThrow();
        if (!(command instanceof SeatCommand.Stick) && !(command instanceof SeatCommand.FlightStick)) {
            diagnose("{} at the {} seat sent {}", player.getGameProfile().getName(), chair.role().path(), command);
        }
        if (command instanceof SeatCommand.Take) {
            seated.input.prepareTake(leaseOf(player, seated));
            chair.retake(player);
        } else if (command instanceof SeatCommand.Button button) {
            if (button.page() == dev.voidcraft.contract.seat.SeatPage.HELM
                    && (HelmManeuvers.forButton(button.button()).isPresent()
                    || HelmNavKeys.fixedOrder(button.button()).isPresent()
                    || button.button() == HelmNavKeys.AUTOPILOT_GOTO)) {
                seated.input.cancel().ifPresent(safe -> chair.submitFromSeat(player,
                        StationCommandKinds.HELM_SET_INTENT, new CommandPayload.HelmIntentPayload(intentOf(safe))));
            }
            chair.handleSeatButton(player, button.page(), button.button());
        } else if (command instanceof SeatCommand.Stick || command instanceof SeatCommand.FlightStick) {
            // Coalesced: only the latest stick of a tick is submitted, as a desired state (ADR-0130 D4).
            seated.input.offer(command, player.serverLevel().getGameTime(), leaseOf(player, seated));
        } else if (command instanceof SeatCommand.Throttle throttle) {
            chair.submitFromSeat(player, StationCommandKinds.HELM_SET_THROTTLE,
                    new CommandPayload.HelmThrottlePayload(throttle.permille(), false));
        } else if (command instanceof SeatCommand.Claim claim) {
            // A Captain taking or handing back a console's controls (ADR-0132); the pipeline decides who may.
            SeatPages.consoleOf(claim.console()).ifPresent(console -> chair.submitFromSeat(player,
                    StationCommandKinds.COMMAND_CLAIM_CONSOLE,
                    new CommandPayload.ConsoleClaimPayload(console, claim.take())));
        } else if (command instanceof SeatCommand.Designate designate) {
            chair.submitFromSeat(player, StationCommandKinds.TARGETING_SELECT,
                    new CommandPayload.TargetSelectionPayload(designate.contactToken(), OptionalInt.empty()));
        }
    }

    /**
     * Clears superseded stick input before a computer flight order, through the same neutral as a chair button.
     *
     * @param player the computer's operator
     * @param chair the station submitting the order
     * @param kind the command kind; throttle and unrelated tools leave manual input alone
     */
    public static void beforeComputerCommand(
            ServerPlayer player, BridgeStationBlockEntity chair, StationCommandKind kind) {
        Seated seated = SEATED.get(player.getUUID());
        if (seated == null || stationOf(player, seated).filter(actual -> actual == chair).isEmpty()) {
            return;
        }
        seated.input.beforeComputerCommand(kind).ifPresent(safe -> chair.submitFromSeat(player,
                StationCommandKinds.HELM_SET_INTENT, new CommandPayload.HelmIntentPayload(intentOf(safe))));
    }

    /**
     * The stick a seat's analog axes describe: the console's own maneuver shape (full throttle field, weight
     * support armed) with analog axes instead of full-deflection presets.
     *
     * @param stick the analog stick
     * @return the Helm intent
     */
    public static HelmIntent intentOf(SeatCommand.Stick stick) {
        return new HelmIntent(
                new ModelVector(SeatCommand.Stick.deflection(stick.translateX()),
                        SeatCommand.Stick.deflection(stick.translateY()),
                        SeatCommand.Stick.deflection(stick.translateZ())),
                new ModelVector(SeatCommand.Stick.deflection(stick.pitch()),
                        SeatCommand.Stick.deflection(stick.yaw()),
                        SeatCommand.Stick.deflection(stick.roll())),
                Optional.empty(), Optional.empty(), 1.0, AssistFlags.HOVER, false);
    }

    /**
     * Fighter intent keeps weight carried, without hover's levelling or climb servo.
     *
     * @param flight the bounded held input and independent assist choices
     * @return the ordinary Helm intent, admitted by the station pipeline
     */
    public static HelmIntent intentOf(SeatCommand.FlightStick flight) {
        HelmIntent axes = intentOf(flight.stick());
        return new HelmIntent(axes.translation(), axes.rotation(), Optional.empty(), Optional.empty(), 1.0,
                new AssistFlags(false, false, false, false, flight.stabilization(), flight.velocityDamping(), true),
                flight.brake(), HelmIntent.Handling.FIGHTER);
    }

    private static void diagnose(String format, Object... arguments) {
        if (VERBOSE) {
            LOGGER.info(format, arguments);
        } else {
            LOGGER.debug(format, arguments);
        }
    }

    /**
     * Every seated player's tick: the coalesced stick, the failsafe, the status send, and every way a seat can end
     * without its occupant asking.
     *
     * @param server the server
     */
    public static void tick(MinecraftServer server) {
        if (SEATED.isEmpty()) {
            return;
        }
        for (UUID id : List.copyOf(SEATED.keySet())) {
            Seated seated = SEATED.get(id);
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player == null || player.isRemoved() || !player.isAlive()) {
                forget(server, id, seated, player, player == null || player.isRemoved() ? "gone" : "died");
                continue;
            }
            Entity vehicle = player.getVehicle();
            if (!(vehicle instanceof VoidcraftSeatEntity) || !vehicle.getUUID().equals(seated.seat)
                    || !player.level().dimension().equals(seated.level)) {
                // Valkyrien Skies or vanilla let them go (a ship unloaded, a dimension change): the seat is over,
                // and the station must not outlive it.
                forget(server, id, seated, player, player.level().dimension().equals(seated.level)
                        ? "no longer riding the seat" : "left the level");
                continue;
            }
            Optional<BridgeStationBlockEntity> station = stationOf(player, seated);
            if (station.isEmpty()) {
                stand(player, "the chair is gone");
                continue;
            }
            seated.shiftTicks = player.isShiftKeyDown() ? seated.shiftTicks + 1 : 0;
            if (seated.shiftTicks >= FAILSAFE_TICKS) {
                stand(player, "sneak held");
                continue;
            }
            seated.input.poll(player.serverLevel().getGameTime(), leaseOf(player, seated)).ifPresent(command -> {
                HelmIntent intent = command instanceof SeatCommand.FlightStick flight
                        ? intentOf(flight) : intentOf((SeatCommand.Stick) command);
                station.get().submitFromSeat(player, StationCommandKinds.HELM_SET_INTENT,
                        new CommandPayload.HelmIntentPayload(intent));
            });
            java.util.Set<dev.voidcraft.model.station.CommandDomain> claims = station.get().claimsOf(player);
            if (!claims.equals(seated.lastClaims)) {
                seated.lastClaims = claims;
                player.displayClientMessage(claimsMessage(claims), true);
            }
            long now = player.serverLevel().getGameTime();
            if (now - seated.lastStatusTick >= STATUS_INTERVAL_TICKS) {
                sendStatus(player, station.get().seatStatus(player), seated, now, false);
            }
        }
    }

    /** What the occupant holds by the Captain's claims, said on the action bar whenever it changes. */
    private static Component claimsMessage(java.util.Set<dev.voidcraft.model.station.CommandDomain> claims) {
        if (claims.isEmpty()) {
            return Component.translatable("message.voidcraft.seat.claims.none");
        }
        StringBuilder names = new StringBuilder();
        for (dev.voidcraft.model.station.CommandDomain domain : claims) {
            if (names.length() > 0) {
                names.append(", ");
            }
            names.append(domain.name().replace('_', ' '));
        }
        return Component.translatable("message.voidcraft.seat.claims", names.toString());
    }

    /**
     * Stands a player up: their station is released, the seat removed, and they are put beside the chair through
     * the ship's live frame. Never refused (ADR-0129 D6).
     *
     * @param player the seated player
     * @param why why, for the log
     */
    public static void stand(ServerPlayer player, String why) {
        Seated seated = SEATED.remove(player.getUUID());
        if (seated == null) {
            return;
        }
        diagnose("{} stood up: {}", player.getGameProfile().getName(), why);
        ServerLevel level = player.server.getLevel(seated.level);
        Entity seat = level == null ? null : level.getEntity(seated.seat);
        Optional<SeatStand> where = Optional.empty();
        try {
            // Never load a chunk to stand somebody up: a chair whose ship has unloaded or gone is released through
            // the gateway by the session alone (loadedChair).
            Optional<BridgeStationBlockEntity> station = loadedChair(level, seated);
            release(player, seated, station);
            Optional<SeatGateway> gateway = SeatRegistrations.gateway();
            if (station.isPresent() && gateway.isPresent()) {
                BlockState state = level.getBlockState(seated.chair);
                Direction facing = state.getBlock() instanceof CommandSeatBlock
                        ? state.getValue(CommandSeatBlock.FACING) : Direction.NORTH;
                where = station.get().standUp(gateway.get(), facing.getStepX(), facing.getStepZ());
            }
        } finally {
            // Whatever failed above, the player is out of the seat: nothing may keep them in a chair.
            player.stopRiding();
            if (seat != null) {
                seat.discard();
            }
        }
        if (where.isPresent()) {
            SeatStand stand = where.get();
            ServerLevel destination = player.server.getLevel(ResourceKey.create(
                    net.minecraft.core.registries.Registries.DIMENSION,
                    new net.minecraft.resources.ResourceLocation(stand.dimension().namespace(),
                            stand.dimension().path())));
            if (destination != null) {
                player.teleportTo(destination, stand.feet().x(), stand.feet().y(), stand.feet().z(),
                        player.getYRot(), player.getXRot());
                player.resetFallDistance();
                SeatRegistrations.stood(player, stand);
            }
        }
        clearStatus(player);
    }

    /**
     * Stands every seated player up, while the server's gateways are still installed: called as the server stops,
     * before the player list is saved.
     *
     * @param server the server
     * @param why why, for the log
     */
    public static void standAll(MinecraftServer server, String why) {
        for (UUID id : List.copyOf(SEATED.keySet())) {
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player != null) {
                stand(player, why);
            } else {
                SEATED.remove(id);
            }
        }
    }

    /** A chair was broken or replaced: whoever sat in it stands up first. */
    static void chairRemoved(ServerLevel level, BlockPos chair) {
        for (Map.Entry<UUID, Seated> entry : List.copyOf(SEATED.entrySet())) {
            if (entry.getValue().chair.equals(chair) && entry.getValue().level.equals(level.dimension())) {
                ServerPlayer player = level.getServer().getPlayerList().getPlayer(entry.getKey());
                if (player != null) {
                    stand(player, "the chair was removed");
                } else {
                    SEATED.remove(entry.getKey());
                }
            }
        }
    }

    /**
     * A player is leaving the server: they stand up first, so they come back on the deck rather than in a seat
     * that is not saved.
     *
     * @param player the departing player
     */
    public static void disconnect(ServerPlayer player) {
        MinecraftServer server = player.server;
        if (server != null && !server.isSameThread()) {
            // Vanilla can fire the disconnect on a network thread (a kick's send listener closing the channel). The
            // seat map, the station and the world are the server thread's: stand them up there, and wait, so they
            // are on the deck before the player is saved. Only for a seated player on a running server, so a
            // disconnect during shutdown (when standAll has already stood everyone) never waits on a stopped thread.
            if (server.isRunning() && server.submit(() -> SEATED.containsKey(player.getUUID())).join()) {
                server.executeBlocking(() -> stand(player, "disconnected"));
            }
            return;
        }
        stand(player, "disconnected");
    }

    /**
     * The chair a player sits in, when its station is loaded (ADR-0136 D4): what the ship computer acts through for a
     * seated player, so a Lumen request travels the chair's own session and lease.
     *
     * @param player a player
     * @return the chair's console, empty when they sit in none
     */
    public static Optional<BridgeStationBlockEntity> chairOf(ServerPlayer player) {
        Seated seated = SEATED.get(player.getUUID());
        return seated == null ? Optional.empty() : stationOf(player, seated);
    }

    /** @param player a player @return whether they sit in a chair */
    public static boolean isSeated(ServerPlayer player) {
        return SEATED.containsKey(player.getUUID());
    }

    /** @return how many players sit in chairs on this server */
    public static int seatedCount() {
        return SEATED.size();
    }

    static void reset() {
        SEATED.clear();
    }

    private static void forget(MinecraftServer server, UUID id, Seated seated, ServerPlayer player, String why) {
        SEATED.remove(id);
        diagnose("{} left the seat: {}", player == null ? id : player.getGameProfile().getName(), why);
        ServerLevel level = server.getLevel(seated.level);
        try {
            if (player != null) {
                release(player, seated, loadedChair(level, seated));
            }
        } finally {
            Entity seat = level == null ? null : level.getEntity(seated.seat);
            if (seat != null) {
                seat.discard();
            }
        }
        if (player != null) {
            clearStatus(player);
        }
    }

    /** The chair's block entity, only if its chunk is loaded now: a seat's end never loads one. */
    private static Optional<BridgeStationBlockEntity> loadedChair(ServerLevel level, Seated seated) {
        if (level == null || !level.isLoaded(seated.chair)) {
            return Optional.empty();
        }
        return level.getBlockEntity(seated.chair) instanceof BridgeStationBlockEntity chair
                ? Optional.of(chair) : Optional.empty();
    }

    /**
     * Ends the seat's session and lease. Through the chair when it is loaded; otherwise through the gateway by the
     * player's own session alone, and only if that session is still at the chair's station, so a ship that unloaded
     * or was deleted leaves no lease behind (ADR-0129 D4).
     */
    private static void release(ServerPlayer player, Seated seated, Optional<BridgeStationBlockEntity> chair) {
        if (chair.isPresent()) {
            chair.get().releaseSeat(player);
            return;
        }
        if (seated.station.isEmpty()) {
            return;
        }
        BridgeStationBridge.gateway().ifPresent(gateway -> {
            SessionKey session = PhysicalStationHost.sessionKeyOf(ActorKeys.fromUuid(player.getUUID()));
            if (gateway.stationOfSession(session).filter(seated.station.get()::equals).isPresent()) {
                gateway.closeSession(session, new TickStamp(player.serverLevel().getGameTime()));
            }
        });
    }

    private static boolean occupied(ServerLevel level, BlockPos chair) {
        for (Seated other : SEATED.values()) {
            if (other.chair.equals(chair) && other.level.equals(level.dimension())) {
                return true;
            }
        }
        return false;
    }

    private static Optional<BridgeStationBlockEntity> stationOf(ServerPlayer player, Seated seated) {
        if (!player.isAlive() || !(player.getVehicle() instanceof VoidcraftSeatEntity vehicle)
                || !vehicle.getUUID().equals(seated.seat) || !player.level().dimension().equals(seated.level)) {
            seated.input.clear();
            return Optional.empty();
        }
        ServerLevel level = player.server.getLevel(seated.level);
        if (level == null || !level.isLoaded(seated.chair)) {
            return Optional.empty();
        }
        return level.getBlockEntity(seated.chair) instanceof BridgeStationBlockEntity chair
                ? Optional.of(chair) : Optional.empty();
    }

    /** A fence for queued input only; every submitted intent still passes the full station pipeline. */
    private static long leaseOf(ServerPlayer player, Seated seated) {
        SessionKey session = PhysicalStationHost.sessionKeyOf(ActorKeys.fromUuid(player.getUUID()));
        return BridgeStationBridge.gateway().flatMap(gateway -> gateway.leaseOf(session))
                .filter(lease -> seated.station.filter(lease.station()::equals).isPresent())
                .filter(lease -> !lease.expiredAt(player.serverLevel().getGameTime()))
                .map(dev.voidcraft.model.station.ControlLease::id).orElse(0L);
    }

    private static void sendStatus(ServerPlayer player, SeatStatusProjection status, Seated seated, long now,
            boolean force) {
        if (!force && status.equals(seated.lastStatus)) {
            return;
        }
        if (!ServerPlayNetworking.canSend(player, SeatIds.SEAT_STATUS)) {
            return;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeBoolean(true);
        buf.writeByteArray(CODEC.encode(status));
        ServerPlayNetworking.send(player, SeatIds.SEAT_STATUS, buf);
        seated.lastStatus = status;
        seated.lastStatusTick = now;
    }

    private static void clearStatus(ServerPlayer player) {
        if (!ServerPlayNetworking.canSend(player, SeatIds.SEAT_STATUS)) {
            return;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeBoolean(false);
        ServerPlayNetworking.send(player, SeatIds.SEAT_STATUS, buf);
    }
}
